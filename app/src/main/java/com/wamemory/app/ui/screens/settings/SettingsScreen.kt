package com.wamemory.app.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.data.security.BiometricAuthManager
import com.wamemory.app.ui.components.formatBytes
import com.wamemory.app.util.VoiceNotePermissionHelper
import com.wamemory.app.ui.theme.AiBlue
import com.wamemory.app.ui.theme.AiTeal
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.InstagramPink
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateToStorage: () -> Unit,
    onNavigateToBackup: () -> Unit,
    onNavigateToTroubleshooting: () -> Unit,
    onNavigateToVault: () -> Unit = {},
    onNavigateToSmartVault: () -> Unit = {},
    onNavigateToKeepForeverVault: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val aiMediaStats by viewModel.aiMediaStats.collectAsState()
    val aiEmbeddingStats by viewModel.aiEmbeddingStats.collectAsState()
    val smartVaultStats by viewModel.smartVaultStats.collectAsState()
    val vaultBreakdown by viewModel.vaultStorageBreakdown.collectAsState()
    val voiceNoteAccessStatus by viewModel.voiceNoteAccessStatus.collectAsState()
    var showAutoArchiveConfirmDialog by remember { mutableStateOf(false) }
    var showAutoCleanupConfirmDialog by remember { mutableStateOf(false) }
    var showVoiceNoteAccessDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshVoiceNoteAccessStatus()
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshVoiceNoteAccessStatus()
        Toast.makeText(
            context,
            if (granted) "Audio permission granted" else "Audio permission denied",
            Toast.LENGTH_SHORT
        ).show()
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshVoiceNoteAccessStatus()
    }

    val voiceNotesFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {}
            viewModel.addVoiceNotesFolderAndScan(uri) { archived ->
                Toast.makeText(
                    context,
                    "Voice Notes folder linked ($archived audio files indexed)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    if (showVoiceNoteAccessDialog) {
        AlertDialog(
            onDismissRequest = { showVoiceNoteAccessDialog = false },
            containerColor = CharcoalSurface,
            title = {
                Text("Voice Note Storage Access", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            },
            text = {
                Text(
                    text = "Current status: ${voiceNoteAccessStatus.summaryLabel}\n\n" +
                        "• All Files Access: ${if (voiceNoteAccessStatus.hasAllFilesAccess) "Granted" else "Not granted"}\n" +
                        "• Audio Media Permission: ${if (voiceNoteAccessStatus.hasMediaAudioPermission) "Granted" else "Not granted"}\n" +
                        "• SAF Voice Notes Folder: ${if (voiceNoteAccessStatus.hasSafFolderAccess) "Connected" else "Not connected"}\n\n" +
                        "Grant All Files Access or connect Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes so voice notes copy to private storage on arrival.",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        allFilesAccessLauncher.launch(VoiceNotePermissionHelper.createAllFilesAccessIntent(context))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                ) {
                    Text("All Files Access", color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            audioPermissionLauncher.launch(VoiceNotePermissionHelper.getRequiredAudioPermission())
                        }
                    ) {
                        Text("Audio Perm", color = TealAccent)
                    }
                    TextButton(
                        onClick = {
                            voiceNotesFolderPicker.launch(VoiceNotePermissionHelper.buildWhatsAppVoiceNotesInitialUri())
                        }
                    ) {
                        Text("SAF Folder", color = TealAccent)
                    }
                    TextButton(onClick = { showVoiceNoteAccessDialog = false }) {
                        Text("Close", color = TextSecondary)
                    }
                }
            },
            shape = RoundedCornerShape(14.dp)
        )
    }

    if (showAutoCleanupConfirmDialog) {
        val retLabel = when (settings.retentionDays) {
            7 -> "7 days"
            30 -> "30 days"
            90 -> "90 days"
            else -> "all time"
        }
        AlertDialog(
            onDismissRequest = { showAutoCleanupConfirmDialog = false },
            containerColor = CharcoalSurface,
            title = {
                Text("Run Auto-Cleanup Now?", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            },
            text = {
                Text(
                    text = if (settings.retentionDays <= 0) {
                        "Your retention policy is currently set to Never. Change retention above to 7, 30, or 90 days to enable automatic expiry."
                    } else {
                        "This will permanently purge unprotected messages and archived media older than $retLabel.\n\nAll items locked in your Keep Forever Vault (${vaultBreakdown.vaultCount} media files & protected messages in filesDir/vault/) will remain untouched."
                    },
                    fontSize = 13.5.sp,
                    color = TextSecondary,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                if (settings.retentionDays > 0) {
                    TextButton(
                        onClick = {
                            showAutoCleanupConfirmDialog = false
                            viewModel.runAutoCleanupNow()
                            Toast.makeText(context, "Auto-cleanup scheduled (Vault items preserved)", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("Clean Up Now", color = AiTeal, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoCleanupConfirmDialog = false }) {
                    Text(if (settings.retentionDays > 0) "Cancel" else "OK", color = TextSecondary)
                }
            },
            shape = RoundedCornerShape(14.dp)
        )
    }

    if (showAutoArchiveConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAutoArchiveConfirmDialog = false },
            title = {
                Text(
                    text = "Confirm Auto-Archive Media",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Text(
                    text = "When enabled, WAMemory will automatically scan your connected WhatsApp folders and archive incoming photos, videos, and audio in the background.\n\nThis will consume storage space on your device. Do you confirm you want to enable automatic media archiving?",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.toggleAutoScan(true)
                        showAutoArchiveConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WhatsAppGreen,
                        contentColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Confirm & Enable", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAutoArchiveConfirmDialog = false }
                ) {
                    Text("Cancel", color = TextMuted)
                }
            },
            containerColor = CharcoalSurface,
            shape = RoundedCornerShape(12.dp)
        )
    }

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
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Settings & Privacy",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Security Section
            SectionHeader(title = "Security & Access")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Fingerprint, contentDescription = null, tint = TealAccent, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Biometric App Lock", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("Require fingerprint or device credential", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isBiometricEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && !BiometricAuthManager.isBiometricAvailable(context)) {
                                    Toast.makeText(context, "Biometric authentication not set up on device", Toast.LENGTH_SHORT).show()
                                } else {
                                    viewModel.toggleBiometric(enabled)
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = TealAccent, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsNavigationRow(
                        icon = Icons.Default.Lock,
                        title = "Secure Private Vault",
                        subtitle = "Hidden & encrypted media storage",
                        onClick = onNavigateToVault
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsNavigationRow(
                        icon = Icons.Default.SaveAlt,
                        title = "Encrypted Backup & Restore",
                        subtitle = "Hardware-grade AES-256-GCM export",
                        onClick = onNavigateToBackup
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Notification Sources Section
            SectionHeader(title = "Archiving Sources")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Notifications, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("WhatsApp Messages", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("com.whatsapp notifications", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isWaNotificationCaptureEnabled,
                            onCheckedChange = { viewModel.toggleWaCapture(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = WhatsAppGreen, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Notifications, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("WhatsApp Business", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("com.whatsapp.w4b notifications", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isWaBusinessCaptureEnabled,
                            onCheckedChange = { viewModel.toggleWaBusinessCapture(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = TealAccent, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Notifications, contentDescription = null, tint = InstagramPink, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Instagram Messages", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("com.instagram.android notifications", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isInstagramCaptureEnabled,
                            onCheckedChange = { viewModel.toggleInstagramCapture(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = InstagramPink, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Call, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Call Log History", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("WhatsApp, Business & IG calls • No audio recorded", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isCallLogCaptureEnabled,
                            onCheckedChange = { viewModel.toggleCallLogCapture(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = TealAccent, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Media & Storage Section
            SectionHeader(title = "Media & Storage")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.FolderSpecial, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Auto-Archive Media", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("Save discovered media into private storage", fontSize = 11.sp, color = TextMuted)
                            }
                        }

                        Switch(
                            checked = settings.isAutoMediaScanEnabled,
                            onCheckedChange = { willEnable ->
                                if (willEnable) {
                                    showAutoArchiveConfirmDialog = true
                                } else {
                                    viewModel.toggleAutoScan(false)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = WhatsAppGreen,
                                checkedTrackColor = CharcoalSurfaceVariant
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsNavigationRow(
                        icon = Icons.Default.Storage,
                        title = "Storage Breakdown & Auto-Retention",
                        subtitle = "Prune old records & manage disk usage",
                        onClick = onNavigateToStorage
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsNavigationRow(
                        icon = Icons.Default.Mic,
                        title = "Voice Note Storage Access",
                        subtitle = voiceNoteAccessStatus.summaryLabel,
                        onClick = {
                            viewModel.refreshVoiceNoteAccessStatus()
                            showVoiceNoteAccessDialog = true
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Storage & Auto-Cleanup Section (Vault vs Regular & Retention)
            SectionHeader(title = "Storage & Auto-Cleanup")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, AiTeal.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column {
                    // Vault Size vs Regular Archive Size breakdown
                    val totalMediaBytes = (vaultBreakdown.vaultSizeBytes + vaultBreakdown.regularSizeBytes).coerceAtLeast(1L)
                    val vaultFraction = (vaultBreakdown.vaultSizeBytes.toFloat() / totalMediaBytes.toFloat()).coerceIn(0f, 1f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Keep Forever Vault", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AiTeal)
                            Text(
                                "${formatBytes(vaultBreakdown.vaultSizeBytes)} (${vaultBreakdown.vaultCount} files)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Regular Archive", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
                            Text(
                                "${formatBytes(vaultBreakdown.regularSizeBytes)} (${vaultBreakdown.regularCount} files)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LinearProgressIndicator(
                        progress = { vaultFraction },
                        color = AiTeal,
                        trackColor = CharcoalSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text("Auto-Cleanup Retention", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Text(
                        "Unprotected messages & media older than this are purged daily",
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val retentionChips = listOf(
                        7 to "7 Days",
                        30 to "30 Days",
                        90 to "90 Days",
                        0 to "Never"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        retentionChips.forEach { (days, label) ->
                            val selected = settings.retentionDays == days
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setRetentionDays(days) },
                                label = {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AiTeal.copy(alpha = 0.22f),
                                    selectedLabelColor = AiTeal,
                                    containerColor = CharcoalSurfaceVariant,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingsNavigationRow(
                        icon = Icons.Default.Lock,
                        title = "Keep Forever Vault",
                        subtitle = "Browse protected messages, voice notes & media",
                        onClick = onNavigateToKeepForeverVault
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { showAutoCleanupConfirmDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AutoDelete, contentDescription = null, tint = AiTeal, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Clean Up Now", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // On-Device Offline AI Section
            SectionHeader(title = "On-Device AI Intelligence (Offline)")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, AiTeal.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AiTeal, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Auto Media OCR & Dedup", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text(
                                    "ML Kit offline OCR + perceptual cleanup (${aiMediaStats.analyzedImages}/${aiMediaStats.totalImages} indexed)",
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                            }
                        }

                        Switch(
                            checked = settings.isAiMediaOcrEnabled,
                            onCheckedChange = { viewModel.toggleAiMediaOcr(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = AiTeal, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }
                    if (aiMediaStats.totalImages > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val ocrFraction = (aiMediaStats.analyzedImages.toFloat() / aiMediaStats.totalImages.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { ocrFraction },
                            color = AiTeal,
                            trackColor = CharcoalSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("On-Device Semantic Index", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text(
                                    "Offline Int8 vectors (${aiEmbeddingStats.embeddedMessagesCount}/${aiEmbeddingStats.totalEmbeddableMessages} messages)",
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                            }
                        }

                        Switch(
                            checked = settings.isAiSemanticSearchEnabled,
                            onCheckedChange = { viewModel.toggleAiSemanticSearch(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = WhatsAppGreen, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }
                    if (aiEmbeddingStats.totalEmbeddableMessages > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val vecFraction = (aiEmbeddingStats.embeddedMessagesCount.toFloat() / aiEmbeddingStats.totalEmbeddableMessages.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { vecFraction },
                            color = WhatsAppGreen,
                            trackColor = CharcoalSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Smart Vault Auto-Extraction", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text(
                                    "IBANs, wallets, links, deadlines (${smartVaultStats.totalEntities} saved)",
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                            }
                        }

                        Switch(
                            checked = settings.isAiSmartVaultEnabled,
                            onCheckedChange = { viewModel.toggleAiSmartVault(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = TealAccent, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Backfill Only While Charging", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text(
                                    "Defer background AI indexing until plugged in",
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                            }
                        }

                        Switch(
                            checked = settings.isAiBackfillWhileChargingOnly,
                            onCheckedChange = { viewModel.toggleAiBackfillChargingOnly(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = TealAccent, checkedTrackColor = CharcoalSurfaceVariant)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(AiTeal.copy(alpha = 0.14f), AiBlue.copy(alpha = 0.08f))
                                )
                            )
                            .border(0.75.dp, AiTeal.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        SettingsNavigationRow(
                            icon = Icons.Default.AutoAwesome,
                            title = "Open Smart Vault",
                            subtitle = "${smartVaultStats.totalEntities} extracted · ${smartVaultStats.upcomingDeadlines} deadlines",
                            onClick = onNavigateToSmartVault
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            viewModel.runAiIndexingNow()
                            Toast.makeText(context, "Offline AI indexing started in background", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AiTeal, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Run AI Indexing Now", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // System & Diagnostics Section
            SectionHeader(title = "System & Support")

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column {
                    SettingsNavigationRow(
                        icon = Icons.Default.Build,
                        title = "Troubleshooting & Battery Guide",
                        subtitle = "Prevent Android OEM battery killer issues",
                        onClick = onNavigateToTroubleshooting
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Privacy Manifesto Box
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(TealAccent.copy(alpha = 0.08f))
                    .padding(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Zero Network Data Transmission", color = TealAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "WAMemory has zero internet permissions declared in its Android Manifest. Your notifications, message texts, and media files remain strictly local on your device.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // App version info
            Text(
                text = "WAMemory v1.0.0 · Local & Offline Archiver",
                color = TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = TealAccent,
        modifier = Modifier.padding(bottom = 6.dp, start = 4.dp)
    )
}

@Composable
private fun SettingsNavigationRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp) // Touch target minimum 48dp
            .semantics(mergeDescendants = true) {
                role = androidx.compose.ui.semantics.Role.Button
                contentDescription = "$title, $subtitle"
            }
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(icon, contentDescription = null, tint = TealAccent, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                Text(subtitle, fontSize = 11.5.sp, color = TextMuted)
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(14.dp)
        )
    }
}
