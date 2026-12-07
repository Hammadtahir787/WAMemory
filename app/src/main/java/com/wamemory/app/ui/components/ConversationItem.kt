package com.wamemory.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.StatusEdited
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppBusinessTeal
import com.wamemory.app.ui.theme.WhatsAppGreen
import com.wamemory.app.util.AvatarHelper
import com.wamemory.app.util.DateFormatters

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationItem(
    conversation: ConversationSummary,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val formattedTime = remember(conversation.latestTimestamp) {
        DateFormatters.formatTime12h(conversation.latestTimestamp)
    }

    val firstLetter = remember(conversation.conversationTitle) {
        conversation.conversationTitle.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: ""
    }

    val rawSnippet = remember(conversation.isGroup, conversation.latestSenderName, conversation.latestMessageText) {
        if (conversation.isGroup && conversation.latestSenderName.isNotBlank()) {
            "${conversation.latestSenderName}: ${conversation.latestMessageText}"
        } else {
            conversation.latestMessageText
        }
    }

    val isDeleted = remember(conversation.hasDeletedMessages, conversation.latestMediaTypeHint, rawSnippet) {
        conversation.hasDeletedMessages ||
            NotificationMessageEntity.isDeletedNotice(null, conversation.latestMediaTypeHint, rawSnippet)
    }

    val isEdited = remember(conversation.hasEditedMessages, isDeleted) {
        !isDeleted && conversation.hasEditedMessages
    }

    val isPhoto = remember(conversation.latestMediaTypeHint, rawSnippet) {
        conversation.latestMediaTypeHint == NotificationMessageEntity.MEDIA_HINT_PHOTO ||
            rawSnippet.contains("photo", ignoreCase = true) ||
            rawSnippet.contains("image", ignoreCase = true)
    }

    val isVideoOrReel = remember(conversation.latestMediaTypeHint, rawSnippet) {
        conversation.latestMediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VIDEO ||
            rawSnippet.contains("reel", ignoreCase = true) ||
            rawSnippet.contains("video", ignoreCase = true)
    }

    val isAudio = remember(conversation.latestMediaTypeHint, rawSnippet) {
        conversation.latestMediaTypeHint == NotificationMessageEntity.MEDIA_HINT_AUDIO ||
            conversation.latestMediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
            rawSnippet.contains("audio", ignoreCase = true) ||
            rawSnippet.contains("voice", ignoreCase = true)
    }

    // Clean display text (strip emoji if present like 📷, 🎥, etc.)
    val displaySnippet = remember(rawSnippet, isDeleted) {
        if (isDeleted) {
            "This message was deleted"
        } else {
            rawSnippet
                .replace("📷", "")
                .replace("🎥", "")
                .replace("🎤", "")
                .trim()
        }
    }

    val platformName = when (conversation.packageName) {
        NotificationMessageEntity.PKG_INSTAGRAM -> "Instagram"
        NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> "WhatsApp Business"
        else -> "WhatsApp"
    }

    val accessibleDescription = buildString {
        append(conversation.conversationTitle)
        append(", ")
        append(platformName)
        if (conversation.unreadCount > 0) {
            append(", ${conversation.unreadCount} unread")
        }
        if (isDeleted) {
            append(", deleted message: ")
        } else if (isEdited) {
            append(", edited message: ")
        } else {
            append(". Latest message: ")
        }
        append(displaySnippet)
        append(". Received at ")
        append(formattedTime)
    }

    val context = LocalContext.current
    val avatarVersion by AvatarHelper.avatarVersion.collectAsStateWithLifecycle()
    val avatarFile = remember(conversation.conversationTitle, conversation.packageName, avatarVersion) {
        AvatarHelper.getAvatarFile(
            context = context,
            conversationTitle = conversation.conversationTitle,
            packageName = conversation.packageName
        )
    }

    var showAvatarPreview by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp) // Generous 48dp+ accessible touch target, min 64dp+ row
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = accessibleDescription
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = if (onLongClick != null) {
                    "Show pin options for ${conversation.conversationTitle}"
                } else {
                    null
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Avatar with circular platform badge at bottom-right corner
        Box(
            modifier = Modifier.size(54.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(CharcoalSurfaceVariant)
                    .border(1.dp, CharcoalBorder, CircleShape)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showAvatarPreview = true },
                        onLongClick = { showAvatarPreview = true }
                    ),
                contentAlignment = Alignment.Center
            ) {
                ContactAvatar(
                    avatarFile = avatarFile,
                    conversationTitle = conversation.conversationTitle,
                    isGroup = conversation.isGroup,
                    firstLetter = firstLetter,
                    letterFontSizeSp = 17f,
                    iconSizeDp = 20
                )
            }

            // Official Platform Badge at bottom-right of avatar (20dp, 2dp surface ring)
            PlatformBadge(
                packageName = conversation.packageName,
                size = 20.dp,
                ringWidth = 2.dp,
                ringColor = CharcoalDarkest,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        // 2. Center: Name (semi-bold, 16sp) and 1-line preview with inline vector icon
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = conversation.conversationTitle,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isDeleted) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(StatusDeletedNotice.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = StatusDeletedNotice,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Deleted",
                                color = StatusDeletedNotice,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "This message was deleted",
                        color = TextSecondary.copy(alpha = 0.85f),
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    if (isEdited) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StatusEdited.copy(alpha = 0.15f))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = StatusEdited,
                                    modifier = Modifier.size(10.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Edited",
                                    color = StatusEdited,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    } else if (isPhoto) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = "Photo",
                            tint = TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    } else if (isVideoOrReel) {
                        Icon(
                            imageVector = Icons.Default.PlayCircleOutline,
                            contentDescription = "Video",
                            tint = TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    } else if (isAudio) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = "Voice note",
                            tint = TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    Text(
                        text = displaySnippet,
                        color = if (conversation.unreadCount > 0) TextPrimary else TextSecondary,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 3. Right side: Time on top, message count & unread pill badge below
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.widthIn(min = 52.dp)
        ) {
            Text(
                text = formattedTime,
                color = if (conversation.unreadCount > 0) WhatsAppGreen else TextSecondary.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = if (conversation.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal
            )

            Spacer(modifier = Modifier.height(5.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (conversation.messageCount > 0) {
                    Text(
                        text = "${conversation.messageCount}",
                        color = TextSecondary.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (conversation.unreadCount > 0) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(WhatsAppGreen, com.wamemory.app.ui.theme.AiTeal)
                                )
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (conversation.unreadCount > 99) "99+" else "${conversation.unreadCount}",
                            color = CharcoalDarkest,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }

    if (showAvatarPreview) {
        AvatarPreviewDialog(
            conversationTitle = conversation.conversationTitle,
            packageName = conversation.packageName,
            isGroup = conversation.isGroup,
            firstLetter = firstLetter,
            avatarFile = avatarFile,
            onDismiss = { showAvatarPreview = false },
            onOpenChat = onClick
        )
    }
}
