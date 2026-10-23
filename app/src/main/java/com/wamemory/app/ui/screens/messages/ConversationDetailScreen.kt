package com.wamemory.app.ui.screens.messages

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.ui.components.AvatarPreviewDialog
import com.wamemory.app.ui.components.PlatformBadge
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.components.MessageBubble
import com.wamemory.app.util.AvatarHelper
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.DividerColor
import com.wamemory.app.ui.theme.InstagramPink
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.StatusEdited
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.WhatsAppGreen
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun ConversationDetailScreen(
    conversationTitle: String,
    packageName: String? = null,
    targetMessageId: Long? = null,
    viewModel: MessagesViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToImageViewer: (Long, String?) -> Unit = { _, _ -> },
    onNavigateToVideoPlayer: (Long, String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Sorted off the main thread; null = not loaded yet (prevents empty-state flash during slide-in)
    val loadedMessages: List<NotificationMessageEntity>? by remember(conversationTitle, packageName) {
        viewModel.getMessagesFlow(conversationTitle, packageName)
            .map { list -> list.sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR) }
            .flowOn(kotlinx.coroutines.Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    val isLoaded = loadedMessages != null
    val messages: List<NotificationMessageEntity> = loadedMessages ?: emptyList()
    val bookmarkedMessageIds by viewModel.bookmarkedMessageIds.collectAsStateWithLifecycle()
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showVideoHelpDialog by remember { mutableStateOf(false) }
    var videoHelpNoFolder by remember { mutableStateOf(false) }
    var isScanningFolders by remember { mutableStateOf(false) }
    var pendingVideoMessage by remember { mutableStateOf<NotificationMessageEntity?>(null) }
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }
    var showAvatarPreview by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: SecurityException) {
                android.util.Log.e("ConversationDetail", "Failed to take persistable URI permission", e)
            }
            isScanningFolders = true
            viewModel.addFolderAndScan(uri) { newlyArchived ->
                isScanningFolders = false
                val pending = pendingVideoMessage
                if (pending != null) {
                    viewModel.findPlayableVideo(pending) { newPath, _ ->
                        if (!newPath.isNullOrBlank()) {
                            showVideoHelpDialog = false
                            onNavigateToVideoPlayer(-1L, newPath)
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "Folder linked ($newlyArchived files archived). Video still not found - make sure it is downloaded in WhatsApp.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } else {
                    android.widget.Toast.makeText(
                        context,
                        "Folder linked ($newlyArchived media items found).",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(conversationTitle, packageName) {
        // Wait for the slide-in transition to finish so the DB write (unread reset)
        // doesn't re-render the list screen behind us mid-animation
        kotlinx.coroutines.delay(420)
        viewModel.selectConversation(conversationTitle, packageName)
    }

    val firstLetter = remember(conversationTitle) {
        conversationTitle.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: ""
    }
    val activePkg = packageName ?: messages.firstOrNull()?.packageName
    val avatarFile = remember(conversationTitle, activePkg, messages.lastOrNull()?.timestamp) {
        AvatarHelper.getAvatarFile(context, conversationTitle, activePkg)
    }
    val sortedMessages = messages
    val chatStats = remember(sortedMessages) { conversationStats(sortedMessages) }

    var isSearchOpen by remember { mutableStateOf(false) }
    var inChatSearchQuery by remember { mutableStateOf("") }
    var chatFilter by rememberSaveable { mutableStateOf("ALL") } // "ALL", "DELETED", "EDITED"

    val deletedCount = remember(messages) {
        messages.count {
            NotificationMessageEntity.isDeletedNotice(it.status, it.mediaTypeHint, it.messageText)
        }
    }
    val editedCount = remember(messages) {
        messages.count {
            it.isEdited || it.status == NotificationMessageEntity.STATUS_EDITED ||
                !it.originalText.isNullOrBlank() ||
                it.messageText.contains("edited", ignoreCase = true)
        }
    }

    val filteredByStatus = remember(messages, chatFilter) {
        when (chatFilter) {
            "DELETED" -> messages.filter {
                NotificationMessageEntity.isDeletedNotice(it.status, it.mediaTypeHint, it.messageText)
            }
            "EDITED" -> messages.filter {
                it.isEdited || it.status == NotificationMessageEntity.STATUS_EDITED ||
                    !it.originalText.isNullOrBlank() ||
                    it.messageText.contains("edited", ignoreCase = true)
            }
            else -> messages
        }
    }

    val displayedMessages = remember(filteredByStatus, inChatSearchQuery) {
        if (inChatSearchQuery.isBlank()) {
            filteredByStatus
        } else {
            filteredByStatus.filter { msg ->
                msg.messageText.contains(inChatSearchQuery, ignoreCase = true) ||
                    msg.senderName.contains(inChatSearchQuery, ignoreCase = true)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
            .imePadding()
    ) {
        // --- Top App Bar with Contact Name, Platform Icon & Search Action ---
        if (isSearchOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalSurface)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        isSearchOpen = false
                        inChatSearchQuery = ""
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Close search",
                        tint = TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                OutlinedTextField(
                    value = inChatSearchQuery,
                    onValueChange = { inChatSearchQuery = it },
                    placeholder = {
                        Text("Search in this chat...", fontSize = 13.5.sp, color = TextMuted)
                    },
                    singleLine = true,
                    trailingIcon = {
                        if (inChatSearchQuery.isNotBlank()) {
                            IconButton(
                                onClick = { inChatSearchQuery = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Clear search query",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CharcoalSurfaceVariant,
                        unfocusedContainerColor = CharcoalSurfaceVariant,
                        focusedBorderColor = WhatsAppGreen,
                        unfocusedBorderColor = CharcoalBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = WhatsAppGreen
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp)
                )

                IconButton(
                    onClick = {
                        isSearchOpen = false
                        inChatSearchQuery = ""
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel search",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalSurface)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.size(48.dp) // 48x48dp minimum accessible touch target
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Navigate back to conversation list",
                        tint = TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))

                // Contact avatar (DP / PFP) with circular shape & official platform badge
                Box(
                    modifier = Modifier.size(42.dp),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    @OptIn(ExperimentalFoundationApi::class)
                    Box(
                        modifier = Modifier
                            .size(38.dp)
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
                        if (avatarFile != null && avatarFile.exists()) {
                            val imageRequest = remember(avatarFile.absolutePath, avatarFile.lastModified()) {
                                ImageRequest.Builder(context)
                                    .data(avatarFile)
                                    .memoryCacheKey("${avatarFile.absolutePath}_${avatarFile.lastModified()}")
                                    .diskCacheKey("${avatarFile.absolutePath}_${avatarFile.lastModified()}")
                                    .build()
                            }
                            SubcomposeAsyncImage(
                                model = imageRequest,
                                contentDescription = "Profile picture for $conversationTitle",
                                contentScale = ContentScale.Crop,
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                                modifier = Modifier.fillMaxSize(),
                                error = {
                                    if (firstLetter.isNotBlank()) {
                                        Text(
                                            text = firstLetter,
                                            color = TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            )
                        } else if (firstLetter.isNotBlank()) {
                            Text(
                                text = firstLetter,
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Official Platform Badge on avatar corner
                    PlatformBadge(
                        packageName = activePkg,
                        size = 16.dp,
                        ringWidth = 2.dp,
                        ringColor = CharcoalSurface,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = conversationTitle,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        PlatformBadge(
                            packageName = activePkg,
                            size = 15.dp,
                            showRing = false
                        )
                    }
                    Text(
                        text = if (inChatSearchQuery.isNotBlank()) {
                            "${displayedMessages.size} matching"
                        } else {
                            "${messages.size} messages"
                        },
                        fontSize = 11.5.sp,
                        color = TextSecondary
                    )
                }

                // Search-in-chat action
                IconButton(
                    onClick = { isSearchOpen = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search messages in this chat",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Delete conversation action
                IconButton(
                    onClick = { showDeleteConfirmDialog = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete conversation history",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // --- In-Chat Quick Filter Toggle (All / Deleted / Edited) ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InChatFilterToggleChip(
                label = "All",
                count = messages.size,
                selected = chatFilter == "ALL",
                accentColor = WhatsAppGreen,
                onClick = { chatFilter = "ALL" }
            )
            InChatFilterToggleChip(
                label = "Deleted",
                count = deletedCount,
                selected = chatFilter == "DELETED",
                accentColor = StatusDeletedNotice,
                dotColor = StatusDeletedNotice,
                onClick = { chatFilter = "DELETED" }
            )
            InChatFilterToggleChip(
                label = "Edited",
                count = editedCount,
                selected = chatFilter == "EDITED",
                accentColor = StatusEdited,
                dotColor = StatusEdited,
                onClick = { chatFilter = "EDITED" }
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)

        if (!isLoaded) {
            Box(modifier = Modifier.fillMaxSize())
        } else if (displayedMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                if (inChatSearchQuery.isNotBlank()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "No messages match \"$inChatSearchQuery\"",
                            color = TextMuted,
                            fontSize = 13.5.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = { inChatSearchQuery = "" }) {
                            Text("Clear search", color = WhatsAppGreen)
                        }
                    }
                } else {
                    val emptyChatMsg = when (chatFilter) {
                        "DELETED" -> "No deleted messages found in this chat."
                        "EDITED" -> "No edited messages found in this chat."
                        else -> "No messages archived yet in this chat."
                    }
                    Text(
                        text = emptyChatMsg,
                        color = TextMuted,
                        fontSize = 13.5.sp
                    )
                }
            }
        } else {
            val targetIdx = remember(targetMessageId, displayedMessages) {
                if (targetMessageId != null) {
                    displayedMessages.indexOfFirst { it.id == targetMessageId }.takeIf { it >= 0 }
                } else null
            }
            val initialIndex = remember {
                targetIdx ?: (displayedMessages.size - 1).coerceAtLeast(0)
            }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
            var lastCount by remember { mutableStateOf(displayedMessages.size) }
            var highlightedMessageId by remember { mutableStateOf<Long?>(null) }

            LaunchedEffect(targetMessageId, targetIdx) {
                if (targetMessageId != null && targetIdx != null) {
                    highlightedMessageId = targetMessageId
                    listState.animateScrollToItem(targetIdx)
                    kotlinx.coroutines.delay(1500)
                    highlightedMessageId = null
                }
            }

            LaunchedEffect(displayedMessages.size) {
                if (targetMessageId == null && displayedMessages.size > lastCount) {
                    listState.animateScrollToItem(displayedMessages.size)
                }
                lastCount = displayedMessages.size
            }

            val deletedIndices = remember(displayedMessages) {
                displayedMessages.mapIndexedNotNull { idx, msg ->
                    if (NotificationMessageEntity.isDeletedNotice(msg.status, msg.mediaTypeHint, msg.messageText)) idx else null
                }
            }
            val coroutineScope = rememberCoroutineScope()

            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    reverseLayout = false
                ) {
                    itemsIndexed(displayedMessages, key = { _, message -> message.id }) { index, message ->
                        val previous = displayedMessages.getOrNull(index - 1)
                        if (previous == null || !isSameCalendarDay(previous.timestamp, message.timestamp)) {
                            MessageDateSeparator(timestamp = message.timestamp)
                        }
                        MessageBubble(
                            message = message,
                            isHighlighted = message.id == highlightedMessageId,
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                fadeOutSpec = tween(140),
                                placementSpec = spring(stiffness = 700f, dampingRatio = 0.85f)
                            ),
                            onDelete = { viewModel.deleteMessage(it) },
                            isBookmarked = message.id in bookmarkedMessageIds,
                            onBookmarkChange = { bookmarked -> viewModel.setMessageBookmarked(message.id, bookmarked) },
                            onViewImage = { msg, file ->
                                if (file != null && file.exists() && file.length() > 0L) {
                                    onNavigateToImageViewer(-1L, file.absolutePath)
                                } else {
                                    viewModel.findViewableImage(msg) { realImagePath, noFolder ->
                                        if (!realImagePath.isNullOrBlank()) {
                                            onNavigateToImageViewer(-1L, realImagePath)
                                        } else {
                                            val isViewOnce = msg.messageText.contains("①") || msg.messageText.contains("view once", ignoreCase = true)
                                            val messageToast = when {
                                                isViewOnce -> "WhatsApp View Once media is encrypted and not previewed in notifications"
                                                noFolder -> "Connect WhatsApp folder in Settings to view photos"
                                                else -> "Photo was deleted before download could complete"
                                            }
                                            android.widget.Toast.makeText(
                                                context,
                                                messageToast,
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            },
                            onPlayVideo = { msg, file ->
                                val isRealVideo = file != null && (
                                    file.name.endsWith(".mp4", ignoreCase = true) ||
                                    file.name.endsWith(".mkv", ignoreCase = true) ||
                                    file.name.endsWith(".3gp", ignoreCase = true) ||
                                    file.name.endsWith(".mov", ignoreCase = true) ||
                                    file.name.endsWith(".avi", ignoreCase = true)
                                )
                                if (isRealVideo) {
                                    onNavigateToVideoPlayer(-1L, file!!.absolutePath)
                                } else {
                                    pendingVideoMessage = msg
                                    pendingVideoFile = file
                                    android.widget.Toast.makeText(context, "Checking video...", android.widget.Toast.LENGTH_SHORT).show()
                                    viewModel.findPlayableVideo(msg) { realVideoPath, noFolder ->
                                        if (!realVideoPath.isNullOrBlank()) {
                                            onNavigateToVideoPlayer(-1L, realVideoPath)
                                        } else {
                                            videoHelpNoFolder = noFolder
                                            showVideoHelpDialog = true
                                        }
                                    }
                                }
                            }
                        )
                    }
                    item {
                        Spacer(modifier = Modifier.height(72.dp))
                    }
                }

                // Jump to next deleted message button (only when deleted messages exist)
                if (deletedIndices.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(CharcoalSurface)
                            .border(1.dp, StatusDeletedNotice.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                            .clickable {
                                val currentVisible = listState.firstVisibleItemIndex
                                val nextIndex = deletedIndices.firstOrNull { it > currentVisible }
                                    ?: deletedIndices.first()
                                coroutineScope.launch {
                                    listState.animateScrollToItem(nextIndex)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Jump to next deleted message",
                                tint = StatusDeletedNotice,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Next Deleted",
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = {
                Text(
                    "Delete conversation history?",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.semantics { heading() }
                )
            },
            text = {
                Text(
                    "This permanently deletes all archived notifications for \"$conversationTitle\" from your device.",
                    color = TextSecondary,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp
                )
            },
            shape = RoundedCornerShape(14.dp),
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteConversation(conversationTitle, packageName)
                        showDeleteConfirmDialog = false
                        onNavigateBack()
                    },
                    modifier = Modifier.heightIn(min = 48.dp) // 48dp touch target
                ) {
                    Text("Delete", color = StatusDeletedNotice, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp) // 48dp touch target
                ) {
                    Text("Cancel", color = TextSecondary, fontSize = 13.5.sp)
                }
            },
            containerColor = CharcoalSurface
        )
    }

    if (showVideoHelpDialog) {
        AlertDialog(
            onDismissRequest = { if (!isScanningFolders) showVideoHelpDialog = false },
            containerColor = CharcoalSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            icon = {
                Icon(
                    imageVector = if (videoHelpNoFolder) Icons.Default.FolderOpen else Icons.Default.Videocam,
                    contentDescription = null,
                    tint = WhatsAppGreen,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = if (videoHelpNoFolder) "Connect WhatsApp Video Folder" else "Video Not Found on Device",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            },
            text = {
                Column {
                    if (videoHelpNoFolder) {
                        Text(
                            text = "WhatsApp saves videos to your phone's storage. On Android, WAMemory needs permission to read that folder so it can play your videos.\n\n📁 Select this folder in the picker:\nAndroid > media > com.whatsapp > WhatsApp > Media",
                            fontSize = 13.5.sp,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                    } else {
                        Text(
                            text = "The .mp4 video file could not be found in your connected folders.\n\n• Ensure the video has finished downloading in WhatsApp.\n• If you just downloaded it, tap 'Scan Now' to sync.",
                            fontSize = 13.5.sp,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                    }
                    if (isScanningFolders) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = WhatsAppGreen,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Scanning folder for video...", fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (videoHelpNoFolder) {
                            folderPickerLauncher.launch(null)
                        } else {
                            isScanningFolders = true
                            viewModel.scanFolders { newlyArchived ->
                                isScanningFolders = false
                                val pending = pendingVideoMessage
                                if (pending != null) {
                                    viewModel.findPlayableVideo(pending) { newPath, _ ->
                                        if (!newPath.isNullOrBlank()) {
                                            showVideoHelpDialog = false
                                            onNavigateToVideoPlayer(-1L, newPath)
                                        } else {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Scanned $newlyArchived new files. Video still not found in WhatsApp folder.",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
                    enabled = !isScanningFolders
                ) {
                    Text(
                        text = if (videoHelpNoFolder) "Connect Folder" else "Scan Now",
                        color = Color.Black,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val previewFile = pendingVideoFile
                    if (previewFile != null && previewFile.exists()) {
                        TextButton(
                            onClick = {
                                showVideoHelpDialog = false
                                onNavigateToImageViewer(-1L, previewFile.absolutePath)
                            },
                            enabled = !isScanningFolders
                        ) {
                            Text("View Frame", color = TealAccent)
                        }
                    }
                    TextButton(
                        onClick = { showVideoHelpDialog = false },
                        enabled = !isScanningFolders
                    ) {
                        Text("Close", color = TextMuted)
                    }
                }
            }
        )
    }

    if (showAvatarPreview) {
        AvatarPreviewDialog(
            conversationTitle = conversationTitle,
            packageName = activePkg,
            isGroup = false,
            firstLetter = firstLetter,
            avatarFile = avatarFile,
            onDismiss = { showAvatarPreview = false },
            onOpenChat = null
        )
    }
}

@Composable
private fun MessageDateSeparator(timestamp: Long) {
    val dateLabel = remember(timestamp) {
        SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(timestamp))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = dateLabel,
            color = TextSecondary,
            fontSize = 11.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(CharcoalSurfaceVariant)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private fun isSameCalendarDay(first: Long, second: Long): Boolean {
    val formatter = SimpleDateFormat("yyyyMMdd", Locale.US)
    return formatter.format(Date(first)) == formatter.format(Date(second))
}

private data class ConversationStats(
    val total: Int,
    val today: Int,
    val week: Int,
    val media: Int,
    val firstTimestamp: Long,
    val latestTimestamp: Long
)

private fun conversationStats(messages: List<NotificationMessageEntity>): ConversationStats {
    val calendar = Calendar.getInstance()
    calendar.set(Calendar.HOUR_OF_DAY, 0)
    calendar.set(Calendar.MINUTE, 0)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    val todayStart = calendar.timeInMillis
    val weekStart = todayStart - 6L * 24L * 60L * 60L * 1000L
    return ConversationStats(
        total = messages.size,
        today = messages.count { it.timestamp >= todayStart },
        week = messages.count { it.timestamp >= weekStart },
        media = messages.count { !it.mediaTypeHint.isNullOrBlank() && it.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE },
        // The Room flow starts with an empty value while the conversation loads.
        // Keep the stats safe during that short state; timestamps are only rendered
        // once at least one message is present.
        firstTimestamp = messages.minOfOrNull { it.timestamp } ?: 0L,
        latestTimestamp = messages.maxOfOrNull { it.timestamp } ?: 0L
    )
}

private fun formatConversationDate(timestamp: Long): String =
    SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(timestamp))

@Composable
private fun InChatFilterToggleChip(
    label: String,
    count: Int,
    selected: Boolean,
    accentColor: Color,
    dotColor: Color? = null,
    onClick: () -> Unit
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (selected) accentColor else CharcoalSurfaceVariant,
        label = "in chat filter bg"
    )
    val contentColor = if (selected) CharcoalDarkest else TextSecondary

    Box(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (selected) CharcoalDarkest else dotColor)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor
            )
            if (count > 0) {
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "$count",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = contentColor.copy(alpha = if (selected) 0.85f else 0.65f)
                )
            }
        }
    }
}

