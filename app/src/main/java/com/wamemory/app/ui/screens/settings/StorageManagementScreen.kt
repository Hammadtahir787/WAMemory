package com.wamemory.app.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.ui.components.StorageBar
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.CyanAccent
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary

@Composable
fun StorageManagementScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val storageSummary by viewModel.storageSummary.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val vaultBreakdown by viewModel.vaultStorageBreakdown.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    var showClearMessagesDialog by remember { mutableStateOf(false) }
    var showClearMediaDialog by remember { mutableStateOf(false) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var showRunAutoCleanupDialog by remember { mutableStateOf(false) }

    val retentionOptions = listOf(
        Pair(7, "Auto-delete unprotected after 7 Days"),
        Pair(30, "Auto-delete unprotected after 30 Days (Default)"),
        Pair(90, "Auto-delete unprotected after 90 Days"),
        Pair(0, "Never (Keep Everything)")
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CharcoalSurface)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Navigate back",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Storage & Retention",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Storage Bar Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(16.dp)
            ) {
                StorageBar(summary = storageSummary)
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Breakdown card
            Text(
                text = "Media Breakdown",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Image, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Images (${storageSummary.imageCount} files)", color = TextPrimary, fontSize = 13.sp)
                        }
                        Text(formatBytes(storageSummary.imageSizeBytes), color = TextSecondary, fontSize = 13.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Videocam, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Videos (${storageSummary.videoCount} files)", color = TextPrimary, fontSize = 13.sp)
                        }
                        Text(formatBytes(storageSummary.videoSizeBytes), color = TextSecondary, fontSize = 13.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Audio & Documents (${storageSummary.audioCount + storageSummary.docCount} files)", color = TextPrimary, fontSize = 13.sp)
                        }
                        Text(formatBytes(storageSummary.audioSizeBytes + storageSummary.docSizeBytes), color = TextSecondary, fontSize = 13.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Keep Forever Vault (${vaultBreakdown.vaultCount} files)", color = TealAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(formatBytes(vaultBreakdown.vaultSizeBytes), color = TealAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Auto Retention Policy
            Text(
                text = "Message Retention Policy",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(8.dp)
            ) {
                Column {
                    retentionOptions.forEach { (days, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setRetentionDays(days) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.retentionDays == days,
                                onClick = { viewModel.setRetentionDays(days) },
                                colors = RadioButtonDefaults.colors(selectedColor = TealAccent)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label, color = TextPrimary, fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Danger Zone / Clear Storage
            Text(
                text = "Data Management & Cleanup",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = StatusDeletedNotice
            )
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { showRunAutoCleanupDialog = true },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent.copy(alpha = 0.2f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Clean Up Expired Unprotected Items Now", color = TealAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = { showClearMessagesDialog = true },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Clear All Notification Messages", color = TextPrimary, fontSize = 13.sp)
                    }

                    Button(
                        onClick = { showClearMediaDialog = true },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isBusy) "Clearing Media..." else "Clear All Archived Media Files",
                            color = TextPrimary,
                            fontSize = 13.sp
                        )
                    }

                    Button(
                        onClick = { showClearAllDialog = true },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusDeletedNotice.copy(alpha = 0.2f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Factory Reset (Clear Everything)", color = StatusDeletedNotice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    // Dialogs
    if (showRunAutoCleanupDialog) {
        AlertDialog(
            onDismissRequest = { showRunAutoCleanupDialog = false },
            containerColor = CharcoalSurface,
            title = { Text("Run Auto-Cleanup Now?", color = TextPrimary) },
            text = {
                Text(
                    text = if (settings.retentionDays <= 0) {
                        "Retention is set to Never. Choose 7, 30, or 90 days above to run scheduled auto-cleanup."
                    } else {
                        "Unprotected messages and media older than ${settings.retentionDays} days will be deleted. Items protected in your Keep Forever Vault will remain untouched."
                    },
                    color = TextSecondary
                )
            },
            confirmButton = {
                if (settings.retentionDays > 0) {
                    TextButton(
                        onClick = {
                            showRunAutoCleanupDialog = false
                            viewModel.runAutoCleanupNow()
                            Toast.makeText(context, "Auto-cleanup started (Vault preserved)", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("Clean Up Now", color = TealAccent, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showRunAutoCleanupDialog = false }) {
                    Text(if (settings.retentionDays > 0) "Cancel" else "OK", color = TextSecondary)
                }
            }
        )
    }

    if (showClearMessagesDialog) {
        AlertDialog(
            onDismissRequest = { showClearMessagesDialog = false },
            title = { Text("Clear All Messages?", color = TextPrimary) },
            text = { Text("This will delete all captured notification messages from database.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        showClearMessagesDialog = false
                        viewModel.clearAllMessages {
                            Toast.makeText(context, "All notification messages cleared", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Clear Messages", color = StatusDeletedNotice)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMessagesDialog = false }) {
                    Text("Cancel", color = TextPrimary)
                }
            },
            containerColor = CharcoalSurface
        )
    }

    if (showClearMediaDialog) {
        AlertDialog(
            onDismissRequest = { showClearMediaDialog = false },
            title = { Text("Clear All Media?", color = TextPrimary) },
            text = { Text("This will delete all indexed and archived WhatsApp media files from app storage.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        showClearMediaDialog = false
                        viewModel.clearAllMedia { deletedCount ->
                            val msg = if (deletedCount > 0) {
                                "Cleared $deletedCount archived media file(s)"
                            } else {
                                "Archived media storage cleared"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Clear Media", color = StatusDeletedNotice)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMediaDialog = false }) {
                    Text("Cancel", color = TextPrimary)
                }
            },
            containerColor = CharcoalSurface
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("Factory Reset Archive?", color = TextPrimary) },
            text = { Text("This will permanently delete all message records and media files.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        showClearAllDialog = false
                        viewModel.clearFullArchive {
                            Toast.makeText(context, "Archive factory reset complete", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Reset Everything", color = StatusDeletedNotice)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("Cancel", color = TextPrimary)
                }
            },
            containerColor = CharcoalSurface
        )
    }
}
