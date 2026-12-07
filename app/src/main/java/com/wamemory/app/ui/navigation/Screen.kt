package com.wamemory.app.ui.navigation

sealed class Screen(val route: String) {
    object Dashboard : Screen("dashboard")
    object Conversations : Screen("conversations")
    object ConversationDetail : Screen("conversation_detail/{conversationTitle}?packageName={packageName}&messageId={messageId}&conversationId={conversationId}") {
        fun createRoute(
            conversationTitle: String,
            packageName: String? = null,
            messageId: Long? = null,
            conversationId: String? = null
        ): String {
            val encoded = try {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(conversationTitle.toByteArray(Charsets.UTF_8))
            } catch (_: Throwable) {
                try {
                    android.util.Base64.encodeToString(
                        conversationTitle.toByteArray(Charsets.UTF_8),
                        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                    )
                } catch (_: Throwable) {
                    java.net.URLEncoder.encode(conversationTitle, "UTF-8")
                }
            }
            val pkgParam = if (!packageName.isNullOrBlank()) {
                val encodedPkg = try {
                    java.net.URLEncoder.encode(packageName, "UTF-8")
                } catch (_: Throwable) {
                    packageName
                }
                "packageName=$encodedPkg"
            } else null

            val msgParam = if (messageId != null && messageId > 0) {
                "messageId=$messageId"
            } else null

            val convIdParam = if (!conversationId.isNullOrBlank()) {
                val encodedConvId = try {
                    java.net.URLEncoder.encode(conversationId, "UTF-8")
                } catch (_: Throwable) {
                    conversationId
                }
                "conversationId=$encodedConvId"
            } else null

            val queryParams = listOfNotNull(pkgParam, msgParam, convIdParam).joinToString("&")
            return if (queryParams.isNotEmpty()) {
                "conversation_detail/$encoded?$queryParams"
            } else {
                "conversation_detail/$encoded"
            }
        }

        fun decodeTitle(param: String): String {
            if (param.isBlank()) return param
            return try {
                val bytes = java.util.Base64.getUrlDecoder().decode(param)
                val decoded = String(bytes, Charsets.UTF_8)
                if (decoded.isNotBlank()) decoded else param
            } catch (_: Throwable) {
                try {
                    val bytes = android.util.Base64.decode(param, android.util.Base64.URL_SAFE)
                    val decoded = String(bytes, Charsets.UTF_8)
                    if (decoded.isNotBlank()) decoded else param
                } catch (_: Throwable) {
                    try {
                        java.net.URLDecoder.decode(param, "UTF-8")
                    } catch (_: Throwable) {
                        param
                    }
                }
            }
        }

        fun decodePackageName(param: String?): String? {
            if (param.isNullOrBlank() || param == "{packageName}") return null
            return try {
                java.net.URLDecoder.decode(param, "UTF-8")
            } catch (_: Throwable) {
                param
            }
        }

        fun decodeMessageId(param: String?): Long? {
            if (param.isNullOrBlank() || param == "{messageId}") return null
            return param.toLongOrNull()
        }

        fun decodeConversationId(param: String?): String {
            if (param.isNullOrBlank() || param == "{conversationId}") return ""
            return try {
                java.net.URLDecoder.decode(param, "UTF-8")
            } catch (_: Throwable) {
                param
            }
        }
    }
    object MediaGallery : Screen("media_gallery")
    object ImageViewer : Screen("image_viewer/{mediaId}?filePath={filePath}") {
        fun createRoute(mediaId: Long = -1L, filePath: String? = null): String {
            val encoded = if (!filePath.isNullOrBlank()) {
                try {
                    java.net.URLEncoder.encode(filePath, "UTF-8")
                } catch (_: Exception) { "" }
            } else ""
            return "image_viewer/$mediaId?filePath=$encoded"
        }
    }
    object VideoPlayer : Screen("video_player/{mediaId}?filePath={filePath}") {
        fun createRoute(mediaId: Long = -1L, filePath: String? = null): String {
            val encoded = if (!filePath.isNullOrBlank()) {
                try {
                    java.net.URLEncoder.encode(filePath, "UTF-8")
                } catch (_: Exception) { "" }
            } else ""
            return "video_player/$mediaId?filePath=$encoded"
        }
    }
    object Search : Screen("search")
    object Bookmarks : Screen("bookmarks")
    object StorageManagement : Screen("storage_management")
    object BackupRestore : Screen("backup_restore")
    object Settings : Screen("settings")
    object Onboarding : Screen("onboarding")
    object Troubleshooting : Screen("troubleshooting")
    object Vault : Screen("vault")
    object SmartVault : Screen("smart_vault")
    object KeepForeverVault : Screen("keep_forever_vault")
}
