package com.wamemory.app.util

import com.wamemory.app.data.local.entity.MediaFileEntity

object MediaHelper {

    private val SUPPORTED_IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "jfif", "dng", "raw"
    )

    private val SUPPORTED_VIDEO_EXTENSIONS = setOf(
        "mp4", "3gp", "mkv", "mov", "avi", "webm", "m4v", "ts"
    )

    private val SUPPORTED_AUDIO_EXTENSIONS = setOf(
        "opus", "ogg", "oga", "mp3", "m4a", "aac", "wav", "amr", "flac"
    )

    private val SUPPORTED_DOC_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "vcf"
    )

    private val TEMPORARY_OR_IN_FLIGHT_EXTENSIONS = setOf(
        "tmp", "enc", "download", "crdownload", "part"
    )

    fun cleanFileName(fileName: String?): String {
        if (fileName.isNullOrBlank()) return ""
        var name = fileName.trim()
        if (name.contains('%')) {
            try {
                name = java.net.URLDecoder.decode(name, "UTF-8")
            } catch (e: Exception) {
                // retain original
            }
        }
        return name.trim()
    }

    fun isSupportedMedia(fileName: String?, mimeType: String?): Boolean {
        val trimmed = cleanFileName(fileName)
        if (trimmed.isEmpty()) {
            // If fileName is absent, rely on valid MIME type
            if (!mimeType.isNullOrBlank()) {
                val cleanMime = mimeType.trim().lowercase()
                return cleanMime.startsWith("image/") ||
                        cleanMime.startsWith("video/") ||
                        cleanMime.startsWith("audio/") ||
                        cleanMime == "application/pdf"
            }
            return false
        }

        // Reject hidden files, thumbnails, and cache markers
        if (trimmed.startsWith(".") || trimmed.equals(".nomedia", ignoreCase = true)) {
            return false
        }

        val extension = trimmed.substringAfterLast('.', "").lowercase()

        // Reject temporary/in-flight files
        if (TEMPORARY_OR_IN_FLIGHT_EXTENSIONS.contains(extension)) {
            return false
        }

        // Check extensions
        if (SUPPORTED_IMAGE_EXTENSIONS.contains(extension) ||
            SUPPORTED_VIDEO_EXTENSIONS.contains(extension) ||
            SUPPORTED_AUDIO_EXTENSIONS.contains(extension) ||
            SUPPORTED_DOC_EXTENSIONS.contains(extension)
        ) {
            return true
        }

        // Fallback to MIME type if extension is uncommon or missing
        if (!mimeType.isNullOrBlank()) {
            val cleanMime = mimeType.trim().lowercase()
            if (cleanMime.startsWith("image/") ||
                cleanMime.startsWith("video/") ||
                cleanMime.startsWith("audio/") ||
                cleanMime == "application/pdf" ||
                cleanMime.contains("document") ||
                cleanMime.contains("word") ||
                cleanMime.contains("sheet")
            ) {
                return true
            }
        }

        return false
    }

    fun determineMediaType(mimeType: String?, fileName: String?): String {
        val extension = fileName?.trim()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val cleanMime = mimeType?.trim()?.lowercase().orEmpty()

        return when {
            cleanMime.startsWith("image/") || SUPPORTED_IMAGE_EXTENSIONS.contains(extension) -> {
                MediaFileEntity.TYPE_IMAGE
            }
            cleanMime.startsWith("video/") || SUPPORTED_VIDEO_EXTENSIONS.contains(extension) -> {
                MediaFileEntity.TYPE_VIDEO
            }
            cleanMime.startsWith("audio/") || SUPPORTED_AUDIO_EXTENSIONS.contains(extension) -> {
                MediaFileEntity.TYPE_AUDIO
            }
            else -> {
                MediaFileEntity.TYPE_DOCUMENT
            }
        }
    }

    fun getMimeType(fileName: String, fallbackMimeType: String? = null): String {
        if (!fallbackMimeType.isNullOrBlank() && fallbackMimeType != "application/octet-stream") {
            return fallbackMimeType
        }
        val extension = fileName.trim().substringAfterLast('.', "").lowercase()
        return when (extension) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "bmp" -> "image/bmp"
            "mp4" -> "video/mp4"
            "3gp" -> "video/3gpp"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "m4v" -> "video/x-m4v"
            "opus" -> "audio/opus"
            "ogg", "oga" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "amr" -> "audio/amr"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "txt" -> "text/plain"
            else -> fallbackMimeType ?: "application/octet-stream"
        }
    }

    fun sanitizeFileName(fileName: String): String {
        val baseName = fileName.substringAfterLast('/').substringAfterLast('\\')
        return baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace("..", "_")
            .ifBlank { "media_${System.currentTimeMillis()}" }
    }
}
