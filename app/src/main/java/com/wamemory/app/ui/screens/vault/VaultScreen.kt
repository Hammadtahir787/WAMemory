package com.wamemory.app.ui.screens.vault

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.components.MessageBubble
import com.wamemory.app.ui.components.PlatformBadge
import com.wamemory.app.ui.components.VoiceNotePlayer
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.InstagramPink
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultScreen(
    viewModel: VaultViewModel,
    onNavigateToImageViewer: (Long) -> Unit,
    onNavigateToVideoPlayer: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val allMedia by viewModel.allMedia.collectAsStateWithLifecycle()
    val photoMedia by viewModel.photoMedia.collectAsStateWithLifecycle()
    val videoMedia by viewModel.videoMedia.collectAsStateWithLifecycle()
    val audioMedia by viewModel.audioMedia.collectAsStateWithLifecycle()
    val allMessages by viewModel.allMessages.collectAsStateWithLifecycle()
    val filteredMessages by viewModel.filteredMessages.collectAsStateWithLifecycle()
    val messageQuery by viewModel.messageQuery.collectAsStateWithLifecycle()
    val messageSourceFilter by viewModel.messageSourceFilter.collectAsStateWithLifecycle()
    val messageDatePreset by viewModel.messageDatePreset.collectAsStateWithLifecycle()
    val vaultItems by viewModel.vaultItems.collectAsStateWithLifecycle()
    val filteredVaultItems by viewModel.filteredVaultItems.collectAsStateWithLifecycle()
    val vaultAllSourceFilter by viewModel.vaultAllSourceFilter.collectAsStateWithLifecycle()
    val folderSubscriptions by viewModel.folderSubscriptions.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val scanFeedbackMessage by viewModel.scanFeedbackMessage.collectAsStateWithLifecycle()

    // SAF Directory picker launcher
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: SecurityException) {
                android.util.Log.e("VaultScreen", "Failed to take persistable URI permission", e)
            }
            viewModel.addFolderSubscription(uri, uri.lastPathSegment ?: "WhatsApp Media")
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "WAMemory Vault",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                val totalItems = allMedia.size + allMessages.size
                AnimatedContent(targetState = totalItems, label = "vault archive count") { count ->
                    Text(
                        text = "$count items archived",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = TealAccent,
                        strokeWidth = 2.dp
                    )
                } else {
                    IconButton(onClick = { viewModel.scanNow() }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Scan Media",
                            tint = TealAccent
                        )
                    }
                }

                IconButton(onClick = { folderPickerLauncher.launch(null) }) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Select WhatsApp Media Folder",
                        tint = TealAccent
                    )
                }
            }
        }

        // Scan feedback banner
        scanFeedbackMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CharcoalSurface)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = msg, fontSize = 12.sp, color = TealAccent, modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = { viewModel.dismissFeedback() },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Default.Close, "Dismiss", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Folder prompt when no folders attached
        if (folderSubscriptions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, CharcoalBorder, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, null, tint = TealAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = "WhatsApp Media Folder Access",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Grant access to WhatsApp Media folder to index and archive photos, videos, and voice notes from WhatsApp.",
                        fontSize = 11.sp, color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { folderPickerLauncher.launch(null) },
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Add, null, tint = CharcoalDarkest, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("Select Media Folder", color = CharcoalDarkest, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Tab Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VaultTab.entries.forEach { tab ->
                val count = when (tab) {
                    VaultTab.ALL -> allMedia.size + allMessages.size
                    VaultTab.PHOTOS -> photoMedia.size
                    VaultTab.VIDEOS -> videoMedia.size
                    VaultTab.VOICE_NOTES -> audioMedia.size
                    VaultTab.MESSAGES -> allMessages.size
                }
                FilterChip(
                    selected = selectedTab == tab,
                    onClick = { viewModel.selectTab(tab) },
                    label = {
                        Text(
                            "${tab.label} ($count)",
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealAccent,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )
            }
        }

        // The content transition is keyed only by a real tab change, so it never
        // replays when the archive data flow recomposes.
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                (fadeIn(tween(160)) + slideInHorizontally(
                    initialOffsetX = { it / 14 },
                    animationSpec = tween(180)
                )).togetherWith(fadeOut(tween(100)))
            },
            label = "vault category"
        ) { activeTab ->
        when (activeTab) {
            VaultTab.ALL -> AllTab(
                vaultItems = filteredVaultItems,
                selectedSource = vaultAllSourceFilter,
                onSourceSelect = { viewModel.setVaultAllSourceFilter(it) },
                onImageClick = onNavigateToImageViewer,
                onVideoClick = onNavigateToVideoPlayer,
                onDeleteMessage = { viewModel.deleteMessage(it) }
            )
            VaultTab.PHOTOS -> PhotosTab(
                photos = photoMedia,
                onImageClick = onNavigateToImageViewer,
                onSelectFolder = { folderPickerLauncher.launch(null) },
                onRefreshScan = { viewModel.scanNow() },
                isScanning = isScanning
            )
            VaultTab.VIDEOS -> VideosTab(
                videos = videoMedia,
                onVideoClick = onNavigateToVideoPlayer
            )
            VaultTab.VOICE_NOTES -> VoiceNotesTab(
                audioFiles = audioMedia
            )
            VaultTab.MESSAGES -> MessagesTab(
                messages = filteredMessages,
                allMessages = allMessages,
                query = messageQuery,
                onQueryChange = { viewModel.setMessageQuery(it) },
                selectedSource = messageSourceFilter,
                onSourceSelect = { viewModel.setMessageSourceFilter(it) },
                selectedDatePreset = messageDatePreset,
                onDatePresetSelect = { viewModel.setMessageDatePreset(it) },
                totalCount = allMessages.size,
                onDeleteMessage = { viewModel.deleteMessage(it) }
            )
        }
        }
    }
}

