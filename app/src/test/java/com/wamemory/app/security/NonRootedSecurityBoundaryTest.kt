package com.wamemory.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static security boundary verification confirming WAMemory targets standard non-rooted
 * Android only and contains no root-access, OS sandbox bypass, FLAG_SECURE bypass,
 * encryption bypass, or network exfiltration mechanisms.
 */
class NonRootedSecurityBoundaryTest {

    private fun resolveAppMainDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".").canonicalFile
        val candidates = listOfNotNull(
            File(cwd, "app/src/main"),
            File(cwd, "src/main"),
            cwd.parentFile?.let { File(it, "app/src/main") }
        )
        return candidates.firstOrNull { it.isDirectory && File(it, "AndroidManifest.xml").isFile }
            ?: error("Could not locate app/src/main from user.dir=$cwd")
    }

    private fun loadMainKotlinFiles(mainDir: File): List<Pair<String, String>> {
        val javaRoot = File(mainDir, "java")
        assertTrue("Expected main java directory at ${javaRoot.absolutePath}", javaRoot.isDirectory)
        return javaRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                val relPath = file.relativeTo(mainDir).path.replace('\\', '/')
                relPath to stripKotlinComments(file.readText(Charsets.UTF_8))
            }
            .toList()
    }

    /**
     * Removes // line comments and /* */ block comments while preserving string literals
     * so legitimate documentation comments never cause false positives while code and strings
     * are inspected strictly.
     */
    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                // Triple-quoted string
                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("\"\"\"")
                            i += 3
                            break
                        }
                        out.append(source[i])
                        i++
                    }
                }
                // Regular string literal
                c == '"' -> {
                    out.append(c)
                    i++
                    while (i < n) {
                        val sc = source[i]
                        out.append(sc)
                        i++
                        if (sc == '\\' && i < n) {
                            out.append(source[i])
                            i++
                        } else if (sc == '"') {
                            break
                        }
                    }
                }
                // Line comment
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') i++
                }
                // Block comment (supports nesting in Kotlin)
                c == '/' && next == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                            depth++
                            i += 2
                        } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                            depth--
                            i += 2
                        } else {
                            if (source[i] == '\n') out.append('\n')
                            i++
                        }
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    @Test
    fun androidManifest_disallowsNetworkPermissionsAndBypassServices() {
        val mainDir = resolveAppMainDir()
        val manifestFile = File(mainDir, "AndroidManifest.xml")
        val manifest = manifestFile.readText(Charsets.UTF_8)

        val internetMatches = Regex("""<uses-permission[^>]*android\.permission\.INTERNET[^>]*>""")
            .findAll(manifest).toList()
        assertTrue("Expected INTERNET tools:node=\"remove\" declaration in AndroidManifest.xml", internetMatches.isNotEmpty())
        internetMatches.forEach { match ->
            assertTrue(
                "INTERNET permission must carry tools:node=\"remove\": ${match.value}",
                match.value.contains("""tools:node="remove"""")
            )
        }

        val networkStateMatches = Regex("""<uses-permission[^>]*android\.permission\.ACCESS_NETWORK_STATE[^>]*>""")
            .findAll(manifest).toList()
        assertTrue("Expected ACCESS_NETWORK_STATE tools:node=\"remove\" declaration in AndroidManifest.xml", networkStateMatches.isNotEmpty())
        networkStateMatches.forEach { match ->
            assertTrue(
                "ACCESS_NETWORK_STATE permission must carry tools:node=\"remove\": ${match.value}",
                match.value.contains("""tools:node="remove"""")
            )
        }

        val prohibitedManifestTokens = listOf(
            "BIND_ACCESSIBILITY_SERVICE",
            "AccessibilityService",
            "MediaProjection",
            "FOREGROUND_SERVICE_MEDIA_PROJECTION",
            "PROJECT_MEDIA",
            "CAPTURE_VIDEO_OUTPUT",
            "READ_FRAME_BUFFER"
        )
        for (token in prohibitedManifestTokens) {
            assertTrue(
                "AndroidManifest.xml must not contain $token",
                !manifest.contains(token, ignoreCase = true)
            )
        }
    }

    @Test
    fun mainSources_containNoRootAccessMechanisms() {
        val mainDir = resolveAppMainDir()
        val files = loadMainKotlinFiles(mainDir)
        assertTrue("Expected Kotlin source files in app/src/main/java", files.isNotEmpty())

        val rootPatterns = listOf(
            "Runtime.getRuntime().exec" to Regex("""Runtime\s*\.\s*getRuntime\s*\(\s*\)\s*\.\s*exec"""),
            "ProcessBuilder" to Regex("""\bProcessBuilder\b"""),
            "RootTools" to Regex("""\bRootTools\b"""),
            "libsu" to Regex("""\blibsu\b|com\.topjohnwu\.superuser"""),
            "su binary/command" to Regex(""""(?:[^"]*/)?su(?:\s+-c)?""""),
        )

        val violations = mutableListOf<String>()
        for ((path, code) in files) {
            for ((label, regex) in rootPatterns) {
                if (regex.containsMatchIn(code)) {
                    violations.add("$path -> $label")
                }
            }
        }
        assertEquals("Prohibited root-access patterns found: $violations", emptyList<String>(), violations)
    }

    @Test
    fun mainSources_containNoSandboxBypassPaths() {
        val mainDir = resolveAppMainDir()
        val files = loadMainKotlinFiles(mainDir)

        val sandboxPatterns = listOf(
            "/data/data/com.whatsapp" to Regex("""/data/data/com\.whatsapp""", RegexOption.IGNORE_CASE),
            "/data/user/" to Regex("""/data/user/""", RegexOption.IGNORE_CASE),
            "Android/data/com.whatsapp" to Regex("""Android[/\\]+data[/\\]+com\.whatsapp""", RegexOption.IGNORE_CASE),
            "Android/obb/com.whatsapp" to Regex("""Android[/\\]+obb[/\\]+com\.whatsapp""", RegexOption.IGNORE_CASE)
        )

        val violations = mutableListOf<String>()
        for ((path, code) in files) {
            for ((label, regex) in sandboxPatterns) {
                if (regex.containsMatchIn(code)) {
                    violations.add("$path -> $label")
                }
            }
        }
        assertEquals("Prohibited OS sandbox bypass paths found: $violations", emptyList<String>(), violations)
    }

    @Test
    fun mainSources_containNoFlagSecureOrAccessibilityBypass() {
        val mainDir = resolveAppMainDir()
        val files = loadMainKotlinFiles(mainDir)

        val bypassPatterns = listOf(
            "MediaProjection" to Regex("""\bMediaProjection(?:Manager)?\b"""),
            "AccessibilityService" to Regex("""\b(?:AccessibilityService|AccessibilityNodeInfo)\b"""),
            "BIND_ACCESSIBILITY_SERVICE" to Regex("""BIND_ACCESSIBILITY_SERVICE"""),
            "FLAG_SECURE" to Regex("""\bFLAG_SECURE\b""")
        )

        val violations = mutableListOf<String>()
        for ((path, code) in files) {
            for ((label, regex) in bypassPatterns) {
                if (regex.containsMatchIn(code)) {
                    violations.add("$path -> $label")
                }
            }
        }
        assertEquals("Prohibited FLAG_SECURE/screen-scraping bypasses found: $violations", emptyList<String>(), violations)
    }

    @Test
    fun mainSources_containNoEncryptionOrDatabaseBypass() {
        val mainDir = resolveAppMainDir()
        val files = loadMainKotlinFiles(mainDir)

        val cryptoBypassPatterns = listOf(
            "msgstore.db.crypt" to Regex("""msgstore\.db\.crypt""", RegexOption.IGNORE_CASE),
            "msgstore.db" to Regex("""msgstore\.db""", RegexOption.IGNORE_CASE),
            "wa.db" to Regex("""(?:["'/\\])wa\.db\b""", RegexOption.IGNORE_CASE),
            "axolotl.db" to Regex("""axolotl\.db""", RegexOption.IGNORE_CASE),
            "Signal key extraction" to Regex("""signal[_-]?key|keystore\.db""", RegexOption.IGNORE_CASE)
        )

        val violations = mutableListOf<String>()
        for ((path, code) in files) {
            for ((label, regex) in cryptoBypassPatterns) {
                if (regex.containsMatchIn(code)) {
                    violations.add("$path -> $label")
                }
            }
        }
        assertEquals("Prohibited WhatsApp DB/encryption bypasses found: $violations", emptyList<String>(), violations)
    }
}
