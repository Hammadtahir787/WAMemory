package com.wamemory.app.ui.screens.messages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.components.ConversationItem
import com.wamemory.app.ui.components.PlatformBadge
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.InstagramPink
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.StatusEdited
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppBusinessTeal
import com.wamemory.app.ui.theme.WhatsAppGreen
import java.util.Calendar

@Composable
fun ConversationListScreen(
    viewModel: MessagesViewModel,
    onNavigateToConversation: (String, String?) -> Unit,
    onNavigateToSearch: () -> Unit,
    onNavigateToBookmarks: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val pinnedConversationKeys by viewModel.pinnedConversationKeys.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val totalUnreadCount = remember(conversations) { conversations.sumOf { it.unreadCount } }
    var conversationForPinAction by remember { mutableStateOf<ConversationSummary?>(null) }

    // Persistent 1-tap filter: All | WhatsApp | Instagram | Business
    var selectedFilter by rememberSaveable { mutableStateOf("ALL") }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val focusManager = LocalFocusManager.current
    val searchInteractionSource = remember { MutableInteractionSource() }
    val isSearchFocused by searchInteractionSource.collectIsFocusedAsState()

    val conversationListState = rememberLazyListState()

    // Fast memory filtering for instant search and platform switching
    val filteredList = remember(conversations, selectedFilter, searchQuery) {
        conversations.filter { conv ->
            val matchesFilter = when (selectedFilter) {
                "WHATSAPP" -> conv.packageName == NotificationMessageEntity.PKG_WHATSAPP
                "INSTAGRAM" -> conv.packageName == NotificationMessageEntity.PKG_INSTAGRAM
                "WA_BUSINESS" -> conv.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
                "DELETED" -> conv.hasDeletedMessages
                "EDITED" -> conv.hasEditedMessages
                else -> true
            }
            val matchesQuery = searchQuery.isBlank() ||
                conv.conversationTitle.contains(searchQuery, ignoreCase = true) ||
                conv.latestMessageText.contains(searchQuery, ignoreCase = true)

            matchesFilter && matchesQuery
        }
    }

    // Grouping by date headers: Today, Yesterday, Earlier
    val groupedConversations = remember(filteredList) {
        val todayList = mutableListOf<ConversationSummary>()
        val yesterdayList = mutableListOf<ConversationSummary>()
        val earlierList = mutableListOf<ConversationSummary>()

        val now = Calendar.getInstance()
        val itemCal = Calendar.getInstance()

        filteredList.forEach { conv ->
            itemCal.timeInMillis = conv.latestTimestamp
            val isSameYear = now.get(Calendar.YEAR) == itemCal.get(Calendar.YEAR)
            val dayDiff = if (isSameYear) {
                now.get(Calendar.DAY_OF_YEAR) - itemCal.get(Calendar.DAY_OF_YEAR)
            } else {
                -1
            }

            when (dayDiff) {
                0 -> todayList.add(conv)
                1 -> yesterdayList.add(conv)
                else -> earlierList.add(conv)
            }
        }

        buildList {
            if (todayList.isNotEmpty()) add("Today" to todayList)
            if (yesterdayList.isNotEmpty()) add("Yesterday" to yesterdayList)
            if (earlierList.isNotEmpty()) add("Earlier" to earlierList)
        }
    }

    val waConversations = remember(conversations) { conversations.filter { it.packageName == NotificationMessageEntity.PKG_WHATSAPP } }
    val igConversations = remember(conversations) { conversations.filter { it.packageName == NotificationMessageEntity.PKG_INSTAGRAM } }
    val bizConversations = remember(conversations) { conversations.filter { it.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS } }
    val deletedConversations = remember(conversations) {
        conversations.filter { it.hasDeletedMessages }
    }
    val editedConversations = remember(conversations) {
        conversations.filter { it.hasEditedMessages }
    }
    val totalMessagesCount = remember(conversations) { conversations.sumOf { it.messageCount } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
            .imePadding()
    ) {
        // --- 1. Top Bar: Header & Actions with overflow menu ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Chats",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = "${conversations.size} chats · $totalMessagesCount messages" +
                        if (totalUnreadCount > 0) " · $totalUnreadCount unread" else "",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // "Mark all read" with clear icon and unread dot
                IconButton(
                    onClick = {
                        if (totalUnreadCount > 0) {
                            viewModel.markAllAsRead()
                            android.widget.Toast.makeText(
                                context,
                                "All $totalUnreadCount unread messages marked as read",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "All chats are already read",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Icon(
                            imageVector = Icons.Default.DoneAll,
                            contentDescription = "Mark all chats as read",
                            tint = if (totalUnreadCount > 0) WhatsAppGreen else TextSecondary.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp)
                        )
                        if (totalUnreadCount > 0) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(WhatsAppGreen)
                            )
                        }
                    }
                }

                // Saved Bookmarks Button
                IconButton(
                    onClick = onNavigateToBookmarks,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = "Saved bookmarks",
                        tint = WhatsAppGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Overflow Menu for secondary options
                var menuExpanded by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More options",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(CharcoalSurface)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Mark all as read", color = TextPrimary) },
                            leadingIcon = { Icon(Icons.Default.DoneAll, null, tint = WhatsAppGreen) },
                            onClick = {
                                menuExpanded = false
                                viewModel.markAllAsRead()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Saved items", color = TextPrimary) },
                            leadingIcon = { Icon(Icons.Default.Bookmark, null, tint = WhatsAppGreen) },
                            onClick = {
                                menuExpanded = false
                                onNavigateToBookmarks()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Search all messages", color = TextPrimary) },
                            leadingIcon = { Icon(Icons.Default.Search, null, tint = WhatsAppGreen) },
                            onClick = {
                                menuExpanded = false
                                onNavigateToSearch()
                            }
                        )
                    }
                }
            }
        }

        // --- 2. Calm Filled Search Bar (No heavy border when unfocused, accent border only on focus) ---
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        "Search chats or messages...",
                        fontSize = 14.sp,
                        color = TextSecondary.copy(alpha = 0.75f)
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = if (isSearchFocused) WhatsAppGreen else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(44.dp)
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
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search,
                    keyboardType = KeyboardType.Text
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { focusManager.clearFocus() }
                ),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CharcoalSurface,
                    unfocusedContainerColor = CharcoalSurface,
                    focusedBorderColor = WhatsAppGreen,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = WhatsAppGreen
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
                interactionSource = searchInteractionSource
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // --- 3. Filter Chips: Horizontally scrollable with edge fade and filled accent state ---
        val filterScrollState = rememberScrollState()
        Box(
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(filterScrollState)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChatPlatformFilterChip(
                    label = "All",
                    count = conversations.size,
                    selected = selectedFilter == "ALL",
                    accentColor = WhatsAppGreen,
                    onClick = { selectedFilter = "ALL" }
                )

                ChatPlatformFilterChip(
                    label = "Deleted",
                    count = deletedConversations.size,
                    selected = selectedFilter == "DELETED",
                    accentColor = StatusDeletedNotice,
                    leadingDotColor = StatusDeletedNotice,
                    onClick = { selectedFilter = "DELETED" }
                )

                ChatPlatformFilterChip(
                    label = "Edited",
                    count = editedConversations.size,
                    selected = selectedFilter == "EDITED",
                    accentColor = StatusEdited,
                    leadingDotColor = StatusEdited,
                    onClick = { selectedFilter = "EDITED" }
                )

                ChatPlatformFilterChip(
                    label = "WhatsApp",
                    count = waConversations.size,
                    selected = selectedFilter == "WHATSAPP",
                    accentColor = WhatsAppGreen,
                    platform = "WHATSAPP",
                    onClick = { selectedFilter = "WHATSAPP" }
                )

                ChatPlatformFilterChip(
                    label = "Instagram",
                    count = igConversations.size,
                    selected = selectedFilter == "INSTAGRAM",
                    accentColor = InstagramPink,
                    platform = "INSTAGRAM",
                    onClick = { selectedFilter = "INSTAGRAM" }
                )

                ChatPlatformFilterChip(
                    label = "Business",
                    count = bizConversations.size,
                    selected = selectedFilter == "WA_BUSINESS",
                    accentColor = WhatsAppBusinessTeal,
                    platform = "WA_BUSINESS",
                    onClick = { selectedFilter = "WA_BUSINESS" }
                )

                Spacer(modifier = Modifier.width(8.dp))
            }

            if (filterScrollState.canScrollBackward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(20.dp)
                        .height(42.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(CharcoalDarkest, Color.Transparent)
                            )
                        )
                )
            }
            if (filterScrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(20.dp)
                        .height(42.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, CharcoalDarkest)
                            )
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // --- 4. Chat List with Date Section Headers and Inset Dividers ---
        if (filteredList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                if (searchQuery.isNotBlank()) {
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
                                imageVector = Icons.Default.SearchOff,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No conversations found",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "No chats match \"$searchQuery\". Try checking the spelling or switch filters.",
                            color = TextSecondary,
                            fontSize = 13.5.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            lineHeight = 19.sp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        TextButton(onClick = { searchQuery = "" }) {
                            Text("Clear search", color = WhatsAppGreen, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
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
                                imageVector = Icons.Default.Forum,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        val emptyTitle = when (selectedFilter) {
                            "DELETED" -> "No deleted messages found"
                            "EDITED" -> "No edited messages found"
                            "WHATSAPP" -> "No WhatsApp chats"
                            "INSTAGRAM" -> "No Instagram chats"
                            "WA_BUSINESS" -> "No Business chats"
                            else -> "No chats archived yet"
                        }
                        val emptySubtitle = when (selectedFilter) {
                            "DELETED" -> "Chats with recently deleted messages will appear here."
                            "EDITED" -> "Chats with edited messages will appear here."
                            "ALL" -> "Incoming WhatsApp and Instagram notifications will appear here automatically."
                            else -> "No chats found for the selected platform."
                        }
                        Text(
                            text = emptyTitle,
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = emptySubtitle,
                            color = TextSecondary,
                            fontSize = 13.5.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            lineHeight = 19.sp
                        )
                        if (selectedFilter != "ALL") {
                            Spacer(modifier = Modifier.height(12.dp))
                            TextButton(onClick = { selectedFilter = "ALL" }) {
                                Text("Show all chats", color = WhatsAppGreen, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = conversationListState,
                modifier = Modifier.fillMaxSize()
            ) {
                groupedConversations.forEach { (sectionTitle, items) ->
                    item(key = "section_$sectionTitle") {
                        DateSectionHeader(title = sectionTitle)
                    }

                    itemsIndexed(
                        items = items,
                        key = { _, item -> "${item.packageName}_${item.conversationTitle}" }
                    ) { index, item ->
                        ConversationItem(
                            conversation = item,
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                fadeOutSpec = tween(140),
                                placementSpec = spring(stiffness = 700f, dampingRatio = 0.85f)
                            ),
                            onClick = { onNavigateToConversation(item.conversationTitle, item.packageName) },
                            onLongClick = { conversationForPinAction = item }
                        )
                        if (index < items.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = CharcoalBorder.copy(alpha = 0.45f)
                            )
                        }
                    }
                }
            }
        }
    }

    // Pin & Read Management Dialog on Long Click
    conversationForPinAction?.let { conversation ->
        val isPinned = "${conversation.packageName}\u0000${conversation.conversationTitle}" in pinnedConversationKeys
        AlertDialog(
            onDismissRequest = { conversationForPinAction = null },
            title = {
                Text(
                    text = conversation.conversationTitle,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (isPinned) {
                        "This chat is pinned at the top of your conversations."
                    } else {
                        "Pin this chat to keep it at the top of your conversations list."
                    },
                    color = TextSecondary
                )
            },
            confirmButton = {
                Row {
                    if (conversation.unreadCount > 0) {
                        TextButton(
                            onClick = {
                                viewModel.markConversationAsRead(conversation)
                                conversationForPinAction = null
                            }
                        ) {
                            Text("Mark as read", color = WhatsAppGreen)
                        }
                    }
                    TextButton(
                        onClick = {
                            viewModel.setConversationPinned(conversation, !isPinned)
                            conversationForPinAction = null
                        }
                    ) {
                        Text(if (isPinned) "Unpin chat" else "Pin chat", color = WhatsAppGreen)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { conversationForPinAction = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = CharcoalSurface,
            shape = RoundedCornerShape(14.dp)
        )
    }
}

@Composable
private fun DateSectionHeader(title: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = title.uppercase(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextSecondary.copy(alpha = 0.75f),
            letterSpacing = 0.8.sp
        )
    }
}

@Composable
private fun ChatPlatformFilterChip(
    label: String,
    count: Int? = null,
    selected: Boolean,
    accentColor: Color,
    platform: String? = null,
    leadingDotColor: Color? = null,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val backgroundColor by animateColorAsState(
        targetValue = if (selected) accentColor else CharcoalSurface,
        label = "filter background"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor else CharcoalBorder,
        label = "filter border"
    )
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(stiffness = 800f, dampingRatio = 0.76f),
        label = "filter scale"
    )

    val contentColor = if (selected) CharcoalDarkest else TextSecondary

    Box(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .clip(RoundedCornerShape(10.dp))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(backgroundColor)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (platform != null) {
                PlatformBadge(
                    packageName = platform,
                    size = 16.dp,
                    showRing = false
                )
                Spacer(modifier = Modifier.width(6.dp))
            } else if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (selected) CharcoalDarkest else leadingDotColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor
            )
            if (count != null && count > 0) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) CharcoalDarkest.copy(alpha = 0.2f) else CharcoalSurfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "$count",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
            }
        }
    }
}