// ── All Tab: unified chronological timeline ──────────────────────────────────

@Composable
private fun AllTab(
    vaultItems: List<VaultItem>,
    selectedSource: String,
    onSourceSelect: (String) -> Unit,
    onImageClick: (Long) -> Unit,
    onVideoClick: (Long) -> Unit,
    onDeleteMessage: (Long) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Source Filter Chips for All Tab
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(CharcoalSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val waCount = remember(vaultItems) {
                vaultItems.count { item ->
                    when (item) {
                        is VaultItem.MediaItem -> true
                        is VaultItem.MessageItem -> item.message.packageName.contains("whatsapp", ignoreCase = true)
                    }
                }
            }
            val igCount = remember(vaultItems) {
                vaultItems.count { item ->
                    when (item) {
                        is VaultItem.MediaItem -> false
                        is VaultItem.MessageItem -> item.message.packageName.contains("instagram", ignoreCase = true)
                    }
                }
            }
            val sources = listOf(
                "ALL" to "All (${vaultItems.size})",
                "WHATSAPP" to if (waCount > 0) "WhatsApp ($waCount)" else "WhatsApp",
                "INSTAGRAM" to if (igCount > 0) "Instagram ($igCount)" else "Instagram"
            )
            sources.forEach { (srcKey, label) ->
                val isSelected = selectedSource == srcKey
                val chipContainerColor = if (isSelected) {
                    if (srcKey == "INSTAGRAM") InstagramPink else TealAccent
                } else CharcoalSurfaceVariant

                val chipLabelColor = if (isSelected) CharcoalDarkest else TextSecondary

                FilterChip(
                    selected = isSelected,
                    onClick = { onSourceSelect(srcKey) },
                    leadingIcon = if (srcKey != "ALL") {
                        {
                            PlatformBadge(
                                packageName = srcKey,
                                size = 15.dp,
                                showRing = false
                            )
                        }
                    } else null,
                    label = {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            softWrap = false,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = chipContainerColor,
                        selectedLabelColor = chipLabelColor,
                        containerColor = CharcoalSurfaceVariant,
                        labelColor = TextSecondary
                    )
                )
            }
        }

        if (vaultItems.isEmpty()) {
            val emptyMsg = when (selectedSource) {
                "INSTAGRAM" -> "No Instagram notifications archived yet."
                "WHATSAPP" -> "No WhatsApp notifications or media archived yet."
                else -> "No archived items yet.\nCapture notifications and attach a media folder to start archiving."
            }
            EmptyState(emptyMsg)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(vaultItems, key = { it.id }) { item ->
                    when (item) {
                        is VaultItem.MediaItem -> {
                            MediaListCard(
                                media = item.media,
                                onClick = {
                                    if (item.media.mediaType == MediaFileEntity.TYPE_VIDEO) {
                                        onVideoClick(item.media.id)
                                    } else if (item.media.mediaType == MediaFileEntity.TYPE_AUDIO) {
                                        // Audio handled inline
                                    } else {
                                        onImageClick(item.media.id)
                                    }
                                }
                            )
                        }
                        is VaultItem.MessageItem -> {
                            MessageBubble(
                                message = item.message,
                                onDelete = onDeleteMessage
                            )
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

// ── Photos Tab: grid of images ───────────────────────────────────────────────

@Composable
private fun PhotosTab(
    photos: List<MediaFileEntity>,
    onImageClick: (Long) -> Unit,
    onSelectFolder: () -> Unit,
    onRefreshScan: () -> Unit,
    isScanning: Boolean
) {
    if (photos.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "No photos archived yet",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = "Grant access to WhatsApp's media folder (or WhatsApp Images) and tap Scan to archive incoming and sent photos.",
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onSelectFolder,
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, null, tint = CharcoalDarkest, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Select Media Folder", color = CharcoalDarkest, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = onRefreshScan,
                        enabled = !isScanning,
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurface),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, CharcoalBorder, RoundedCornerShape(8.dp))
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = TealAccent, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, null, tint = TealAccent, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isScanning) "Scanning..." else "Scan Now", color = TextPrimary, fontSize = 12.sp)
                    }
                }
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(photos, key = { it.id }) { media ->
            MediaThumbnailCell(
                media = media,
                onClick = { onImageClick(media.id) }
            )
        }
    }
}

