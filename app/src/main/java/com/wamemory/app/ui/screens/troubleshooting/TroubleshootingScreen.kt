package com.wamemory.app.ui.screens.troubleshooting

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.service.WhatsAppNotificationListenerService
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary

@Composable
fun TroubleshootingScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val isIgnoringBatteryOptimizations = remember {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && powerManager != null) {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } else true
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
                text = "Troubleshooting & Health",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                modifier = Modifier.semantics { heading() }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Truthful Capabilities & Limitations Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CharcoalSurface)
                    .padding(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Realistic Archival Boundaries", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• WAMemory reads notifications delivered to your device status bar.\n" +
                                "• Messages sent and deleted before WAMemory was installed cannot be recovered.\n" +
                                "• If a chat is muted in WhatsApp and does not generate a notification, Android will not broadcast it to listeners.\n" +
                                "• Media files deleted before Android or WAMemory can index them cannot be magically restored.\n" +
                                "• Background execution is governed by Android and device manufacturer policies; uninterrupted operation cannot be guaranteed by any third-party app.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Issue 1: OEM Battery Optimization (Optional)
            TroubleshootCard(
                icon = Icons.Default.BatteryAlert,
                title = "Battery Optimization (Optional)",
                description = if (isIgnoringBatteryOptimizations) "✓ Battery optimization is currently unrestricted for WAMemory."
                else "Optional: Some device manufacturers (Samsung, Xiaomi, OnePlus) aggressively stop background listeners when the screen turns off. Setting battery usage to 'Unrestricted' may help prevent unexpected disconnections.",
                actionButtonText = if (isIgnoringBatteryOptimizations) "Review Battery Settings" else "Review Battery Settings",
                onAction = {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }
                    } catch (e: Exception) {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Issue 2: WhatsApp Preview Settings
            TroubleshootCard(
                icon = Icons.Default.Visibility,
                title = "Notification Previews in WhatsApp",
                description = "If captured messages display \"New message\" without text, ensure WhatsApp Settings > Notifications > \"Show preview\" or \"High priority notifications\" is enabled.",
                actionButtonText = "Open WhatsApp Notification Settings",
                onAction = {
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:com.whatsapp")
                        }
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Could not open WhatsApp settings", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Issue 3: Reconnect Service
            TroubleshootCard(
                icon = Icons.Default.Refresh,
                title = "Listener Service Reconnection",
                description = "If notifications stopped arriving, tap 'Repair & Rebind Now' to force Android to re-hook the notification listener without restarting your phone.",
                actionButtonText = "Repair & Rebind Now",
                onAction = {
                    WhatsAppNotificationListenerService.forceRebind(context)
                    Toast.makeText(context, "Listener service refreshed & rebound", Toast.LENGTH_SHORT).show()
                },
                secondaryActionButtonText = "Open Notification Access Settings",
                onSecondaryAction = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Issue 4: Infinix / Transsion / Xiaomi Auto-Start & Sleep Prevention
            TroubleshootCard(
                icon = Icons.Default.BatteryAlert,
                title = "Background Auto-Start & Memory Freeze (Infinix / Xiaomi)",
                description = "Manufacturer battery managers (such as Infinix Phone Master or Xiaomi MIUI) freeze background apps when the screen turns off:\n\n" +
                        "• Enable 'Auto-start' or 'Secondary launch' for WAMemory in Phone Master / Special App Access.\n" +
                        "• Set Battery to 'Unrestricted' (Don't optimize).\n" +
                        "• In your phone's Recent Apps screen, lock WAMemory so it is not closed by memory cleaners.",
                actionButtonText = "Open WAMemory App Settings",
                onAction = {
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Could not open settings", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun TroubleshootCard(
    icon: ImageVector,
    title: String,
    description: String,
    actionButtonText: String,
    onAction: () -> Unit,
    secondaryActionButtonText: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CharcoalSurface)
            .padding(14.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = description,
                color = TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = CharcoalSurfaceVariant),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(actionButtonText, color = TextPrimary, fontSize = 12.sp)
            }

            if (secondaryActionButtonText != null && onSecondaryAction != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = onSecondaryAction,
                    colors = ButtonDefaults.buttonColors(containerColor = CharcoalDarkest),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(secondaryActionButtonText, color = TextSecondary, fontSize = 11.5.sp)
                }
            }
        }
    }
}
