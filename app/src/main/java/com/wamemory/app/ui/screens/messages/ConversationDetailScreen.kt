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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.ui.components.AvatarPreviewDialog
import com.wamemory.app.ui.components.ContactAvatar
import com.wamemory.app.ui.components.PlatformBadge
import com.wamemory.app.data.local.dao.ConversationDetailStats
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.service.NotificationParser
import com.wamemory.app.ui.components.MessageBubble
import com.wamemory.app.ui.components.ViewOnceDisplayState
import com.wamemory.app.ui.components.VoiceNotePlayer
import com.wamemory.app.ui.components.resolveViewOnceDisplayState
import com.wamemory.app.util.NotificationMediaExtractor
import com.wamemory.app.util.AvatarHelper
import com.wamemory.app.util.DateFormatters
import com.wamemory.app.util.VoiceNotePermissionHelper
import kotlinx.coroutines.flow.first
import com.wamemory.app.ui.theme.AiBlue
import com.wamemory.app.ui.theme.AiTeal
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
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ConversationDetailScreen(
    conversationTitle: String,
    packageName: String? = null,
    conversationId: String = "",
    targetMessageId: Long? = null,
    viewModel: MessagesViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToImageViewer: (Long, String?) -> Unit = { _, _ -> },
    onNavigateToVideoPlayer: (Long, String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isSearchOpen by remember { mutableStateOf(false) }
    var inChatSearchQuery by remember { mutableStateOf("") }
    var debouncedSearchQuery by remember { mutableStateOf("") }
    var chatFilter by rememberSaveable { mutableStateOf("ALL") } // "ALL", "DELETED", "EDITED"

    LaunchedEffect(inChatSearchQuery) {
        if (inChatSearchQuery.isBlank()) {
            debouncedSearchQuery = ""
        } else {
            kotlinx.coroutines.delay(180L)
            debouncedSearchQuery = inChatSearchQuery
        }
    }

    val pagedMessages = remember(conversationId, conversationTitle, packageName, chatFilter, debouncedSearchQuery) {
        viewModel.getPagedMessagesFlow(
            conversationId = conversationId,
            conversationTitle = conversationTitle,
            packageName = packageName,
            filterMode = chatFilter,
            query = debouncedSearchQuery
        )
    }.collectAsLazyPagingItems()

    val detailStats by remember(conversationId, conversationTitle, packageName) {
        viewModel.getConversationDetailStats(conversationId, conversationTitle, packageName)
    }.collectAsStateWithLifecycle(initialValue = ConversationDetailStats(0, 0, 0))

    val isLoaded by remember {
        derivedStateOf {
            pagedMessages.itemCount > 0 || pagedMessages.loadState.refresh !is LoadState.Loading
        }
    }
    val bookmarkedMessageIds by viewModel.bookmarkedMessageIds.collectAsStateWithLifecycle()
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showVideoHelpDialog by remember { mutableStateOf(false) }
    var videoHelpNoFolder by remember { mutableStateOf(false) }
    var isScanningFolders by remember { mutableStateOf(false) }
    var pendingVideoMessage by remember { mutableStateOf<NotificationMessageEntity?>(null) }
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }
    var activeAudioMedia by remember { mutableStateOf<MediaFileEntity?>(null) }
    var isFindingVoiceNote by remember { mutableStateOf(false) }
    var pendingAudioMessage by remember { mutableStateOf<NotificationMessageEntity?>(null) }
    var showAudioHelpDialog by remember { mutableStateOf(false) }
    var audioHelpMissingPermission by remember { mutableStateOf(false) }
    var audioHelpErrorMessage by remember { mutableStateOf<String?>(null) }
    var showAvatarPreview by remember { mutableStateOf(false) }
    var showCatchMeUpSheet by remember { mutableStateOf(false) }
    var catchMeUpWindow by remember { mutableStateOf(MessagesViewModel.CatchMeUpWindow.LAST_24H) }
    var scrollTargetMessageId by remember(targetMessageId) { mutableStateOf(targetMessageId) }
    val catchMeUpSummary by viewModel.catchMeUpSummary.collectAsStateWithLifecycle()
    val isSummarizing by viewModel.isSummarizing.collectAsStateWithLifecycle()

    val resolveAndPlayAudio: (NotificationMessageEntity, File?) -> Unit = { msg, directFile ->
        val validDirect = directFile?.takeIf { it.exists() && it.length() > 0L }
        if (validDirect != null) {
            activeAudioMedia = resolvePlayableAudioMedia(validDirect.absolutePath, msg.timestamp)
        } else if (!isFindingVoiceNote) {
            pendingAudioMessage = msg
            isFindingVoiceNote = true
            audioHelpErrorMessage = null
            viewModel.findPlayableAudioWithStatus(msg) { result ->
                isFindingVoiceNote = false
                val resolved = result.filePath?.let { path ->
                    resolvePlayableAudioMedia(path, msg.timestamp)
                }
                if (resolved != null) {
                    showAudioHelpDialog = false
                    pendingAudioMessage = null
                    activeAudioMedia = resolved
                } else if (msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                    android.widget.Toast.makeText(
                        context,
                        result.errorMessage ?: "Instagram voice note audio was not exposed in the notification",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                } else {
                    audioHelpMissingPermission = result.missingPermission
                    audioHelpErrorMessage = result.errorMessage ?: MediaRepository.VOICE_NOTE_NOT_FOUND_MESSAGE
                    showAudioHelpDialog = true
                }
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingAudioMessage
        if (granted && pending != null) {
            resolveAndPlayAudio(pending, null)
        } else if (!granted) {
            audioHelpMissingPermission = true
            audioHelpErrorMessage = "Grant All Files Access or select the WhatsApp Voice Notes folder so WAMemory can read .opus files."
            showAudioHelpDialog = true
        }
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val pending = pendingAudioMessage
        if (pending != null && VoiceNotePermissionHelper.hasAllFilesAccess(context)) {
            resolveAndPlayAudio(pending, null)
        }
    }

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
                val pendingVid = pendingVideoMessage
                val pendingAud = pendingAudioMessage
                if (pendingVid != null) {
                    viewModel.findPlayableVideo(pendingVid) { newPath, _ ->
                        if (!newPath.isNullOrBlank()) {
                            showVideoHelpDialog = false
                            pendingVideoMessage = null
                            onNavigateToVideoPlayer(-1L, newPath)
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "Folder linked ($newlyArchived files archived). Video still not found - make sure it is downloaded in WhatsApp.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } else if (pendingAud != null) {
                    viewModel.findPlayableAudioWithStatus(pendingAud) { result ->
                        val resolved = result.filePath?.let { path ->
                            resolvePlayableAudioMedia(path, pendingAud.timestamp)
                        }
                        if (resolved != null) {
                            showAudioHelpDialog = false
                            pendingAudioMessage = null
                            activeAudioMedia = resolved
                        } else {
                            audioHelpMissingPermission = result.missingPermission
                            audioHelpErrorMessage = result.errorMessage ?: MediaRepository.VOICE_NOTE_NOT_FOUND_MESSAGE
                            showAudioHelpDialog = true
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

    LaunchedEffect(conversationId, conversationTitle, packageName) {
        kotlinx.coroutines.delay(150)
        viewModel.selectConversation(conversationTitle, packageName, conversationId)
    }

    val firstLetter = remember(conversationTitle) {
        conversationTitle.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: ""
    }
    val firstLoadedMessage = if (pagedMessages.itemCount > 0) pagedMessages.peek(0) else null
    val activePkg = packageName ?: firstLoadedMessage?.packageName
    val isGroupChat = firstLoadedMessage?.isGroup == true
    val avatarVersion by AvatarHelper.avatarVersion.collectAsStateWithLifecycle()
    val avatarFile = remember(conversationTitle, activePkg, avatarVersion) {
        AvatarHelper.getAvatarFile(context, conversationTitle, activePkg)
    }

    val totalCount = detailStats.totalCount
    val deletedCount = detailStats.deletedCount
    val editedCount = detailStats.editedCount
    val callsCount = detailStats.callsCount
    val viewOnceCount = detailStats.viewOnceCount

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
                        ContactAvatar(
                            avatarFile = avatarFile,
                            conversationTitle = conversationTitle,
                            isGroup = isGroupChat,
                            firstLetter = firstLetter,
                            letterFontSizeSp = 15f,
                            iconSizeDp = 18
                        )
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
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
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
                            "${pagedMessages.itemCount} matching"
                        } else {
                            "$totalCount messages"
                        },
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Catch Me Up pill button (Offline extractive summary)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(AiTeal.copy(alpha = 0.16f), AiBlue.copy(alpha = 0.10f))
                            )
                        )
                        .border(0.75.dp, AiTeal.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .clickable {
                            showCatchMeUpSheet = true
                            viewModel.summarizeConversation(
                                conversationId = conversationId.ifBlank { firstLoadedMessage?.conversationId ?: "" },
                                conversationTitle = conversationTitle,
                                packageName = activePkg,
                                window = catchMeUpWindow
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = "Catch Me Up",
                        tint = AiTeal,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Summary",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = AiTeal,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                // Search-in-chat action
                IconButton(
                    onClick = { isSearchOpen = true },
                    modifier = Modifier.size(40.dp)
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
                    modifier = Modifier.size(40.dp)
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

        // --- In-Chat Quick Filter Toggle (All / Deleted / Edited / Calls) ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InChatFilterToggleChip(
                label = "All",
                count = totalCount,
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
            InChatFilterToggleChip(
                label = "Calls",
                count = callsCount,
                selected = chatFilter == "CALLS",
                accentColor = Color(0xFF14B8A6),
                dotColor = Color(0xFF14B8A6),
                onClick = { chatFilter = "CALLS" }
            )
            InChatFilterToggleChip(
                label = "View Once",
                count = viewOnceCount,
                selected = chatFilter == "VIEW_ONCE",
                accentColor = Color(0xFFF59E0B),
                dotColor = Color(0xFFF59E0B),
                onClick = { chatFilter = "VIEW_ONCE" }
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)

        if (!isLoaded) {
            Box(modifier = Modifier.fillMaxSize())
        } else if (pagedMessages.itemCount == 0) {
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
                        "CALLS" -> "No call logs recorded in this chat."
                        "VIEW_ONCE" -> "No View Once messages archived in this chat."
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
            val listState = rememberLazyListState()
            var highlightedMessageId by remember { mutableStateOf<Long?>(null) }

            LaunchedEffect(scrollTargetMessageId, conversationId, conversationTitle, packageName) {
                val activeTargetId = scrollTargetMessageId
                if (activeTargetId != null && activeTargetId > 0L) {
                    val estimatedPos = viewModel.getMessagePositionDesc(conversationId, conversationTitle, packageName, activeTargetId)
                    var attempts = 0
                    while (attempts < 25) {
                        val loadedCount = pagedMessages.itemCount
                        val matchedIdx = (0 until loadedCount).firstOrNull { pagedMessages.peek(it)?.id == activeTargetId }
                        if (matchedIdx != null) {
                            highlightedMessageId = activeTargetId
                            listState.animateScrollToItem(matchedIdx + 1)
                            kotlinx.coroutines.delay(1500)
                            highlightedMessageId = null
                            break
                        }
                        if (loadedCount > 0 && loadedCount <= estimatedPos) {
                            // Touch last loaded item to trigger Paging append for deeper scroll
                            pagedMessages[loadedCount - 1]
                        }
                        if (loadedCount > 0 && pagedMessages.loadState.append.endOfPaginationReached) {
                            break
                        }
                        attempts++
                        kotlinx.coroutines.delay(120)
                    }
                }
            }

            val loadedDeletedIndices by remember {
                derivedStateOf {
                    val count = pagedMessages.itemCount
                    (0 until count).mapNotNull { idx ->
                        val msg = pagedMessages.peek(idx) ?: return@mapNotNull null
                        if (NotificationMessageEntity.isDeletedNotice(msg.status, msg.mediaTypeHint, msg.messageText)) {
                            idx + 1
                        } else null
                    }
                }
            }
            val coroutineScope = rememberCoroutineScope()

            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    reverseLayout = true
                ) {
                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(72.dp))
                    }

                    items(
                        count = pagedMessages.itemCount,
                        key = pagedMessages.itemKey { it.id }
                    ) { index ->
                        val message = pagedMessages[index] ?: return@items
                        val olderMessage = if (index + 1 < pagedMessages.itemCount) {
                            pagedMessages.peek(index + 1)
                        } else null
                        val showDateSeparator = remember(message.id, olderMessage?.timestamp, message.timestamp) {
                            olderMessage == null || !DateFormatters.isSameCalendarDay(olderMessage.timestamp, message.timestamp)
                        }

                        Column {
                            if (showDateSeparator) {
                                MessageDateSeparator(timestamp = message.timestamp)
                            }
                            MessageBubble(
                                message = message,
                                isHighlighted = message.id == highlightedMessageId,
                                onDelete = { viewModel.deleteMessage(it) },
                                isBookmarked = message.id in bookmarkedMessageIds,
                                onBookmarkChange = { bookmarked -> viewModel.setMessageBookmarked(message.id, bookmarked) },
                                isProtected = message.isProtected,
                                onProtectChange = { protect ->
                                    viewModel.toggleMessageProtected(message.id, protect)
                                    android.widget.Toast.makeText(
                                        context,
                                        if (protect) "Protected in Keep Forever Vault" else "Removed from Vault protection",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onViewImage = { msg, file ->
                                    val isViewOnce = msg.isViewOnce ||
                                        NotificationParser.isExplicitViewOnceMarker(msg.messageText)
                                    if (isViewOnce) {
                                        when (val voState = resolveViewOnceDisplayState(msg)) {
                                            is ViewOnceDisplayState.Captured -> {
                                                onNavigateToImageViewer(-1L, voState.file.absolutePath)
                                            }
                                            is ViewOnceDisplayState.Fallback -> {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "Only metadata was exposed by WhatsApp for this View Once notification",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    } else {
                                        val savedViewOnceFile = msg.viewOnceLocalPath
                                            ?.takeIf { !NotificationMediaExtractor.isInvalidViewOncePreviewPath(it) }
                                            ?.let { File(it) }
                                            ?.takeIf { it.exists() && it.length() > 0L }
                                        val directFile = savedViewOnceFile ?: file?.takeIf { it.exists() && it.length() > 0L }
                                        if (directFile != null) {
                                            onNavigateToImageViewer(-1L, directFile.absolutePath)
                                        } else {
                                            viewModel.findViewableImage(msg) { realImagePath, noFolder ->
                                                if (!realImagePath.isNullOrBlank()) {
                                                    onNavigateToImageViewer(-1L, realImagePath)
                                                } else {
                                                    val messageToast = when {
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
                                },
                                onPlayAudio = { msg, file ->
                                    resolveAndPlayAudio(msg, file)
                                }
                            )
                        }
                    }
                }

                // Jump to next deleted message button (only when deleted messages exist)
                if (deletedCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(CharcoalSurface)
                            .border(1.dp, StatusDeletedNotice.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                            .clickable {
                                if (loadedDeletedIndices.isNotEmpty()) {
                                    val currentVisible = listState.firstVisibleItemIndex
                                    val nextIndex = loadedDeletedIndices.firstOrNull { it > currentVisible }
                                        ?: loadedDeletedIndices.first()
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(nextIndex)
                                    }
                                } else {
                                    chatFilter = "DELETED"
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
                        viewModel.deleteConversation(conversationTitle, packageName, conversationId)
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

    if (isFindingVoiceNote) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = CharcoalSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = {
                Text(
                    text = "Finding Voice Note...",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = TextPrimary
                )
            },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = WhatsAppGreen,
                        strokeWidth = 2.5.dp
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Checking saved archive and latest WhatsApp Voice Notes weekly subfolder...",
                        fontSize = 13.sp,
                        color = TextSecondary,
                        lineHeight = 18.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { isFindingVoiceNote = false }) {
                    Text("Dismiss", color = TextMuted)
                }
            }
        )
    }

    if (showAudioHelpDialog) {
        AlertDialog(
            onDismissRequest = { if (!isScanningFolders && !isFindingVoiceNote) showAudioHelpDialog = false },
            containerColor = CharcoalSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            icon = {
                Icon(
                    imageVector = if (audioHelpMissingPermission) Icons.Default.FolderOpen else Icons.Default.Mic,
                    contentDescription = null,
                    tint = WhatsAppGreen,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = if (audioHelpMissingPermission) "Voice Note Access Required" else "Voice Note Not Found",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            },
            text = {
                Column {
                    Text(
                        text = if (audioHelpMissingPermission) {
                            "${audioHelpErrorMessage ?: "Permission required to read WhatsApp Voice Notes."}\n\nGrant All Files Access (recommended) or select this folder:\nAndroid > media > com.whatsapp > WhatsApp > Media > WhatsApp Voice Notes"
                        } else {
                            "${audioHelpErrorMessage ?: MediaRepository.VOICE_NOTE_NOT_FOUND_MESSAGE}\n\n• Open WhatsApp > Settings > Storage and data and enable Audio auto-download.\n• Or select your WhatsApp Voice Notes folder manually."
                        },
                        fontSize = 13.5.sp,
                        color = TextSecondary,
                        lineHeight = 19.sp
                    )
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
                            Text("Scanning WhatsApp Voice Notes...", fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (audioHelpMissingPermission) {
                            if (!VoiceNotePermissionHelper.hasAllFilesAccess(context)) {
                                allFilesAccessLauncher.launch(VoiceNotePermissionHelper.createAllFilesAccessIntent(context))
                            } else {
                                folderPickerLauncher.launch(VoiceNotePermissionHelper.buildWhatsAppVoiceNotesInitialUri())
                            }
                        } else {
                            val pending = pendingAudioMessage
                            if (pending != null) {
                                showAudioHelpDialog = false
                                resolveAndPlayAudio(pending, null)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
                    enabled = !isScanningFolders && !isFindingVoiceNote
                ) {
                    Text(
                        text = if (audioHelpMissingPermission) "Grant All Files Access" else "Retry Scan",
                        color = Color.Black,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!VoiceNotePermissionHelper.hasAudioReadPermission(context)) {
                        TextButton(
                            onClick = {
                                audioPermissionLauncher.launch(VoiceNotePermissionHelper.getRequiredAudioPermission())
                            },
                            enabled = !isScanningFolders
                        ) {
                            Text("Audio Perm", color = TealAccent)
                        }
                    }
                    TextButton(
                        onClick = {
                            folderPickerLauncher.launch(VoiceNotePermissionHelper.buildWhatsAppVoiceNotesInitialUri())
                        },
                        enabled = !isScanningFolders
                    ) {
                        Text("Select Folder", color = TealAccent)
                    }
                    TextButton(
                        onClick = {
                            showAudioHelpDialog = false
                            pendingAudioMessage = null
                        },
                        enabled = !isScanningFolders
                    ) {
                        Text("Close", color = TextMuted)
                    }
                }
            }
        )
    }

    activeAudioMedia?.let { audioMedia ->
        AlertDialog(
            onDismissRequest = { activeAudioMedia = null },
            containerColor = CharcoalSurface,
            title = {
                Text(
                    text = "Voice Note Player",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
            },
            text = {
                VoiceNotePlayer(media = audioMedia)
            },
            confirmButton = {
                TextButton(onClick = { activeAudioMedia = null }) {
                    Text("Close", color = WhatsAppGreen)
                }
            }
        )
    }

    if (showAvatarPreview) {
        AvatarPreviewDialog(
            conversationTitle = conversationTitle,
            packageName = activePkg,
            isGroup = isGroupChat,
            firstLetter = firstLetter,
            avatarFile = avatarFile,
            onDismiss = { showAvatarPreview = false },
            onOpenChat = null
        )
    }

    if (showCatchMeUpSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCatchMeUpSheet = false },
            containerColor = CharcoalSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
                    Text(
                        text = "Catch Me Up (Offline)",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Key highlights extracted from local Int8 embeddings (MMR)",
                    fontSize = 11.sp,
                    color = TextMuted
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MessagesViewModel.CatchMeUpWindow.values().forEach { w ->
                        val isSelected = catchMeUpWindow == w
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                catchMeUpWindow = w
                                viewModel.summarizeConversation(
                                    conversationId = conversationId.ifBlank { firstLoadedMessage?.conversationId ?: "" },
                                    conversationTitle = conversationTitle,
                                    packageName = activePkg,
                                    window = w
                                )
                            },
                            label = { Text(w.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TealAccent.copy(alpha = 0.2f),
                                selectedLabelColor = TealAccent,
                                containerColor = CharcoalSurfaceVariant,
                                labelColor = TextSecondary
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (isSummarizing) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = TealAccent, modifier = Modifier.size(28.dp))
                    }
                } else {
                    val highlights = catchMeUpSummary?.highlights.orEmpty()
                    if (highlights.isEmpty()) {
                        Text(
                            text = "No indexed messages in this time window yet. Run AI Indexing in Settings to generate local embeddings.",
                            fontSize = 13.sp,
                            color = TextMuted,
                            modifier = Modifier.padding(vertical = 18.dp)
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            highlights.forEach { bullet ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(CharcoalDarkest)
                                        .clickable {
                                            showCatchMeUpSheet = false
                                            scrollTargetMessageId = bullet.messageId
                                        }
                                        .padding(10.dp)
                                ) {
                                    Column {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = bullet.senderName,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = WhatsAppGreen
                                            )
                                            Text(
                                                text = DateFormatters.formatTime12h(bullet.timestamp),
                                                fontSize = 10.5.sp,
                                                color = TextMuted
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = bullet.text,
                                            fontSize = 12.5.sp,
                                            color = TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun MessageDateSeparator(timestamp: Long) {
    val dateLabel = remember(timestamp) {
        DateFormatters.formatDayHeader(timestamp)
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

private fun resolvePlayableAudioMedia(audioPath: String, fallbackTimestamp: Long): MediaFileEntity? {
    if (audioPath.isBlank()) return null
    if (audioPath.startsWith("content://")) {
        val decodedName = Uri.parse(audioPath).lastPathSegment
            ?.substringAfterLast('/')
            ?: "Voice Note"
        return MediaFileEntity(
            id = audioPath.hashCode().toLong(),
            uriString = audioPath,
            fileName = decodedName,
            mimeType = "audio/*",
            fileSizeBytes = 0L,
            dateAddedMillis = fallbackTimestamp,
            mediaType = MediaFileEntity.TYPE_AUDIO,
            isArchivedToPrivate = false,
            privateStoragePath = null,
            checksumSha256 = ""
        )
    }
    val audioFile = File(audioPath)
    if (!audioFile.exists() || audioFile.length() <= 0L) return null
    return MediaFileEntity(
        id = audioFile.absolutePath.hashCode().toLong(),
        uriString = Uri.fromFile(audioFile).toString(),
        fileName = audioFile.name,
        mimeType = com.wamemory.app.util.MediaHelper.getMimeType(audioFile.name),
        fileSizeBytes = audioFile.length(),
        dateAddedMillis = audioFile.lastModified(),
        mediaType = MediaFileEntity.TYPE_AUDIO,
        isArchivedToPrivate = true,
        privateStoragePath = audioFile.absolutePath,
        checksumSha256 = ""
    )
}