// ── Videos Tab: grid of video thumbnails ─────────────────────────────────────

@Composable
private fun VideosTab(
    videos: List<MediaFileEntity>,
    onVideoClick: (Long) -> Unit
) {
    if (videos.isEmpty()) {
        EmptyState("No videos archived yet.\nGrant access to WhatsApp's media folder and tap refresh to scan.")
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(videos, key = { it.id }) { media ->
            MediaThumbnailCell(
                media = media,
                onClick = { onVideoClick(media.id) },
                showPlayOverlay = true
            )
        }
    }
}

// ── Voice Notes Tab: list with audio players ─────────────────────────────────

@Composable
private fun VoiceNotesTab(audioFiles: List<MediaFileEntity>) {
    if (audioFiles.isEmpty()) {
        EmptyState("No voice notes or audio files archived yet.\nGrant access to WhatsApp's media folder to scan for audio.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(audioFiles, key = { it.id }) { media ->
            VoiceNotePlayer(media = media)
        }
        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

// ── Messages Tab: searchable archived messages ───────────────────────────────

@Composable
private fun MessagesTab(
    messages: List<NotificationMessageEntity>,
    allMessages: List<NotificationMessageEntity> = emptyList(),
    query: String,
    onQueryChange: (String) -> Unit,
    selectedSource: String,
    onSourceSelect: (String) -> Unit,
    selectedDatePreset: String,
    onDatePresetSelect: (String) -> Unit,
    totalCount: Int,
    onDeleteMessage: (Long) -> Unit
) {
    val waCount = remember(allMessages) {
        allMessages.count { it.packageName.contains("whatsapp", ignoreCase = true) }
    }
    val igCount = remember(allMessages) {
        allMessages.count { it.packageName.contains("instagram", ignoreCase = true) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Search & Filter Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            // Search Input
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search sender, conversation, message...", fontSize = 12.sp, color = TextMuted) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = "Search", tint = TealAccent, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear", tint = TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TealAccent,
                    unfocusedBorderColor = CharcoalSurfaceVariant,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = TealAccent
                ),
                shape = RoundedCornerShape(10.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Source Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val sources = listOf(
                    "ALL" to if (totalCount > 0) "All ($totalCount)" else "All Sources",
                    "WHATSAPP" to if (waCount > 0) "WhatsApp ($waCount)" else "WhatsApp",
                    "INSTAGRAM" to if (igCount > 0) "Instagram ($igCount)" else "Instagram"
                )
                sources.forEach { (srcKey, label) ->
                    val isSelected = selectedSource == srcKey
                    val chipContainerColor = if (isSelected) {
                        if (srcKey == "INSTAGRAM") InstagramPink else TealAccent
                    } else CharcoalSurfaceVariant

                    val chipLabelColor = if (isSelected) CharcoalDarkest else TextSecondary

                    FilterChip(
                        selected = isSelected,
                        onClick = { onSourceSelect(srcKey) },
                        leadingIcon = if (srcKey != "ALL") {
                            {
                                PlatformBadge(
                                    packageName = srcKey,
                                    size = 15.dp,
                                    showRing = false
                                )
                            }
                        } else null,
                        label = {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                softWrap = false,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = chipContainerColor,
                            selectedLabelColor = chipLabelColor,
                            containerColor = CharcoalSurfaceVariant,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Date Range Preset Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val datePresets = listOf(
                    "ALL" to "Anytime",
                    "TODAY" to "Today",
                    "WEEK" to "Past 7 Days",
                    "MONTH" to "Past 30 Days"
                )
                datePresets.forEach { (presetKey, label) ->
                    val isSelected = selectedDatePreset == presetKey
                    FilterChip(
                        selected = isSelected,
                        onClick = { onDatePresetSelect(presetKey) },
                        label = {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                softWrap = false,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = TealAccent,
                            selectedLabelColor = CharcoalDarkest,
                            containerColor = CharcoalSurfaceVariant,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            // Results count indicator
            val countText = when {
                totalCount == 0 -> "No archived messages"
                messages.size == totalCount -> "All $totalCount messages"
                else -> {
                    val dateFilterName = when (selectedDatePreset) {
                        "TODAY" -> "Today"
                        "WEEK" -> "Past 7 Days"
                        "MONTH" -> "Past 30 Days"
                        else -> null
                    }
                    val sourceFilterName = when (selectedSource) {
                        "WHATSAPP" -> "WhatsApp"
                        "INSTAGRAM" -> "Instagram"
                        else -> null
                    }
                    val filterContext = listOfNotNull(sourceFilterName, dateFilterName).joinToString(" · ")
                    if (filterContext.isNotEmpty()) {
                        "Showing ${messages.size} messages from $filterContext (out of $totalCount total)"
                    } else {
                        "Showing ${messages.size} of $totalCount messages"
                    }
                }
            }
            Text(
                text = countText,
                fontSize = 11.sp,
                color = TextMuted,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp)
            )
        }

        if (messages.isEmpty()) {
            val emptyMsg = if (totalCount == 0) {
                "No notification messages archived yet.\nCapture WhatsApp or Instagram notifications to view them here."
            } else {
                "No archived messages match your current search/filter criteria."
            }
            EmptyState(emptyMsg)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(messages, key = { it.id }) { message ->
                    MessageBubble(
                        message = message,
                        onDelete = onDeleteMessage
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

// ── Shared components ────────────────────────────────────────────────────────

@Composable
private fun MediaThumbnailCell(
    media: MediaFileEntity,
    onClick: () -> Unit,
    showPlayOverlay: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.95f else 1f,
        animationSpec = spring(stiffness = 800f, dampingRatio = 0.76f),
        label = "vault thumbnail press"
    )
    val tilt by animateFloatAsState(
        targetValue = if (isPressed) 2f else 0f,
        animationSpec = spring(stiffness = 800f, dampingRatio = 0.76f),
        label = "vault thumbnail tilt"
    )
    val model = if (!media.privateStoragePath.isNullOrBlank()) {
        File(media.privateStoragePath)
    } else {
        Uri.parse(media.uriString)
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationX = tilt
                cameraDistance = 18f * density
                shadowElevation = if (isPressed) 10f else 3f
            }
            .clip(RoundedCornerShape(8.dp))
            .background(CharcoalSurface)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    ) {
        SubcomposeAsyncImage(
            model = model,
            contentDescription = media.fileName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = {
                Box(
                    modifier = Modifier.fillMaxSize().background(CharcoalSurfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = TealAccent,
                        strokeWidth = 2.dp
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier.fillMaxSize().background(CharcoalSurfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.BrokenImage,
                        contentDescription = "Unavailable",
                        tint = TextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        )

        // Video play overlay
        if (showPlayOverlay) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(CharcoalDarkest.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = TealAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Size badge
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(CharcoalDarkest.copy(alpha = 0.75f))
                .padding(horizontal = 3.dp, vertical = 1.dp)
        ) {
            Text(formatBytes(media.fileSizeBytes), color = Color.White, fontSize = 8.sp)
        }
    }
}

@Composable
private fun MediaListCard(
    media: MediaFileEntity,
    onClick: () -> Unit
) {
    val formattedDate = remember(media.dateAddedMillis) {
        if (media.dateAddedMillis > 0)
            SimpleDateFormat("h:mm a · dd MMM", Locale.getDefault()).format(Date(media.dateAddedMillis))
        else "Unknown"
    }

    val typeIcon = when (media.mediaType) {
        MediaFileEntity.TYPE_IMAGE -> Icons.Default.Image
        MediaFileEntity.TYPE_VIDEO -> Icons.Default.Videocam
        MediaFileEntity.TYPE_AUDIO -> Icons.Default.GraphicEq
        else -> Icons.Default.AudioFile
    }

    // For audio files, show inline player
    if (media.mediaType == MediaFileEntity.TYPE_AUDIO) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            VoiceNotePlayer(media = media)
        }
        return
    }

    // For image/video files, show card with thumbnail
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(CharcoalSurface)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val model = if (!media.privateStoragePath.isNullOrBlank()) {
            File(media.privateStoragePath) as Any
        } else {
            Uri.parse(media.uriString) as Any
        }

        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(CharcoalSurfaceVariant)
        ) {
            SubcomposeAsyncImage(
                model = model,
                contentDescription = media.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(typeIcon, null, tint = TextMuted, modifier = Modifier.size(24.dp))
                    }
                }
            )
            if (media.mediaType == MediaFileEntity.TYPE_VIDEO) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = media.fileName,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row {
                Icon(typeIcon, null, tint = TealAccent, modifier = Modifier.size(12.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "${media.mediaType} · ${formatBytes(media.fileSizeBytes)}",
                    fontSize = 11.sp,
                    color = TextSecondary
                )
            }
            Text(
                text = formattedDate,
                fontSize = 10.sp,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    AnimatedVisibility(
        visible = true,
        enter = fadeIn(tween(180)) + slideInHorizontally(
            initialOffsetX = { it / 16 },
            animationSpec = tween(200)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = TextMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp
            )
        }
    }
}
