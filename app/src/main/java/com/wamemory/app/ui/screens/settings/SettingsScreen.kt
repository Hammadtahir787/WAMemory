package com.wamemory.app.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    var showAutoArchiveConfirmDialog by remember { mutableStateOf(false) }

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
