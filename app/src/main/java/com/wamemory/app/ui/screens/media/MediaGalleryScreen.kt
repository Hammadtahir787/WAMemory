package com.wamemory.app.ui.screens.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.components.MediaGridItem
import com.wamemory.app.ui.components.VoiceNotePlayer
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MediaGalleryScreen(
    viewModel: MediaViewModel,
    onNavigateToImageViewer: (Long) -> Unit,
    onNavigateToVideoPlayer: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val mediaList by viewModel.mediaList.collectAsStateWithLifecycle()
    val storageSummary by viewModel.storageSummary.collectAsStateWithLifecycle()
    val folderSubscriptions by viewModel.folderSubscriptions.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val scanFeedbackMessage by viewModel.scanFeedbackMessage.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val selectedMediaForDetails by viewModel.selectedMediaForDetails.collectAsStateWithLifecycle()
    val activeAudioPlaying by viewModel.activeAudioPlaying.collectAsStateWithLifecycle()
    val bookmarkedMediaIds by viewModel.bookmarkedMediaIds.collectAsStateWithLifecycle()
    val selectedMediaIds by viewModel.selectedMediaIds.collectAsStateWithLifecycle()
    val isSelectionMode by viewModel.isSelectionMode.collectAsStateWithLifecycle()

    var isSearchExpanded by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = isSelectionMode) {
        viewModel.exitSelectionMode()
    }

    // SAF Directory picker launcher
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: SecurityException) {
                android.util.Log.e("MediaGallery", "Failed to take persistable URI permission", e)
            }
            viewModel.addFolderSubscription(uri, uri.lastPathSegment ?: "WhatsApp Media")
        }
    }

    data class TabItem(
        val typeKey: String,
        val title: String,
        val icon: ImageVector,
        val count: Int
    )

    val tabs = listOf(
        TabItem("ALL", "All", Icons.Default.PermMedia, storageSummary?.totalFiles ?: mediaList.size),
        TabItem(MediaFileEntity.TYPE_IMAGE, "Photos", Icons.Default.Image, storageSummary?.imageCount ?: 0),
        TabItem(MediaFileEntity.TYPE_VIDEO, "Videos", Icons.Default.Videocam, storageSummary?.videoCount ?: 0),
        TabItem(MediaFileEntity.TYPE_AUDIO, "Voice Notes", Icons.Default.Mic, storageSummary?.audioCount ?: 0),
        TabItem(MediaFileEntity.TYPE_DOCUMENT, "Docs", Icons.Default.Description, storageSummary?.docCount ?: 0)
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Top Header Bar
        if (isSelectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.exitSelectionMode() }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel Selection",
                            tint = TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${selectedMediaIds.size} selected",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val allCurrentIds = mediaList.map { it.id }
                    val areAllSelected = allCurrentIds.isNotEmpty() && selectedMediaIds.size >= allCurrentIds.size
                    TextButton(
                        onClick = {
                            if (areAllSelected) {
                                viewModel.deselectAllMedia()
                            } else {
                                viewModel.selectAllMedia(allCurrentIds)
                            }
                        }
                    ) {
                        Text(
                            text = if (areAllSelected) "Deselect All" else "Select All",
                            color = TealAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    IconButton(
                        onClick = {
                            if (selectedMediaIds.isNotEmpty()) {
                                showBatchDeleteDialog = true
                            }
                        },
                        enabled = selectedMediaIds.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete Selected",
                            tint = if (selectedMediaIds.isNotEmpty()) StatusDeletedNotice else TextMuted
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Media Archive",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    val totalBytes = storageSummary?.totalSizeBytes ?: 0L
                    Text(
                        text = "${storageSummary?.totalFiles ?: mediaList.size} files preserved · ${formatBytes(totalBytes)}",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Multi-select mode trigger
                    IconButton(onClick = { viewModel.enterSelectionMode() }) {
                        Icon(
                            imageVector = Icons.Default.Checklist,
                            contentDescription = "Select Media",
                            tint = TealAccent
                        )
                    }

                    // Search toggle button
                    IconButton(onClick = {
                        isSearchExpanded = !isSearchExpanded
                        if (!isSearchExpanded) viewModel.setSearchQuery("")
                    }) {
                        Icon(
                            imageVector = if (isSearchExpanded) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = "Search",
                            tint = if (isSearchExpanded || searchQuery.isNotEmpty()) TealAccent else TextSecondary
                        )
                    }

                // Sort Order Dropdown
                Box {
                    IconButton(onClick = { showSortMenu = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "Sort",
                            tint = TealAccent
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        modifier = Modifier.background(CharcoalSurface)
                    ) {
                        MediaSortOrder.values().forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = order.displayName,
                                        color = if (sortOrder == order) TealAccent else TextPrimary,
                                        fontWeight = if (sortOrder == order) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 13.sp
                                    )
                                },
                                onClick = {
                                    viewModel.setSortOrder(order)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }

                // Folder subscriptions manager button
                IconButton(onClick = { showFoldersDialog = true }) {
                    Box {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = "Connected Folders",
                            tint = if (folderSubscriptions.isNotEmpty()) TealAccent else TextMuted
                        )
                        if (folderSubscriptions.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(TealAccent)
                            )
                        }
                    }
                }

                // Refresh / Scan Button
                if (isScanning) {
                    Box(
                        modifier = Modifier
                            .padding(8.dp)
                            .size(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = TealAccent,
                            strokeWidth = 2.dp
                        )
                    }
                } else {
                    IconButton(onClick = { viewModel.scanNow() }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Scan Media Now",
                            tint = TealAccent
                        )
                    }
                }
            }
        }
    }

        // Expandable Search Bar
        AnimatedVisibility(
            visible = isSearchExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    placeholder = { Text("Search by filename or path...", fontSize = 13.sp, color = TextMuted) },
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setSearchQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear", tint = TextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CharcoalSurface,
                        unfocusedContainerColor = CharcoalSurface,
                        focusedBorderColor = TealAccent,
                        unfocusedBorderColor = CharcoalBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Interactive Feedback Banner (e.g. "Archived 12 new files")
        scanFeedbackMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, TealAccent.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        color = TealAccent,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.dismissFeedback() },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Prompt if no folder attached yet
        if (folderSubscriptions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, CharcoalBorder, RoundedCornerShape(10.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = TealAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "WhatsApp Media Folder Setup",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Grant SAF access to the WhatsApp Media folder (Android/media/com.whatsapp/WhatsApp/Media) to automatically archive photos, videos, and voice notes.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { folderPickerLauncher.launch(null) },
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = CharcoalDarkest,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Select WhatsApp Media Folder",
                            color = CharcoalDarkest,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Interactive Category Filter Tabs Row with live counters and icons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEach { tab ->
                val isSelected = selectedTab == tab.typeKey
                FilterChip(
                    selected = isSelected,
                    onClick = { viewModel.selectTab(tab.typeKey) },
                    leadingIcon = {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            tint = if (isSelected) CharcoalDarkest else TealAccent,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(tab.title, fontSize = 12.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                            if (tab.count > 0) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (isSelected) CharcoalDarkest.copy(alpha = 0.25f) else CharcoalSurfaceVariant)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "${tab.count}",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) CharcoalDarkest else TextSecondary
                                    )
                                }
                            }
                        }
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealAccent,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = if (isSelected) TealAccent else CharcoalBorder
                    ),
                    shape = RoundedCornerShape(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Content Area
        if (mediaList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(CharcoalSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when (selectedTab) {
                                MediaFileEntity.TYPE_IMAGE -> Icons.Default.Image
                                MediaFileEntity.TYPE_VIDEO -> Icons.Default.Videocam
                                MediaFileEntity.TYPE_AUDIO -> Icons.Default.Mic
                                MediaFileEntity.TYPE_DOCUMENT -> Icons.Default.Description
                                else -> Icons.Default.PermMedia
                            },
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (searchQuery.isNotEmpty()) {
                            "No files matching \"$searchQuery\""
                        } else if (folderSubscriptions.isEmpty()) {
                            "Connect your WhatsApp media folder above to archive photos, videos, and voice notes."
                        } else {
                            "No archived ${if (selectedTab == "ALL") "media" else selectedTab.lowercase()} found yet."
                        },
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap refresh to scan connected folders, or verify permissions.",
                        color = TextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { viewModel.scanNow() },
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan Now", color = TextPrimary, fontSize = 12.sp)
                    }
                }
            }
        } else {
            when (selectedTab) {
                MediaFileEntity.TYPE_AUDIO -> {
                    // Dedicated Voice Note List layout with inline player
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(mediaList, key = { it.id }) { item ->
                            Box {
                                VoiceNotePlayer(
                                    media = item,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                // Quick Share icon in top-right
                                IconButton(
                                    onClick = { shareMediaFile(context, item) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share Voice Note",
                                        tint = TealAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                MediaFileEntity.TYPE_DOCUMENT -> {
                    // Dedicated Document List with Open & Share actions
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(mediaList, key = { it.id }) { item ->
                            val ext = item.fileName.substringAfterLast('.', "").uppercase()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CharcoalSurface)
                                    .border(1.dp, CharcoalBorder, RoundedCornerShape(10.dp))
                                    .clickable { openDocumentExternally(context, item) }
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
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
                                            contentDescription = null,
                                            tint = when (ext) {
                                                "PDF" -> StatusDeletedNotice
                                                "DOC", "DOCX" -> Color(0xFF2196F3)
                                                "XLS", "XLSX" -> Color(0xFF4CAF50)
                                                else -> TealAccent
                                            },
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.fileName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${formatBytes(item.fileSizeBytes)} · ${formatDate(item.dateAddedMillis)}",
                                            fontSize = 11.sp,
                                            color = TextMuted
                                        )
                                    }

                                    IconButton(onClick = { openDocumentExternally(context, item) }) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open", tint = TealAccent, modifier = Modifier.size(20.dp))
                                    }

                                    IconButton(onClick = { shareMediaFile(context, item) }) {
                                        Icon(Icons.Default.Share, contentDescription = "Share", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Grid Layout for Photos, Videos, and All
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(mediaList, key = { it.id }) { item ->
                            val isSelected = item.id in selectedMediaIds
                            MediaGridItem(
                                media = item,
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                onClick = {
                                    if (isSelectionMode) {
                                        viewModel.toggleMediaSelection(item.id)
                                    } else {
                                        when (item.mediaType) {
                                            MediaFileEntity.TYPE_VIDEO -> onNavigateToVideoPlayer(item.id)
                                            MediaFileEntity.TYPE_AUDIO -> viewModel.setActiveAudio(item)
                                            MediaFileEntity.TYPE_DOCUMENT -> openDocumentExternally(context, item)
                                            else -> onNavigateToImageViewer(item.id)
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (isSelectionMode) {
                                        viewModel.toggleMediaSelection(item.id)
                                    } else {
                                        viewModel.enterSelectionMode(item.id)
                                    }
                                },
                                isBookmarked = item.id in bookmarkedMediaIds
                            )
                        }
                    }
                }
            }
        }
    }

    // Audio Playback Dialog (When user taps an audio file in the "All" tab)
    activeAudioPlaying?.let { audioItem ->
        AlertDialog(
            onDismissRequest = { viewModel.setActiveAudio(null) },
            confirmButton = {
                TextButton(onClick = { viewModel.setActiveAudio(null) }) {
                    Text("Close", color = TealAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { shareMediaFile(context, audioItem) }) {
                    Icon(Icons.Default.Share, contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Share", color = TealAccent)
                }
            },
            title = {
                Text("Voice Note Playback", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            },
            text = {
                Column {
                    VoiceNotePlayer(
                        media = audioItem,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            containerColor = CharcoalSurface,
            shape = RoundedCornerShape(14.dp)
        )
    }

    // Interactive Media Details & Actions Modal
    selectedMediaForDetails?.let { detailItem ->
        AlertDialog(
            onDismissRequest = { viewModel.showMediaDetails(null) },
            confirmButton = {
                TextButton(onClick = { viewModel.showMediaDetails(null) }) {
                    Text("Done", color = TealAccent)
                }
            },
            title = {
                Text(
                    text = "Media Details",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = detailItem.fileName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )

                    DetailRow(label = "Category", value = detailItem.mediaType)
                    DetailRow(label = "Size", value = formatBytes(detailItem.fileSizeBytes))
                    DetailRow(label = "Archived Date", value = formatDate(detailItem.dateAddedMillis))
                    DetailRow(
                        label = "Preservation",
                        value = if (detailItem.isArchivedToPrivate) "Preserved in Private Storage" else "Referenced in Media Folder"
                    )
                    if (!detailItem.checksumSha256.isNullOrBlank()) {
                        DetailRow(label = "SHA-256", value = detailItem.checksumSha256.take(16) + "...")
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.setMediaBookmarked(detailItem.id, detailItem.id !in bookmarkedMediaIds) },
                            colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (detailItem.id in bookmarkedMediaIds) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = null,
                                    tint = TealAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (detailItem.id in bookmarkedMediaIds) "Saved" else "Save",
                                    color = TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Button(
                            onClick = {
                                viewModel.showMediaDetails(null)
                                shareMediaFile(context, detailItem)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = TealAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Share",
                                    color = TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Button(
                            onClick = {
                                viewModel.showMediaDetails(null)
                                viewModel.deleteMedia(detailItem.id)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = StatusDeletedNotice.copy(alpha = 0.2f)),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = StatusDeletedNotice,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Delete",
                                    color = StatusDeletedNotice,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            },
            containerColor = CharcoalSurface,
            shape = RoundedCornerShape(14.dp)
        )
    }

    // Folders Subscription Manager Dialog
    if (showFoldersDialog) {
        AlertDialog(
            onDismissRequest = { showFoldersDialog = false },
            confirmButton = {
                TextButton(onClick = { showFoldersDialog = false }) {
                    Text("Close", color = TealAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFoldersDialog = false
                    folderPickerLauncher.launch(null)
                }) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Folder", color = TealAccent)
                }
            },
            title = {
                Text("Connected Media Folders", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (folderSubscriptions.isEmpty()) {
                        Text(
                            text = "No media folders configured. Tap 'Add Folder' to grant access to your WhatsApp media directory.",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    } else {
                        folderSubscriptions.forEach { folder ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CharcoalSurfaceVariant)
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = folder.displayName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = "Auto-scan: ${if (folder.isAutoScanEnabled) "Active" else "Paused"}",
                                            fontSize = 11.sp,
                                            color = TealAccent
                                        )
                                    }

                                    IconButton(onClick = { viewModel.removeFolder(folder.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove",
                                            tint = StatusDeletedNotice,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            containerColor = CharcoalSurface,
            shape = RoundedCornerShape(14.dp)
        )
    }

    // Batch Delete Confirmation Dialog
    if (showBatchDeleteDialog) {
        val count = selectedMediaIds.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            containerColor = CharcoalSurface,
            title = {
                Text(
                    text = "Delete $count items?",
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = "This will permanently remove $count preserved media files from WA Memory storage. This action cannot be undone.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteSelectedMedia()
                        showBatchDeleteDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusDeletedNotice),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Delete", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            shape = RoundedCornerShape(14.dp)
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = TextMuted)
        Text(text = value, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0L) return "Unknown"
    return SimpleDateFormat("dd MMM yyyy, h:mm a", Locale.getDefault()).format(Date(millis))
}

private fun openDocumentExternally(context: Context, media: MediaFileEntity) {
    try {
        val file = if (!media.privateStoragePath.isNullOrBlank()) File(media.privateStoragePath) else null
        val uri = if (file != null && file.exists()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            Uri.parse(media.uriString)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, media.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Open file with..."))
    } catch (_: Exception) {
        Toast.makeText(context, "No app found to open this document", Toast.LENGTH_SHORT).show()
    }
}

private fun shareMediaFile(context: Context, media: MediaFileEntity) {
    try {
        val file = if (!media.privateStoragePath.isNullOrBlank()) File(media.privateStoragePath) else null
        val uri = if (file != null && file.exists()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            Uri.parse(media.uriString)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = media.mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${media.fileName}"))
    } catch (e: Exception) {
        Toast.makeText(context, "Cannot share file: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
