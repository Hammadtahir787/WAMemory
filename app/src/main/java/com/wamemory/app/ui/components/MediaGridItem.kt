package com.wamemory.app.ui.components

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGridItem(
    media: MediaFileEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    isBookmarked: Boolean = false,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val model = remember(media.id, media.privateStoragePath, media.uriString) {
        if (!media.privateStoragePath.isNullOrBlank()) {
            File(media.privateStoragePath)
        } else {
            Uri.parse(media.uriString)
        }
    }
    val imageRequest = remember(media.id, model) {
        ImageRequest.Builder(context)
            .data(model)
            .size(240)
            .memoryCacheKey("grid_${media.id}")
            .build()
    }

    val typeDescription = when (media.mediaType) {
        MediaFileEntity.TYPE_VIDEO -> "Video"
        MediaFileEntity.TYPE_AUDIO -> "Audio recording"
        MediaFileEntity.TYPE_DOCUMENT -> "Document"
        else -> "Photo"
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .semantics {
                role = Role.Button
                contentDescription = "$typeDescription: ${media.fileName}, size ${formatBytes(media.fileSizeBytes)}. Tap to open, long press for details."
            }
            .clip(RoundedCornerShape(12.dp))
            .background(CharcoalSurface)
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = if (isSelectionMode && isSelected) TealAccent else CharcoalBorder.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp)
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) TealAccent else CharcoalDarkest.copy(alpha = 0.72f))
                    .border(1.5.dp, if (isSelected) TealAccent else Color.White.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = CharcoalDarkest,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        } else if (isBookmarked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(CharcoalDarkest.copy(alpha = 0.72f))
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Bookmark,
                    contentDescription = "Bookmarked media",
                    tint = TealAccent,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        if (media.isProtected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CharcoalDarkest.copy(alpha = 0.82f))
                    .border(0.75.dp, com.wamemory.app.ui.theme.AiTeal.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Protected in Vault",
                    tint = com.wamemory.app.ui.theme.AiTeal,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
        when (media.mediaType) {
            MediaFileEntity.TYPE_IMAGE,
            MediaFileEntity.TYPE_VIDEO -> {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = media.fileName,
                    contentScale = ContentScale.Crop,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )

                // Dark gradient scrim at the bottom for readability
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .aspectRatio(2.5f)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, CharcoalDarkest.copy(alpha = 0.85f))
                            )
                        )
                )

                // Top-left type badge for video
                if (media.mediaType == MediaFileEntity.TYPE_VIDEO) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CharcoalDarkest.copy(alpha = 0.7f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = null,
                                tint = TealAccent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Video",
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // Video play overlay icon in center
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(CharcoalDarkest.copy(alpha = 0.75f))
                            .border(1.5.dp, TealAccent.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play Video",
                            tint = TealAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            MediaFileEntity.TYPE_AUDIO -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(TealAccent.copy(alpha = 0.15f))
                            .border(1.dp, TealAccent.copy(alpha = 0.3f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Voice note / audio",
                            tint = TealAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = media.fileName,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }

            else -> {
                val ext = media.fileName.substringAfterLast('.', "").uppercase()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when (ext) {
                                    "PDF" -> StatusDeletedNotice.copy(alpha = 0.15f)
                                    "DOC", "DOCX" -> Color(0xFF2196F3).copy(alpha = 0.15f)
                                    "XLS", "XLSX" -> Color(0xFF4CAF50).copy(alpha = 0.15f)
                                    else -> TealAccent.copy(alpha = 0.15f)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = "Document",
                            tint = when (ext) {
                                "PDF" -> StatusDeletedNotice
                                "DOC", "DOCX" -> Color(0xFF2196F3)
                                "XLS", "XLSX" -> Color(0xFF4CAF50)
                                else -> TealAccent
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = if (ext.isNotEmpty()) ext else "DOC",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Text(
                        text = media.fileName,
                        fontSize = 10.sp,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // File size badge at bottom-right
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(CharcoalDarkest.copy(alpha = 0.85f))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        ) {
            Text(
                text = formatBytes(media.fileSizeBytes),
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium
            )
        }

        if (isSelectionMode && isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TealAccent.copy(alpha = 0.18f))
            )
        }
    }
}
