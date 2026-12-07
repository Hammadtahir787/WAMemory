package com.wamemory.app.ui.screens.vault

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.components.PlatformBadge
import com.wamemory.app.ui.components.VoiceNotePlayer
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.AiBlue
import com.wamemory.app.ui.theme.AiTeal
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen
import com.wamemory.app.util.DateFormatters
import java.io.File

@Composable
fun KeepForeverVaultScreen(
    viewModel: KeepForeverVaultViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (conversationTitle: String, packageName: String?, messageId: Long?, conversationId: String?) -> Unit,
    onNavigateToImageViewer: (Long) -> Unit,
    onNavigateToVideoPlayer: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val entries by viewModel.filteredEntries.collectAsStateWithLifecycle()
    val protectedMessages by viewModel.protectedMessages.collectAsStateWithLifecycle()
    val protectedMedia by viewModel.protectedMedia.collectAsStateWithLifecycle()
    val breakdown by viewModel.vaultBreakdown.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(AiTeal.copy(alpha = 0.14f), CharcoalSurface)
                    )
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(AiTeal.copy(alpha = 0.16f))
                    .border(1.dp, AiTeal.copy(alpha = 0.4f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = AiTeal, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "Keep Forever Vault",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimary
                )
                Text(
                    text = "Immune to auto-cleanup · Stored in private vault/",
                    fontSize = 11.sp,
                    color = AiTeal
                )
            }
        }

        // Vault Stats Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(AiTeal.copy(alpha = 0.12f), AiBlue.copy(alpha = 0.08f))
                    )
                )
                .border(1.dp, AiTeal.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("${protectedMessages.size}", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                Text("Messages", fontSize = 11.sp, color = TextSecondary)
            }
            Box(modifier = Modifier.height(24.dp).width(1.dp).background(CharcoalBorder))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${protectedMedia.size}", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = AiTeal)
                Text("Media Files", fontSize = 11.sp, color = TextSecondary)
            }
            Box(modifier = Modifier.height(24.dp).width(1.dp).background(CharcoalBorder))
            Column(horizontalAlignment = Alignment.End) {
                Text(formatBytes(breakdown.vaultSizeBytes), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = WhatsAppGreen)
                Text("Vault Storage", fontSize = 11.sp, color = TextSecondary)
            }
        }

        // Sub-filter chips: All, Messages, Media, Voice Notes
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KeepForeverFilter.values().forEach { filter ->
                val isSelected = selectedFilter == filter
                FilterChip(
                    selected = isSelected,
                    onClick = { viewModel.selectFilter(filter) },
                    label = {
                        Text(
                            text = filter.label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AiTeal.copy(alpha = 0.22f),
                        selectedLabelColor = AiTeal,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = CharcoalBorder,
                        selectedBorderColor = AiTeal.copy(alpha = 0.6f)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(AiTeal.copy(alpha = 0.12f))
                            .border(1.dp, AiTeal.copy(alpha = 0.3f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = AiTeal, modifier = Modifier.size(30.dp))
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Your Keep Forever Vault is empty",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap the Lock icon on any message, voice note, photo, video, or document to protect it permanently from auto-cleanup.",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                        lineHeight = 18.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries, key = { it.key }) { entry ->
                    when (entry) {
                        is ProtectedVaultEntry.ProtectedMessage -> {
                            val msg = entry.message
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(CharcoalSurface)
                                    .border(1.dp, AiTeal.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        onNavigateToConversation(msg.conversationTitle, msg.packageName, msg.id, msg.conversationId)
                                    }
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        PlatformBadge(packageName = msg.packageName, size = 14.dp, showRing = false)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (msg.isGroup) "${msg.conversationTitle} · ${msg.senderName}" else msg.conversationTitle,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            viewModel.unprotectMessage(msg.id)
                                            Toast.makeText(context, "Removed from Vault", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Outlined.LockOpen, contentDescription = "Unlock", tint = AiTeal, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = msg.messageText,
                                    fontSize = 13.5.sp,
                                    color = TextPrimary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Saved ${DateFormatters.formatShortDateTime(entry.protectedTimestamp)}",
                                        fontSize = 11.sp,
                                        color = TextMuted
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = AiTeal, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Open Chat", fontSize = 11.sp, color = AiTeal, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        is ProtectedVaultEntry.ProtectedMedia -> {
                            val media = entry.media
                            val thumbSource = rememberMediaModel(media)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(CharcoalSurface)
                                    .border(1.dp, AiTeal.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        when (media.mediaType) {
                                            MediaFileEntity.TYPE_VIDEO -> onNavigateToVideoPlayer(media.id)
                                            MediaFileEntity.TYPE_IMAGE -> onNavigateToImageViewer(media.id)
                                        }
                                    }
                                    .padding(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (media.mediaType == MediaFileEntity.TYPE_IMAGE || media.mediaType == MediaFileEntity.TYPE_VIDEO) {
                                        AsyncImage(
                                            model = thumbSource,
                                            contentDescription = media.fileName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(CharcoalSurfaceVariant)
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(AiTeal.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val icon = when (media.mediaType) {
                                                MediaFileEntity.TYPE_AUDIO -> Icons.Default.GraphicEq
                                                MediaFileEntity.TYPE_VIDEO -> Icons.Default.Videocam
                                                MediaFileEntity.TYPE_DOCUMENT -> Icons.Default.Description
                                                else -> Icons.Default.Image
                                            }
                                            Icon(icon, contentDescription = null, tint = AiTeal, modifier = Modifier.size(24.dp))
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = media.fileName,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${media.mediaType} · ${formatBytes(media.fileSizeBytes)}",
                                            fontSize = 11.5.sp,
                                            color = TextSecondary
                                        )
                                        Text(
                                            text = "Vaulted ${DateFormatters.formatShortDateTime(entry.protectedTimestamp)}",
                                            fontSize = 10.5.sp,
                                            color = AiTeal
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            viewModel.unprotectMedia(media.id)
                                            Toast.makeText(context, "Removed from Vault", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Icon(Icons.Outlined.LockOpen, contentDescription = "Unlock", tint = AiTeal, modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (media.mediaType == MediaFileEntity.TYPE_AUDIO) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    VoiceNotePlayer(media = media, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

private fun rememberMediaModel(media: MediaFileEntity): Any {
    val path = media.privateStoragePath
    if (!path.isNullOrBlank()) {
        val f = File(path)
        if (f.exists()) return f
    }
    return Uri.parse(media.uriString)
}
