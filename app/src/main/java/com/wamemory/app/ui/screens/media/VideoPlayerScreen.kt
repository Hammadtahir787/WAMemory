package com.wamemory.app.ui.screens.media

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.SubcomposeAsyncImage
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen
import java.io.File

private fun isLikelyImageFile(fileName: String, mimeType: String, path: String?): Boolean {
    val name = fileName.lowercase()
    val mime = mimeType.lowercase()
    val p = (path ?: "").lowercase()
    return mime.startsWith("image/") ||
            name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp") ||
            name.endsWith(".png") || name.endsWith(".gif") || name.endsWith(".bmp") ||
            p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".webp") ||
            p.endsWith(".png") || p.endsWith(".gif") || p.endsWith(".bmp")
}

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    mediaId: Long,
    filePath: String? = null,
    viewModel: MediaViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToImageViewer: ((Long, String?) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val mediaList by viewModel.mediaList.collectAsStateWithLifecycle()
    val mediaFromList = remember(mediaList, mediaId) { mediaList.find { it.id == mediaId } }

    val media by produceState<MediaFileEntity?>(
        initialValue = mediaFromList,
        key1 = mediaFromList,
        key2 = mediaId,
        key3 = filePath
    ) {
        if (mediaFromList != null) {
            value = mediaFromList
            return@produceState
        }
        if (mediaId > 0) {
            val fromDb = viewModel.getMediaById(mediaId)
            if (fromDb != null) {
                value = fromDb
                return@produceState
            }
        }
        if (!filePath.isNullOrBlank()) {
            val decodedPath = try {
                java.net.URLDecoder.decode(filePath, "UTF-8")
            } catch (_: Exception) { filePath }
            val fromPath = viewModel.findMediaByPath(decodedPath) ?: viewModel.findMediaByPath(filePath)
            if (fromPath != null) {
                value = fromPath
                return@produceState
            }
            val targetPath = if (File(decodedPath).exists()) decodedPath else filePath
            val file = File(targetPath)
            if (file.exists() && file.length() > 0L) {
                val isImg = isLikelyImageFile(file.name, "", file.absolutePath)
                val resolvedMime = if (isImg) {
                    when {
                        file.name.endsWith(".png", true) -> "image/png"
                        file.name.endsWith(".webp", true) -> "image/webp"
                        else -> "image/jpeg"
                    }
                } else "video/*"

                value = MediaFileEntity(
                    id = if (mediaId > 0) mediaId else 0L,
                    uriString = Uri.fromFile(file).toString(),
                    fileName = file.name,
                    mimeType = resolvedMime,
                    fileSizeBytes = file.length(),
                    dateAddedMillis = file.lastModified(),
                    mediaType = if (isImg) MediaFileEntity.TYPE_IMAGE else MediaFileEntity.TYPE_VIDEO,
                    isArchivedToPrivate = true,
                    privateStoragePath = file.absolutePath,
                    checksumSha256 = ""
                )
            }
        }
    }

    if (media == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CharcoalDarkest),
            contentAlignment = Alignment.Center
        ) {
            Text("Video not found", color = TextMuted)
        }
        return
    }

    val currentMedia = media!!

    val isImage = remember(currentMedia) {
        isLikelyImageFile(currentMedia.fileName, currentMedia.mimeType, currentMedia.privateStoragePath) ||
                currentMedia.mediaType == MediaFileEntity.TYPE_IMAGE
    }

    var resolvedVideoPath by remember { mutableStateOf<String?>(null) }
    var isSearchingForVideo by remember { mutableStateOf(false) }

    LaunchedEffect(currentMedia, isImage) {
        if (isImage) {
            isSearchingForVideo = true
            val realPath = viewModel.findPlayableVideo(
                timestamp = currentMedia.dateAddedMillis,
                conversationTitle = currentMedia.associatedConversation
            )
            resolvedVideoPath = realPath
            isSearchingForVideo = false
        }
    }

    // Determine playable video URI (or null if only image preview exists)
    val activeVideoUri = remember(currentMedia, isImage, resolvedVideoPath) {
        when {
            !resolvedVideoPath.isNullOrBlank() -> {
                val f = File(resolvedVideoPath!!)
                if (f.exists() && f.length() > 0L) Uri.fromFile(f) else null
            }
            !isImage -> {
                if (!currentMedia.privateStoragePath.isNullOrBlank()) {
                    Uri.fromFile(File(currentMedia.privateStoragePath))
                } else {
                    Uri.parse(currentMedia.uriString)
                }
            }
            else -> null
        }
    }

    // Direct image file for preview fallback
    val previewImageFile = remember(currentMedia) {
        val path = currentMedia.privateStoragePath
        if (!path.isNullOrBlank() && File(path).exists()) {
            File(path)
        } else null
    }

    var playbackError by remember { mutableStateOf<String?>(null) }

    val exoPlayer = remember(context, activeVideoUri) {
        if (activeVideoUri != null) {
            ExoPlayer.Builder(context).build().apply {
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        playbackError = error.localizedMessage ?: "Playback error: ${error.errorCodeName}"
                    }
                })
                setMediaItem(MediaItem.fromUri(activeVideoUri))
                prepare()
                playWhenReady = true
            }
        } else null
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer?.release()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Navigate back",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (activeVideoUri != null && !resolvedVideoPath.isNullOrBlank()) {
                        File(resolvedVideoPath!!).name
                    } else {
                        currentMedia.fileName
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1
                )
                Text(
                    text = if (activeVideoUri != null && !resolvedVideoPath.isNullOrBlank()) {
                        formatBytes(File(resolvedVideoPath!!).length())
                    } else {
                        formatBytes(currentMedia.fileSizeBytes)
                    },
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }

            Row {
                IconButton(
                    onClick = {
                        try {
                            val shareUri = activeVideoUri ?: if (previewImageFile != null) Uri.fromFile(previewImageFile) else Uri.parse(currentMedia.uriString)
                            val shareMime = if (activeVideoUri != null) "video/*" else currentMedia.mimeType
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = shareMime
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share"))
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Share",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        if (currentMedia.id > 0) {
                            viewModel.deleteMedia(currentMedia.id)
                        } else if (currentMedia.privateStoragePath != null) {
                            try { File(currentMedia.privateStoragePath).delete() } catch (_: Exception) {}
                        }
                        onNavigateBack()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = StatusDeletedNotice,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Center Content Area: Video Player or Preview Frame Notice
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (activeVideoUri != null && exoPlayer != null) {
                // Actual Video Playback via AndroidX Media3
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Error Overlay
                if (playbackError != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(CharcoalDarkest.copy(alpha = 0.92f))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = StatusDeletedNotice,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Playback Error",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = playbackError ?: "Unable to decode video format",
                            color = TextMuted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    playbackError = null
                                    exoPlayer.prepare()
                                    exoPlayer.play()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                            ) {
                                Text("Retry", color = Color.White)
                            }
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(activeVideoUri, "video/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Open with"))
                                    } catch (_: Exception) {}
                                }
                            ) {
                                Text("Open Externally", color = TextPrimary)
                            }
                        }
                    }
                }
            } else {
                // Preview Image Frame Fallback (Notification thumbnail captured without full video)
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewImageFile != null) {
                        SubcomposeAsyncImage(
                            model = previewImageFile,
                            contentDescription = "Notification video preview frame",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Notice Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CharcoalSurface.copy(alpha = 0.94f))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideocamOff,
                            contentDescription = null,
                            tint = TealAccent,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Video Preview Frame Only",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "WhatsApp notifications only provide an image thumbnail. The full .mp4 video file was not downloaded or is not in device storage.",
                            fontSize = 12.sp,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        if (isSearchingForVideo) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = WhatsAppGreen
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Searching device for video...", fontSize = 11.sp, color = TextMuted)
                            }
                        }
                        if (onNavigateToImageViewer != null && previewImageFile != null) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    onNavigateToImageViewer(currentMedia.id, previewImageFile.absolutePath)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = null,
                                    tint = TextPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("View in Image Viewer", color = TextPrimary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Bottom Info Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = if (activeVideoUri != null) {
                    "Archived to Private Storage: ${if (currentMedia.isArchivedToPrivate) "Yes" else "No"}"
                } else {
                    "Status: Preview frame from notification"
                },
                fontSize = 12.sp,
                color = if (activeVideoUri != null && currentMedia.isArchivedToPrivate) TealAccent else TextMuted
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (activeVideoUri != null) {
                    "Local Video Playback via AndroidX Media3"
                } else {
                    "Full .mp4 video file not found on device"
                },
                fontSize = 11.sp,
                color = TextSecondary
            )
        }
    }
}
