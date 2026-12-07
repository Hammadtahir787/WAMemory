package com.wamemory.app.ui.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceElevated
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.InstagramPink
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen
import java.io.File

/**
 * Full-size profile picture (DP/PFP) preview modal triggered by tapping or long-pressing
 * contact avatars, inspired by Instagram and WhatsApp quick profile preview cards.
 */
@Composable
fun AvatarPreviewDialog(
    conversationTitle: String,
    packageName: String?,
    isGroup: Boolean = false,
    firstLetter: String = "",
    avatarFile: File?,
    onDismiss: () -> Unit,
    onOpenChat: (() -> Unit)? = null
) {
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        // Scrim background with tap to dismiss
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            // Main Preview Card
            Column(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 320.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, CharcoalBorder, RoundedCornerShape(18.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {} // Intercept clicks so card doesn't dismiss when tapped
                    )
            ) {
                // Top Header: Title, platform badge, and close button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CharcoalDarkest)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = conversationTitle,
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        // Official Platform badge
                        Spacer(modifier = Modifier.width(6.dp))
                        PlatformBadge(
                            packageName = packageName ?: NotificationMessageEntity.PKG_WHATSAPP,
                            size = 16.dp,
                            showRing = false
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close preview",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Profile Image Area (centered circular DP preview with ambient dark backdrop)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(290.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(CharcoalDarkest, CharcoalSurfaceVariant, CharcoalDarkest)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (avatarFile != null && avatarFile.exists()) {
                        val imageRequest = remember(avatarFile.absolutePath, avatarFile.lastModified()) {
                            ImageRequest.Builder(context)
                                .data(avatarFile)
                                .memoryCacheKey("${avatarFile.absolutePath}_${avatarFile.lastModified()}")
                                .diskCacheKey("${avatarFile.absolutePath}_${avatarFile.lastModified()}")
                                .build()
                        }
                        Box(
                            modifier = Modifier
                                .size(240.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .border(
                                    width = 2.dp,
                                    brush = Brush.linearGradient(
                                        listOf(TealAccent.copy(alpha = 0.5f), CharcoalBorder)
                                    ),
                                    shape = androidx.compose.foundation.shape.CircleShape
                                )
                                .background(CharcoalDarkest),
                            contentAlignment = Alignment.Center
                        ) {
                            SubcomposeAsyncImage(
                                model = imageRequest,
                                contentDescription = "Profile picture for $conversationTitle",
                                contentScale = ContentScale.Crop,
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                                modifier = Modifier.fillMaxSize(),
                                loading = {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = TealAccent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                },
                                error = {
                                    LargeAvatarFallback(isGroup, firstLetter)
                                }
                            )
                        }
                    } else {
                        LargeAvatarFallback(isGroup, firstLetter)
                    }
                }

                // Quick Action Bar (Open Chat & Share Photo)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CharcoalDarkest)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onOpenChat != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onDismiss()
                                    onOpenChat()
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Chat,
                                contentDescription = "Open Chat",
                                tint = TealAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Message",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (avatarFile != null && avatarFile.exists()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    shareAvatarPhoto(context, avatarFile, conversationTitle)
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share Profile Photo",
                                tint = TealAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Share",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LargeAvatarFallback(isGroup: Boolean, firstLetter: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(CharcoalSurfaceVariant, CharcoalSurfaceElevated)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isGroup) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(72.dp)
            )
        } else if (firstLetter.isNotBlank()) {
            Text(
                text = firstLetter,
                color = TextPrimary,
                fontSize = 64.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(72.dp)
            )
        }
    }
}

/**
 * Lightweight circular contact/group DP composable backed by Coil [AsyncImage] (no per-row SubcomposeLayout).
 */
@Composable
fun ContactAvatar(
    avatarFile: File?,
    conversationTitle: String,
    isGroup: Boolean,
    firstLetter: String,
    modifier: Modifier = Modifier,
    letterFontSizeSp: Float = 17f,
    iconSizeDp: Int = 20
) {
    val context = LocalContext.current

    if (avatarFile != null) {
        val filePath = avatarFile.absolutePath
        var isImageReady by remember(filePath) { mutableStateOf(false) }
        val imageRequest = remember(filePath) {
            ImageRequest.Builder(context)
                .data(avatarFile)
                .size(160)
                .memoryCacheKey(filePath)
                .diskCacheKey(filePath)
                .build()
        }
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (!isImageReady) {
                ContactAvatarFallback(
                    isGroup = isGroup,
                    firstLetter = firstLetter,
                    letterFontSizeSp = letterFontSizeSp,
                    iconSizeDp = iconSizeDp
                )
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = "Profile picture for $conversationTitle",
                contentScale = ContentScale.Crop,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                onSuccess = { isImageReady = true },
                onError = { isImageReady = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    } else {
        ContactAvatarFallback(
            isGroup = isGroup,
            firstLetter = firstLetter,
            letterFontSizeSp = letterFontSizeSp,
            iconSizeDp = iconSizeDp,
            modifier = modifier
        )
    }
}

@Composable
fun ContactAvatarFallback(
    isGroup: Boolean,
    firstLetter: String,
    modifier: Modifier = Modifier,
    letterFontSizeSp: Float = 17f,
    iconSizeDp: Int = 20
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (isGroup) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(iconSizeDp.dp)
            )
        } else if (firstLetter.isNotBlank()) {
            Text(
                text = firstLetter,
                color = TextPrimary,
                fontSize = letterFontSizeSp.sp,
                fontWeight = FontWeight.Medium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        } else {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(iconSizeDp.dp)
            )
        }
    }
}

private fun shareAvatarPhoto(context: Context, file: File, conversationTitle: String) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = if (file.name.endsWith(".png", ignoreCase = true)) "image/png" else "image/webp"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share $conversationTitle's photo"))
    } catch (e: Exception) {
        Toast.makeText(context, "Cannot share profile picture: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
