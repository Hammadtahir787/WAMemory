package com.wamemory.app.ui.screens.onboarding

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.service.WhatsAppNotificationListenerService
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary

@Composable
fun OnboardingScreen(
    onFinishOnboarding: () -> Unit,
    onAttachFolder: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isNotificationAccessGranted by remember { mutableStateOf(false) }
    var hasFolderAttached by remember { mutableStateOf(false) }

    fun refreshPermission() {
        isNotificationAccessGranted = WhatsAppNotificationListenerService.isPermissionGranted(context)
    }

    LaunchedEffect(Unit) {
        refreshPermission()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: SecurityException) {
                android.util.Log.e("Onboarding", "Failed to take persistable URI permission", e)
            }
            onAttachFolder(uri)
            hasFolderAttached = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(20.dp))

        // Hero Icon
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(TealAccent.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Archive,
                contentDescription = null,
                tint = TealAccent,
                modifier = Modifier.size(36.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Welcome to WAMemory",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = TextPrimary
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Your private, honest, and offline WhatsApp notification & media archiver.",
            fontSize = 13.sp,
            color = TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Step 1: Privacy Guarantee Card
        OnboardingStepCard(
            stepNumber = "1",
            title = "100% Local & Zero Network",
            description = "WAMemory does not require INTERNET permission. Messages and media never leave your device.",
            icon = Icons.Default.Shield,
            isComplete = true
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Step 2: Notification Listener Access
        OnboardingStepCard(
            stepNumber = "2",
            title = "Enable Notification Access",
            description = "Allows WAMemory to record incoming WhatsApp notification previews in real time.",
            icon = Icons.Default.NotificationsActive,
            isComplete = isNotificationAccessGranted,
            action = {
                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isNotificationAccessGranted) CharcoalSurface else TealAccent
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isNotificationAccessGranted) "✓ Access Granted" else "Grant Notification Access",
                        color = if (isNotificationAccessGranted) TealAccent else CharcoalDarkest,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Step 3: Media Folder Access
        OnboardingStepCard(
            stepNumber = "3",
            title = "Grant Media Folder Access (Optional)",
            description = "Select WhatsApp Media directory (Android/media/com.whatsapp) to index accessible photos and videos.",
            icon = Icons.Default.FolderOpen,
            isComplete = hasFolderAttached,
            action = {
                Button(
                    onClick = { folderPickerLauncher.launch(null) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasFolderAttached) CharcoalSurface else TealAccent
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (hasFolderAttached) "✓ Folder Selected" else "Select WhatsApp Media Folder",
                        color = if (hasFolderAttached) TealAccent else CharcoalDarkest,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(30.dp))

        // Complete Button
        Button(
            onClick = {
                refreshPermission()
                onFinishOnboarding()
            },
            colors = ButtonDefaults.buttonColors(containerColor = TealAccent),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = "Get Started",
                color = CharcoalDarkest,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
private fun OnboardingStepCard(
    stepNumber: String,
    title: String,
    description: String,
    icon: ImageVector,
    isComplete: Boolean,
    action: (@Composable () -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CharcoalSurface)
            .padding(16.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(if (isComplete) TealAccent else CharcoalDarkest),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isComplete) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = CharcoalDarkest, modifier = Modifier.size(16.dp))
                        } else {
                            Text(stepNumber, color = TealAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                }

                Icon(icon, contentDescription = null, tint = if (isComplete) TealAccent else TextMuted, modifier = Modifier.size(18.dp))
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = description,
                fontSize = 12.sp,
                color = TextSecondary,
                lineHeight = 16.sp
            )

            if (action != null) {
                Spacer(modifier = Modifier.height(12.dp))
                action()
            }
        }
    }
}
