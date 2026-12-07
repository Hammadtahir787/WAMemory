package com.wamemory.app.ui.screens.vault

import android.content.Intent
import android.provider.CalendarContract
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Wallet
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.wamemory.app.data.local.entity.ExtractedEntity
import com.wamemory.app.ui.theme.AiBlue
import com.wamemory.app.ui.theme.AiPurple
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
import kotlinx.coroutines.launch

@Composable
fun SmartVaultScreen(
    viewModel: SmartVaultViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (conversationTitle: String, packageName: String?, messageId: Long?, conversationId: String?) -> Unit,
    onNavigateToImageViewer: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val selectedType by viewModel.selectedTypeFilter.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val pagedItems = viewModel.pagedEntities.collectAsLazyPagingItems()

    val filterOptions: List<Pair<String?, String>> = listOf(
        null to "All",
        ExtractedEntity.TYPE_IBAN to "Bank / IBAN",
        ExtractedEntity.TYPE_PAYMENT_ID to "Payments",
        ExtractedEntity.TYPE_URL to "Links",
        ExtractedEntity.TYPE_DEADLINE to "Deadlines",
        ExtractedEntity.TYPE_AMOUNT to "Amounts",
        ExtractedEntity.TYPE_PHONE to "Phones"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Header bar with subtle ambient glow
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(AiTeal.copy(alpha = 0.14f), CharcoalSurface)
                    )
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onNavigateBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(AiTeal.copy(alpha = 0.16f))
                        .border(1.dp, AiTeal.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = AiTeal, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Smart Vault",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimary
                    )
                    Text(
                        text = "On-device extracted key memories",
                        fontSize = 11.sp,
                        color = AiTeal
                    )
                }
            }
            IconButton(
                onClick = {
                    viewModel.triggerExtractionScan()
                    Toast.makeText(context, "Scanning unindexed chats & screenshots offline", Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Rescan Smart Vault", tint = AiTeal)
            }
        }

        // Hero KPI Banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(AiTeal.copy(alpha = 0.13f), AiBlue.copy(alpha = 0.08f))
                    )
                )
                .border(1.dp, AiTeal.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("${stats.totalEntities}", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                Text("Saved Items", fontSize = 11.sp, color = TextSecondary)
            }
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .width(1.dp)
                    .background(CharcoalBorder)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${stats.upcomingDeadlines}", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFFF8A65))
                Text("Deadlines", fontSize = 11.sp, color = TextSecondary)
            }
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .width(1.dp)
                    .background(CharcoalBorder)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(WhatsAppGreen.copy(alpha = 0.14f))
                    .border(0.75.dp, WhatsAppGreen.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text("100% OFFLINE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = WhatsAppGreen)
            }
        }

        // Search box
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { viewModel.setSearchQuery(it) },
            placeholder = { Text("Search IBANs, wallets, links, deadlines...", fontSize = 13.sp, color = TextMuted) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = AiTeal, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setSearchQuery("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear", tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = CharcoalSurface,
                unfocusedContainerColor = CharcoalSurface,
                focusedBorderColor = AiTeal,
                unfocusedBorderColor = CharcoalBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp)
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Category chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filterOptions.forEach { (typeKey, label) ->
                val isSelected = selectedType == typeKey
                FilterChip(
                    selected = isSelected,
                    onClick = { viewModel.setTypeFilter(typeKey) },
                    label = {
                        Text(
                            label,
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

        if (pagedItems.itemCount == 0) {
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
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AiTeal, modifier = Modifier.size(30.dp))
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "No extracted items yet",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "IBANs, Easypaisa/JazzCash wallets, phone numbers, currency amounts, URLs, and deadlines detected offline will appear here automatically.",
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
                items(
                    count = pagedItems.itemCount,
                    key = pagedItems.itemKey { it.id }
                ) { idx ->
                    val entity = pagedItems[idx] ?: return@items
                    SmartVaultCard(
                        entity = entity,
                        onCopy = {
                            clipboard.setText(AnnotatedString(entity.normalizedValue))
                            Toast.makeText(context, "Copied ${entity.normalizedValue}", Toast.LENGTH_SHORT).show()
                        },
                        onJumpToSource = {
                            if (entity.sourceMediaId != null) {
                                onNavigateToImageViewer(entity.sourceMediaId)
                            } else {
                                scope.launch {
                                    val nav = viewModel.resolveSourceMessageNavigation(entity.sourceMessageId, entity.conversationId)
                                    if (nav != null) {
                                        onNavigateToConversation(nav.first, nav.second, entity.sourceMessageId, entity.conversationId)
                                    }
                                }
                            }
                        },
                        onAddToCalendar = {
                            val startMs = entity.eventTimestampMillis ?: System.currentTimeMillis() + 3_600_000L
                            val intent = Intent(Intent.ACTION_INSERT).apply {
                                data = CalendarContract.Events.CONTENT_URI
                                putExtra(CalendarContract.Events.TITLE, "WAMemory: ${entity.rawValue}")
                                putExtra(CalendarContract.Events.DESCRIPTION, entity.contextSnippet)
                                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + 3_600_000L)
                            }
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, "No calendar app available", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDelete = { viewModel.deleteEntity(entity.id) }
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun SmartVaultCard(
    entity: ExtractedEntity,
    onCopy: () -> Unit,
    onJumpToSource: () -> Unit,
    onAddToCalendar: () -> Unit,
    onDelete: () -> Unit
) {
    val (typeLabel, badgeColor, icon) = when (entity.entityType) {
        ExtractedEntity.TYPE_IBAN -> Triple("BANK / IBAN", AiTeal, Icons.Default.AccountBalance)
        ExtractedEntity.TYPE_PAYMENT_ID -> Triple("PAYMENT ID", WhatsAppGreen, Icons.Default.Wallet)
        ExtractedEntity.TYPE_PHONE -> Triple("PHONE", AiBlue, Icons.Default.Phone)
        ExtractedEntity.TYPE_URL -> Triple("LINK", Color(0xFF60A5FA), Icons.Default.Link)
        ExtractedEntity.TYPE_AMOUNT -> Triple("AMOUNT", Color(0xFFFBBF24), Icons.Default.AttachMoney)
        ExtractedEntity.TYPE_DEADLINE -> Triple("DEADLINE", Color(0xFFFF8A65), Icons.Default.Event)
        ExtractedEntity.TYPE_OTP_CODE -> Triple("OTP CODE", AiPurple, Icons.Default.AutoAwesome)
        ExtractedEntity.TYPE_EMAIL -> Triple("EMAIL", Color(0xFF34D399), Icons.Default.Email)
        else -> Triple(entity.entityType, AiTeal, Icons.Default.AutoAwesome)
    }

    val isMonospace = entity.entityType in setOf(
        ExtractedEntity.TYPE_IBAN,
        ExtractedEntity.TYPE_PAYMENT_ID,
        ExtractedEntity.TYPE_PHONE,
        ExtractedEntity.TYPE_OTP_CODE
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CharcoalSurface)
            .border(1.dp, badgeColor.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(badgeColor.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(typeLabel, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = badgeColor, letterSpacing = 0.5.sp)
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = DateFormatters.formatTime12h(entity.createdAtMillis),
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = TextMuted, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(CharcoalDarkest)
                .border(0.75.dp, CharcoalBorder, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = entity.rawValue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.SansSerif,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = entity.contextSnippet,
            fontSize = 12.sp,
            color = TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 16.sp
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (entity.entityType == ExtractedEntity.TYPE_DEADLINE) {
                VaultActionPill(
                    icon = Icons.Default.CalendarToday,
                    label = "Calendar",
                    tint = Color(0xFFFF8A65),
                    onClick = onAddToCalendar
                )
            }
            VaultActionPill(
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                label = "Source",
                tint = TextSecondary,
                onClick = onJumpToSource
            )
            VaultActionPill(
                icon = Icons.Default.ContentCopy,
                label = "Copy",
                tint = badgeColor,
                filled = true,
                onClick = onCopy
            )
        }
    }
}

@Composable
private fun VaultActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (filled) tint.copy(alpha = 0.16f) else CharcoalSurfaceVariant)
            .border(0.75.dp, if (filled) tint.copy(alpha = 0.45f) else CharcoalBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}
