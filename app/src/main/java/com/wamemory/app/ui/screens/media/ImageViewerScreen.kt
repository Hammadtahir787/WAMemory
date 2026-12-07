package com.wamemory.app.ui.screens.media

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.util.DateFormatters
import java.io.File

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.theme.WhatsAppGreen
import com.wamemory.app.util.NotificationMediaExtractor
import kotlinx.coroutines.launch

@Composable
fun ImageViewerScreen(
    mediaId: Long,
    filePath: String? = null,
    viewModel: MediaViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToVideoPlayer: ((Long, String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val mediaList by viewModel.mediaList.collectAsStateWithLifecycle()
    val folders by viewModel.folderSubscriptions.collectAsStateWithLifecycle()
    var isResolvingVideo by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: SecurityException) {
                android.util.Log.e("ImageViewerScreen", "Failed to take persistable URI permission", e)
            }
            val displayName = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "WhatsApp Media"
            viewModel.addFolderSubscription(uri, displayName)
            isResolvingVideo = true
            coroutineScope.launch {
                viewModel.scanNow()
                val targetTime = if (mediaId > 0) {
                    viewModel.getMediaById(mediaId)?.dateAddedMillis ?: System.currentTimeMillis()
                } else System.currentTimeMillis()
                val videoPath = viewModel.findPlayableVideo(targetTime)
                isResolvingVideo = false
                if (!videoPath.isNullOrBlank() && onNavigateToVideoPlayer != null) {
                    onNavigateToVideoPlayer(mediaId, videoPath)
                } else {
                    Toast.makeText(context, "Folder connected! Download video in WhatsApp and tap Play.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val mediaFromList = remember(mediaList, mediaId) { mediaList.find { it.id == mediaId } }

    val media by produceState<MediaFileEntity?>(initialValue = mediaFromList, key1 = mediaFromList, key2 = mediaId, key3 = filePath) {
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
                value = MediaFileEntity(
                    id = if (mediaId > 0) mediaId else 0L,
                    uriString = Uri.fromFile(file).toString(),
                    fileName = file.name,
                    mimeType = "image/*",
                    fileSizeBytes = file.length(),
                    dateAddedMillis = file.lastModified(),
                    mediaType = MediaFileEntity.TYPE_IMAGE,
                    isArchivedToPrivate = true,
                    privateStoragePath = file.absolutePath,
                    checksumSha256 = ""
                )
            }
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val transformState = rememberTransformableState { zoomChange, offsetChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, 5f)
        scale = newScale
        if (newScale > 1f) {
            val maxOffset = 600f * (newScale - 1f)
            offsetX = (offsetX + offsetChange.x).coerceIn(-maxOffset, maxOffset)
            offsetY = (offsetY + offsetChange.y).coerceIn(-maxOffset, maxOffset)
        } else {
            offsetX = 0f
            offsetY = 0f
        }
    }

    val currentMedia = media
    val formattedDate = remember(currentMedia?.dateAddedMillis) {
        if (currentMedia != null && currentMedia.dateAddedMillis > 0) {
            DateFormatters.formatFullDateTime(currentMedia.dateAddedMillis)
        } else "Unknown"
    }

    if (currentMedia == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CharcoalDarkest),
            contentAlignment = Alignment.Center
        ) {
            Text("Media file not found", color = TextMuted)
        }
        return
    }

    var manualProtectOverride by remember(currentMedia.id, currentMedia.isProtected) {
        mutableStateOf(currentMedia.isProtected)
    }

    val fileSource = if (!currentMedia.privateStoragePath.isNullOrBlank()) {
        File(currentMedia.privateStoragePath)
    } else {
        Uri.parse(currentMedia.uriString)
    }

    val fileExists = remember(fileSource) {
        if (fileSource is File) fileSource.exists() && fileSource.length() > 0L else true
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
                    text = currentMedia.fileName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1
                )
                Text(
                    text = "${formatBytes(currentMedia.fileSizeBytes)} · $formattedDate",
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentMedia.id > 0L) {
                    IconButton(
                        onClick = {
                            val nextProtect = !manualProtectOverride
                            manualProtectOverride = nextProtect
                            viewModel.toggleMediaProtected(currentMedia.id, nextProtect) { updated ->
                                Toast.makeText(
                                    context,
                                    if (nextProtect) "Protected in Keep Forever Vault" else "Removed from Vault protection",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (manualProtectOverride) Icons.Default.Lock else Icons.Outlined.LockOpen,
                            contentDescription = if (manualProtectOverride) "Protected in Vault" else "Keep Forever in Vault",
                            tint = if (manualProtectOverride) TealAccent else TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (scale > 1.05f) {
                    IconButton(
                        onClick = {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = "Reset zoom",
                            tint = TealAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                IconButton(
                    onClick = {
                        try {
                            val shareUri = if (fileSource is File && fileSource.exists()) {
                                FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    fileSource
                                )
                            } else {
                                Uri.parse(currentMedia.uriString)
                            }
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = currentMedia.mimeType
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Media"))
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Share media file",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        val currentMedia = media
                        if (currentMedia != null && currentMedia.id > 0) {
                            viewModel.deleteMedia(currentMedia.id)
                        } else if (currentMedia?.privateStoragePath != null) {
                            try { File(currentMedia.privateStoragePath).delete() } catch (_: Exception) {}
                        }
                        onNavigateBack()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete media file",
                        tint = StatusDeletedNotice,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Image Canvas with Pinch-to-Zoom & Pan & Double Tap
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(0.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
                .transformable(state = transformState),
            contentAlignment = Alignment.Center
        ) {
            if (!fileExists) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = "Original file is no longer accessible on device storage.",
                        color = StatusDeletedNotice,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "The file may have been moved or removed outside WAMemory.",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            } else {
                AsyncImage(
                    model = fileSource,
                    contentDescription = currentMedia.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY
                        )
                )

                // Zoom badge if zoomed
                if (scale > 1.05f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CharcoalSurface.copy(alpha = 0.85f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Zoom: ${"%.1f".format(scale)}x (Double-tap to reset)",
                            fontSize = 11.sp,
                            color = TealAccent
                        )
                    }
                }
            }
        }

        // Action banner only if this media is an actual video file or video preview
        val isVideoPreviewFrame = currentMedia.mediaType == MediaFileEntity.TYPE_VIDEO ||
                currentMedia.mimeType.startsWith("video/") ||
                currentMedia.fileName.endsWith(".mp4", ignoreCase = true) ||
                currentMedia.fileName.endsWith(".mkv", ignoreCase = true) ||
                currentMedia.fileName.endsWith(".3gp", ignoreCase = true) ||
                currentMedia.fileName.endsWith(".mov", ignoreCase = true)

        if (isVideoPreviewFrame) {
            Surface(
                color = CharcoalSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "🎬 Video Preview Frame",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = if (folders.isEmpty()) {
                                "Connect WhatsApp folder to play video & preserve deleted videos."
                            } else {
                                "Video file not linked yet. Tap Play to scan connected folders."
                            },
                            color = TextMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                    Button(
                        onClick = {
                            if (folders.isEmpty()) {
                                folderPickerLauncher.launch(null)
                            } else {
                                isResolvingVideo = true
                                coroutineScope.launch {
                                    viewModel.scanNow()
                                    val videoPath = viewModel.findPlayableVideo(currentMedia.dateAddedMillis)
                                    isResolvingVideo = false
                                    if (!videoPath.isNullOrBlank() && onNavigateToVideoPlayer != null) {
                                        onNavigateToVideoPlayer(currentMedia.id, videoPath)
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "Video not found in WhatsApp folder. Make sure it is downloaded in WhatsApp.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
                        shape = RoundedCornerShape(8.dp),
                        enabled = !isResolvingVideo
                    ) {
                        if (isResolvingVideo) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.Black, strokeWidth = 2.dp)
                        } else {
                            Text(
                                text = if (folders.isEmpty()) "Connect Folder" else "Play Video",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        // Bottom Info Bar with Metadata
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Original filename: ${currentMedia.fileName}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val isViewOnceFile = NotificationMediaExtractor.isViewOnceArchivePath(currentMedia.privateStoragePath)
                Text(
                    text = when {
                        isViewOnceFile -> "Storage: View Once Photo (App Private, Preserved)"
                        currentMedia.isArchivedToPrivate -> "Storage: App Private Storage (Preserved)"
                        else -> "Storage: Original Media Folder"
                    },
                    fontSize = 11.sp,
                    color = if (isViewOnceFile || currentMedia.isArchivedToPrivate) TealAccent else TextSecondary
                )
                Text(
                    text = "Format: ${currentMedia.mimeType.ifBlank { "image/jpeg" }}",
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }

            if (!currentMedia.aiTags.isNullOrBlank() || !currentMedia.ocrText.isNullOrBlank()) {
                val clipboardManager = LocalClipboardManager.current
                val viewerContext = LocalContext.current
                Spacer(modifier = Modifier.height(8.dp))
                if (!currentMedia.aiTags.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        currentMedia.aiTags.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(4).forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(TealAccent.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(tag, fontSize = 10.sp, color = TealAccent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (!currentMedia.ocrText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CharcoalDarkest)
                            .padding(10.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Extracted Text (Offline OCR)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TealAccent
                                )
                                TextButton(
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(currentMedia.ocrText))
                                        android.widget.Toast.makeText(viewerContext, "OCR text copied", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy OCR", tint = TealAccent, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Copy", fontSize = 11.sp, color = TealAccent)
                                }
                            }
                            Text(
                                text = currentMedia.ocrText,
                                fontSize = 11.sp,
                                color = TextSecondary,
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 96.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        }
    }
}
