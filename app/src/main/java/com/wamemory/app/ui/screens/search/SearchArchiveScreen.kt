package com.wamemory.app.ui.screens.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.components.PlatformBadge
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
import com.wamemory.app.ui.theme.WhatsAppBusinessTeal
import com.wamemory.app.ui.theme.WhatsAppGreen
import com.wamemory.app.util.AvatarHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun SearchArchiveScreen(
    viewModel: SearchViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    messagesViewModel: com.wamemory.app.ui.screens.messages.MessagesViewModel? = null,
    onNavigateToConversation: (String, String?, Long?) -> Unit = { _, _, _ -> }
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedPackage by viewModel.selectedPackage.collectAsStateWithLifecycle()
    val dateRangePreset by viewModel.dateRangePreset.collectAsStateWithLifecycle()
    val isDeletedOnly by viewModel.isDeletedOnly.collectAsStateWithLifecycle()
    val isEditedOnly by viewModel.isEditedOnly.collectAsStateWithLifecycle()
    val rawResults by viewModel.searchResults.collectAsStateWithLifecycle()

    // Recent searches remembered locally
    var recentSearches by rememberSaveable {
        mutableStateOf(listOf("deleted", "photo", "urgent"))
    }

    val focusManager = LocalFocusManager.current
    val searchInteractionSource = remember { MutableInteractionSource() }
    val isSearchFocused by searchInteractionSource.collectIsFocusedAsState()

    val conversations = messagesViewModel?.conversations?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val totalCount = remember(conversations) { conversations.sumOf { it.messageCount } }
    val waCount = remember(conversations) {
        conversations.filter { it.packageName == NotificationMessageEntity.PKG_WHATSAPP }.sumOf { it.messageCount }
    }
    val igCount = remember(conversations) {
        conversations.filter { it.packageName == NotificationMessageEntity.PKG_INSTAGRAM }.sumOf { it.messageCount }
    }
    val bizCount = remember(conversations) {
        conversations.filter { it.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS }.sumOf { it.messageCount }
    }

    // Results are queried directly from the database through SearchViewModel
    val filteredResults = rawResults

    // Grouping results chronologically by date
    val groupedResults = remember(filteredResults) {
        val todayList = mutableListOf<NotificationMessageEntity>()
        val yesterdayList = mutableListOf<NotificationMessageEntity>()
        val earlierList = mutableListOf<NotificationMessageEntity>()

        val now = Calendar.getInstance()
        val itemCal = Calendar.getInstance()

        filteredResults.forEach { item ->
            itemCal.timeInMillis = item.timestamp
            val isSameYear = now.get(Calendar.YEAR) == itemCal.get(Calendar.YEAR)
            val dayDiff = if (isSameYear) {
                now.get(Calendar.DAY_OF_YEAR) - itemCal.get(Calendar.DAY_OF_YEAR)
            } else {
                -1
            }

            when (dayDiff) {
                0 -> todayList.add(item)
                1 -> yesterdayList.add(item)
                else -> earlierList.add(item)
            }
        }

        buildList {
            if (todayList.isNotEmpty()) add("Today" to todayList)
            if (yesterdayList.isNotEmpty()) add("Yesterday" to yesterdayList)
            if (earlierList.isNotEmpty()) add("Earlier" to earlierList)
        }
    }

    val hasActiveFilters = selectedPackage != null || dateRangePreset != "ALL" || (isDeletedOnly == true) || (isEditedOnly == true)

    fun addRecentSearch(term: String) {
        val trimmed = term.trim()
        if (trimmed.isNotBlank()) {
            recentSearches = (listOf(trimmed) + recentSearches.filterNot { it.equals(trimmed, ignoreCase = true) }).take(6)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
            .imePadding()
    ) {
        // --- Sticky Top App Bar & Search Input ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Return to Chats",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Text(
                text = "Search Messages",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.semantics { heading() }
            )
        }

        // --- Sticky Search Input Bar (Filled, accent border on focus only, clear button) ---
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    viewModel.setQuery(it)
                    if (it.length >= 3) {
                        addRecentSearch(it)
                    }
                },
                placeholder = {
                    Text(
                        "Search message keywords, contacts...",
                        fontSize = 13.5.sp,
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
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.setQuery("") },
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
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search
                ),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        addRecentSearch(query)
                        focusManager.clearFocus()
                    }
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

        // --- Recent Searches (Visible when search field is empty) ---
        if (query.isBlank() && recentSearches.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Recent searches",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        fontWeight = FontWeight.Medium
                    )
                }
                TextButton(
                    onClick = { recentSearches = emptyList() },
                    modifier = Modifier.heightIn(min = 36.dp)
                ) {
                    Text("Clear all", color = WhatsAppGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                recentSearches.forEach { term ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(CharcoalSurfaceVariant)
                            .border(0.75.dp, CharcoalBorder, RoundedCornerShape(8.dp))
                            .clickable { viewModel.setQuery(term) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = term,
                            color = TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        // --- Filter Rows (Platform, Deleted only, Edited only, Date range) ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            // Row 1: Platform chips + Deleted Only + Edited Only
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = selectedPackage == null,
                    onClick = { viewModel.setPackageFilter(null) },
                    label = {
                        Text(
                            text = if (totalCount > 0) "All Apps ($totalCount)" else "All Apps",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selectedPackage == null) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = WhatsAppGreen,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                // Deleted only filter chip
                val isDeletedSelected = isDeletedOnly == true
                FilterChip(
                    selected = isDeletedSelected,
                    onClick = { viewModel.setDeletedOnly(if (isDeletedSelected) null else true) },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isDeletedSelected) CharcoalDarkest else StatusDeletedNotice)
                        )
                    },
                    label = {
                        Text(
                            text = "Deleted only",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (isDeletedSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = StatusDeletedNotice,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                // Edited only filter chip
                val isEditedSelected = isEditedOnly == true
                FilterChip(
                    selected = isEditedSelected,
                    onClick = { viewModel.setEditedOnly(if (isEditedSelected) null else true) },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isEditedSelected) CharcoalDarkest else StatusEdited)
                        )
                    },
                    label = {
                        Text(
                            text = "Edited only",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (isEditedSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = StatusEdited,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                FilterChip(
                    selected = selectedPackage == NotificationMessageEntity.PKG_WHATSAPP,
                    onClick = { viewModel.setPackageFilter(NotificationMessageEntity.PKG_WHATSAPP) },
                    leadingIcon = {
                        PlatformBadge(
                            packageName = NotificationMessageEntity.PKG_WHATSAPP,
                            size = 16.dp,
                            showRing = false
                        )
                    },
                    label = {
                        Text(
                            text = if (waCount > 0) "WhatsApp ($waCount)" else "WhatsApp",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selectedPackage == NotificationMessageEntity.PKG_WHATSAPP) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = WhatsAppGreen,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                FilterChip(
                    selected = selectedPackage == NotificationMessageEntity.PKG_INSTAGRAM,
                    onClick = { viewModel.setPackageFilter(NotificationMessageEntity.PKG_INSTAGRAM) },
                    leadingIcon = {
                        PlatformBadge(
                            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
                            size = 16.dp,
                            showRing = false
                        )
                    },
                    label = {
                        Text(
                            text = if (igCount > 0) "Instagram ($igCount)" else "Instagram",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selectedPackage == NotificationMessageEntity.PKG_INSTAGRAM) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = InstagramPink,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                FilterChip(
                    selected = selectedPackage == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
                    onClick = { viewModel.setPackageFilter(NotificationMessageEntity.PKG_WHATSAPP_BUSINESS) },
                    leadingIcon = {
                        PlatformBadge(
                            packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
                            size = 16.dp,
                            showRing = false
                        )
                    },
                    label = {
                        Text(
                            text = if (bizCount > 0) "Business ($bizCount)" else "Business",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selectedPackage == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = WhatsAppBusinessTeal,
                        selectedLabelColor = CharcoalDarkest,
                        containerColor = CharcoalSurface,
                        labelColor = TextSecondary
                    )
                )

                Spacer(modifier = Modifier.width(8.dp))
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Row 2: Date Range filter presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    Pair("ALL", "Anytime"),
                    Pair("TODAY", "Today"),
                    Pair("WEEK", "Past 7 Days"),
                    Pair("MONTH", "Past 30 Days")
                ).forEach { (key, label) ->
                    val isSelected = dateRangePreset == key
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.setDateRangePreset(key) },
                        label = {
                            Text(
                                label,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = WhatsAppGreen,
                            selectedLabelColor = CharcoalDarkest,
                            containerColor = CharcoalSurface,
                            labelColor = TextSecondary
                        )
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        // --- Active Removable Filters & Reset Action ---
        if (hasActiveFilters) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Active:",
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    fontWeight = FontWeight.Medium
                )

                if (selectedPackage != null) {
                    val pkgName = when (selectedPackage) {
                        NotificationMessageEntity.PKG_WHATSAPP -> "WhatsApp"
                        NotificationMessageEntity.PKG_INSTAGRAM -> "Instagram"
                        NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> "Business"
                        else -> "App"
                    }
                    RemovableFilterTag(label = pkgName, onRemove = { viewModel.setPackageFilter(null) })
                }

                if (isDeletedOnly == true) {
                    RemovableFilterTag(
                        label = "Deleted only",
                        dotColor = StatusDeletedNotice,
                        onRemove = { viewModel.setDeletedOnly(null) }
                    )
                }

                if (isEditedOnly == true) {
                    RemovableFilterTag(
                        label = "Edited only",
                        dotColor = StatusEdited,
                        onRemove = { viewModel.setEditedOnly(null) }
                    )
                }

                if (dateRangePreset != "ALL") {
                    val dateLabel = when (dateRangePreset) {
                        "TODAY" -> "Today"
                        "WEEK" -> "Past 7 Days"
                        "MONTH" -> "Past 30 Days"
                        else -> dateRangePreset
                    }
                    RemovableFilterTag(label = dateLabel, onRemove = { viewModel.setDateRangePreset("ALL") })
                }

                TextButton(
                    onClick = {
                        viewModel.setPackageFilter(null)
                        viewModel.setDateRangePreset("ALL")
                        viewModel.setDeletedOnly(null)
                        viewModel.setEditedOnly(null)
                    },
                    modifier = Modifier.heightIn(min = 36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = "Reset filters",
                        tint = WhatsAppGreen,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset", color = WhatsAppGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // --- Results Count Line ---
        val resultCountText = when {
            filteredResults.size == 1 -> "1 result found"
            filteredResults.isNotEmpty() -> "${filteredResults.size} results found"
            query.isNotBlank() -> "No results found for \"$query\""
            else -> "0 results"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = resultCountText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (filteredResults.isNotEmpty()) TextPrimary else TextSecondary
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)

        // --- Results Content: Empty State, Skeletons, or Grouped Results ---
        if (filteredResults.isEmpty()) {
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
                            imageVector = Icons.Default.SearchOff,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = if (query.isEmpty()) "Search your message history" else "No results for '$query'",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (query.isEmpty()) {
                            "Enter keywords, contact names, or text from deleted/active chats to search across your archive."
                        } else {
                            "No messages match \"$query\". Check spelling, try general terms, or reset active filters."
                        },
                        color = TextSecondary,
                        fontSize = 13.5.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        lineHeight = 19.sp
                    )
                    if (hasActiveFilters || query.isNotBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        TextButton(
                            onClick = {
                                viewModel.setQuery("")
                                viewModel.setPackageFilter(null)
                                viewModel.setDateRangePreset("ALL")
                                viewModel.setDeletedOnly(null)
                                viewModel.setEditedOnly(null)
                            }
                        ) {
                            Text("Reset all filters & search", color = WhatsAppGreen, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize()
            ) {
                groupedResults.forEach { (sectionHeader, sectionItems) ->
                    item(key = "header_$sectionHeader") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = sectionHeader.uppercase(),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextSecondary.copy(alpha = 0.75f),
                                letterSpacing = 0.8.sp
                            )
                        }
                    }

                    items(sectionItems, key = { it.id }) { item ->
                        SearchResultCard(
                            item = item,
                            query = query,
                            onClick = { onNavigateToConversation(item.conversationTitle, item.packageName, item.id) }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                            thickness = 0.5.dp,
                            color = CharcoalBorder.copy(alpha = 0.45f)
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun RemovableFilterTag(
    label: String,
    dotColor: Color? = null,
    onRemove: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(CharcoalSurfaceVariant)
            .border(0.75.dp, CharcoalBorder, RoundedCornerShape(6.dp))
            .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.width(3.dp))
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(18.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove $label filter",
                    tint = TextSecondary,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    item: NotificationMessageEntity,
    query: String,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val avatarFile = remember(item.conversationTitle, item.packageName) {
        AvatarHelper.getAvatarFile(context, item.conversationTitle, item.packageName)
    }
    val firstLetter = remember(item.conversationTitle) {
        item.conversationTitle.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: ""
    }
    val formattedTime = remember(item.timestamp) {
        val sdf = SimpleDateFormat("h:mm a", Locale.getDefault())
        sdf.format(Date(item.timestamp))
    }
    val isDeleted = NotificationMessageEntity.isDeletedNotice(item.status, item.mediaTypeHint, item.messageText)
    val isEdited = item.isEdited || item.status == NotificationMessageEntity.STATUS_EDITED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Chat avatar with official platform badge
        Box(
            modifier = Modifier.size(46.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(CharcoalSurfaceVariant)
                    .border(1.dp, CharcoalBorder, CircleShape),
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
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        error = {
                            if (firstLetter.isNotBlank()) {
                                Text(firstLetter, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            } else {
                                Icon(Icons.Default.Person, null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    )
                } else if (firstLetter.isNotBlank()) {
                    Text(firstLetter, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                } else {
                    Icon(Icons.Default.Person, null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
            }

            PlatformBadge(
                packageName = item.packageName,
                size = 16.dp,
                ringWidth = 1.5.dp,
                ringColor = CharcoalDarkest,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Center content: Sender & Title + snippet with keyword highlight
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.conversationTitle,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = formattedTime,
                    color = TextSecondary.copy(alpha = 0.8f),
                    fontSize = 11.5.sp
                )
            }

            Spacer(modifier = Modifier.height(3.dp))

            // Subtitle preview line with inline badge + highlight
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isDeleted) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(StatusDeletedNotice.copy(alpha = 0.15f))
                            .padding(horizontal = 4.dp, vertical = 1.5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = StatusDeletedNotice,
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "Deleted",
                                color = StatusDeletedNotice,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                } else if (isEdited) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(StatusEdited.copy(alpha = 0.15f))
                            .padding(horizontal = 4.dp, vertical = 1.5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = StatusEdited,
                                modifier = Modifier.size(9.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "Edited",
                                color = StatusEdited,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                }

                if (item.isGroup && item.senderName.isNotBlank() && !item.senderName.equals("You", ignoreCase = true)) {
                    Text(
                        text = "${item.senderName}: ",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                HighlightedSnippet(
                    text = item.messageText,
                    query = query,
                    isDeleted = isDeleted,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun HighlightedSnippet(
    text: String,
    query: String,
    isDeleted: Boolean,
    modifier: Modifier = Modifier
) {
    val annotatedString = remember(text, query, isDeleted) {
        buildAnnotatedString {
            if (query.isBlank()) {
                append(text)
            } else {
                val lowerText = text.lowercase()
                val lowerQuery = query.lowercase().trim()
                var startIndex = 0

                while (startIndex < text.length) {
                    val matchIndex = lowerText.indexOf(lowerQuery, startIndex)
                    if (matchIndex == -1) {
                        append(text.substring(startIndex))
                        break
                    }

                    // Append preceding unmatched segment
                    if (matchIndex > startIndex) {
                        append(text.substring(startIndex, matchIndex))
                    }

                    // Append matched segment with highlight background & bold text
                    val matchEnd = matchIndex + lowerQuery.length
                    withStyle(
                        SpanStyle(
                            background = WhatsAppGreen.copy(alpha = 0.35f),
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    ) {
                        append(text.substring(matchIndex, matchEnd))
                    }

                    startIndex = matchEnd
                }
            }
        }
    }

    Text(
        text = annotatedString,
        color = if (isDeleted) StatusDeletedNotice.copy(alpha = 0.85f) else TextSecondary,
        fontSize = 13.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
