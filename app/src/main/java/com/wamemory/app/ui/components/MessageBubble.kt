package com.wamemory.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedBg
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.StatusEdited
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import android.net.Uri
import com.wamemory.app.data.local.entity.MediaFileEntity

@Composable
fun MessageBubble(
    message: NotificationMessageEntity,
    onDelete: (Long) -> Unit,
    isBookmarked: Boolean = false,
    onBookmarkChange: (Boolean) -> Unit = {},
    onViewImage: ((NotificationMessageEntity, File?) -> Unit)? = null,
    onPlayVideo: ((NotificationMessageEntity, File?) -> Unit)? = null,
    isHighlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showOriginalEdit by remember { mutableStateOf(false) }

    val formattedTime = remember(message.timestamp) {
        val sdf = SimpleDateFormat("h:mm a", Locale.getDefault())
        sdf.format(Date(message.timestamp))
    }

    val isSelf = remember(message.senderName) {
        message.senderName.equals("You", ignoreCase = true) ||
                message.senderName.equals("Me", ignoreCase = true)
    }

    val isDeletedNotice = message.status == NotificationMessageEntity.STATUS_DELETED_NOTICE

    val thumbnailFile = remember(message.thumbnailPath) {
        if (!message.thumbnailPath.isNullOrBlank()) {
            val f = File(message.thumbnailPath)
            if (f.exists() && f.length() > 0L) {
                val name = f.name.lowercase()
                if (name.endsWith("_icon.webp") || name.endsWith("_large_icon_big.webp")) {
                    try { f.delete() } catch (_: Exception) {}
                    null
                } else f
            } else null
        } else null
    }

    val isAudioHint = message.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
            message.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_AUDIO

    val bubbleShape = if (isSelf) {
        RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomEnd = 14.dp, bottomStart = 14.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 14.dp)
    }

    val bubbleBackground = when {
        isDeletedNotice -> StatusDeletedBg
        isSelf -> Color(0xFF162B1F)
        else -> CharcoalSurface
    }

    val bubbleBorder = when {
        isHighlighted -> WhatsAppGreen
        isDeletedNotice -> StatusDeletedNotice.copy(alpha = 0.35f)
        isSelf -> Color(0xFF23442E)
        else -> CharcoalBorder
    }

    val borderWidth = if (isHighlighted) 2.dp else 1.dp
    val messageRoleText = if (isSelf) "Sent by you" else if (message.isGroup) "From ${message.senderName}" else "Received"

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = if (isSelf) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(bubbleShape)
                .background(bubbleBackground)
                .border(borderWidth, bubbleBorder, bubbleShape)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Sender & Direction indicator with official platform logo
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlatformBadge(
                        packageName = message.packageName,
                        size = 14.dp,
                        showRing = false
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = messageRoleText,
                        color = if (isSelf) WhatsAppGreen else TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (isDeletedNotice) {
                    StatusBadge(status = message.status)
                } else if (message.isEdited) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(StatusEdited.copy(alpha = 0.15f))
                            .border(0.5.dp, StatusEdited.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(StatusEdited)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Edited",
                                color = StatusEdited,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Thumbnail / Media Preview with accessible description
            if (message.mediaTypeHint != null && message.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                if (isAudioHint && thumbnailFile != null) {
                    val audioEntity = remember(thumbnailFile) {
                        MediaFileEntity(
                            id = 0L,
                            uriString = Uri.fromFile(thumbnailFile).toString(),
                            fileName = thumbnailFile.name,
                            mimeType = "audio/*",
                            fileSizeBytes = thumbnailFile.length(),
                            dateAddedMillis = thumbnailFile.lastModified(),
                            mediaType = MediaFileEntity.TYPE_AUDIO,
                            isArchivedToPrivate = true,
                            privateStoragePath = thumbnailFile.absolutePath,
                            checksumSha256 = ""
                        )
                    }
                    VoiceNotePlayer(
                        media = audioEntity,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                } else if (thumbnailFile != null) {
                    val isVideo = message.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VIDEO
                    val imageRequest = remember(thumbnailFile, message.id) {
                        coil.request.ImageRequest.Builder(context)
                            .data(thumbnailFile)
                            .memoryCacheKey("msg_${message.id}_${thumbnailFile.name}")
                            .diskCacheKey("msg_${message.id}_${thumbnailFile.name}")
                            .crossfade(true)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CharcoalSurfaceVariant)
                            .clickable {
                                if (isVideo) {
                                    onPlayVideo?.invoke(message, thumbnailFile)
                                } else {
                                    onViewImage?.invoke(message, thumbnailFile)
                                }
                            }
                    ) {
                        SubcomposeAsyncImage(
                            model = imageRequest,
                            contentDescription = "Media preview for ${message.mediaTypeHint}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            loading = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(100.dp)
                                        .background(CharcoalSurfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Loading media...", fontSize = 11.sp, color = TextMuted)
                                }
                            },
                            error = {
                                MediaUnavailableTag(hint = message.mediaTypeHint, messageText = message.messageText)
                            }
                        )

                        if (isVideo) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .clickable { onPlayVideo?.invoke(message, thumbnailFile) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Video play action",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                } else {
                    MediaUnavailableTag(
                        hint = message.mediaTypeHint,
                        messageText = message.messageText,
                        onClick = when (message.mediaTypeHint) {
                            NotificationMessageEntity.MEDIA_HINT_VIDEO -> { { onPlayVideo?.invoke(message, null) } }
                            NotificationMessageEntity.MEDIA_HINT_PHOTO -> { { onViewImage?.invoke(message, null) } }
                            else -> null
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            // Message text (muted text, small trash icon for deleted notices)
            if (isDeletedNotice) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Deleted message",
                        tint = StatusDeletedNotice.copy(alpha = 0.8f),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = message.messageText,
                        color = StatusDeletedNotice.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 20.sp
                    )
                }
            } else {
                Text(
                    text = message.messageText,
                    color = TextPrimary,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp
                )
            }

            // Edited Message original text toggle (minimum 48dp touch target, expandable)
            if (message.isEdited && !message.originalText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp) // Touch target minimum 48dp
                        .semantics {
                            role = Role.Button
                            contentDescription = if (showOriginalEdit) {
                                "Hide original message text. Currently showing: ${message.originalText}"
                            } else {
                                "Show original message text before edit"
                            }
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(CharcoalSurfaceVariant)
                        .border(0.75.dp, StatusEdited.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .clickable { showOriginalEdit = !showOriginalEdit }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(StatusEdited)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (showOriginalEdit) "Original message" else "Edited · tap to view original",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StatusEdited
                                )
                            }
                            Icon(
                                imageVector = if (showOriginalEdit) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = StatusEdited,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (showOriginalEdit) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = message.originalText,
                                fontSize = 13.5.sp,
                                color = TextPrimary.copy(alpha = 0.9f),
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Footer metadata: Timestamp, Copy action, Delete action (each 48x48dp touch target)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (message.isEdited) {
                        Text(
                            text = "edited · ",
                            fontSize = 11.sp,
                            color = TextMuted
                        )
                    }

                    Text(
                        text = formattedTime,
                        color = TextMuted,
                        fontSize = 11.5.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onBookmarkChange(!isBookmarked) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (isBookmarked) "Remove message bookmark" else "Bookmark message",
                            tint = if (isBookmarked) WhatsAppGreen else TextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    // Accessible 48x48dp copy button
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("WAMemory message", message.messageText)
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, "Copied message to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy message text",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Accessible 48x48dp delete button
                    IconButton(
                        onClick = { onDelete(message.id) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete this archived message",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaUnavailableTag(hint: String, messageText: String = "", onClick: (() -> Unit)? = null) {
    val isViewOnce = messageText.contains("①") || messageText.contains("view once", ignoreCase = true)
    val (label, icon) = when {
        isViewOnce -> Pair("View Once Photo (no notification preview)", Icons.Default.VisibilityOff)
        hint == NotificationMessageEntity.MEDIA_HINT_PHOTO -> Pair(
            if (onClick != null) "Photo attachment (tap to view)" else "Photo attachment",
            Icons.Default.Image
        )
        hint == NotificationMessageEntity.MEDIA_HINT_VIDEO -> {
            val isReelOrPost = messageText.contains("reel", ignoreCase = true) || messageText.contains("post", ignoreCase = true)
            val baseName = if (isReelOrPost) "Reel / Post" else "Video"
            Pair(if (onClick != null) "$baseName attachment (tap to play)" else "$baseName attachment", Icons.Default.Videocam)
        }
        hint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
        hint == NotificationMessageEntity.MEDIA_HINT_AUDIO -> Pair("Audio or voice note", Icons.Default.Mic)
        hint == NotificationMessageEntity.MEDIA_HINT_STICKER -> Pair("Sticker attachment", Icons.AutoMirrored.Filled.StickyNote2)
        hint == NotificationMessageEntity.MEDIA_HINT_DOCUMENT -> Pair("Document attachment", Icons.Default.BrokenImage)
        else -> Pair("Media attachment", Icons.Default.BrokenImage)
    }

    val tagBorder = when {
        isViewOnce -> Color(0xFFF59E0B).copy(alpha = 0.5f)
        onClick != null -> WhatsAppGreen.copy(alpha = 0.5f)
        else -> CharcoalBorder
    }

    val tagTint = when {
        isViewOnce -> Color(0xFFF59E0B)
        onClick != null -> WhatsAppGreen
        else -> TextSecondary
    }

    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 36.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(CharcoalSurfaceVariant)
        .border(1.dp, tagBorder, RoundedCornerShape(8.dp))
        .let { if (onClick != null) it.clickable { onClick() } else it }
        .padding(horizontal = 10.dp, vertical = 7.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = rowModifier
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tagTint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = if (isViewOnce) Color(0xFFF59E0B) else if (onClick != null) TextPrimary else TextSecondary,
            fontWeight = if (onClick != null || isViewOnce) FontWeight.Medium else FontWeight.Normal
        )
    }
}
