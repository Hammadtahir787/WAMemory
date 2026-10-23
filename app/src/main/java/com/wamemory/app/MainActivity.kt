package com.wamemory.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.navigation.compose.rememberNavController
import com.wamemory.app.data.security.BiometricAuthManager
import com.wamemory.app.ui.navigation.AppNavHost
import com.wamemory.app.ui.navigation.Screen
import com.wamemory.app.ui.screens.lock.BiometricLockScreen
import com.wamemory.app.ui.components.LaunchLoader
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.WAMemoryTheme

class MainActivity : FragmentActivity() {

    private var isAuthenticatedInSession by mutableStateOf(false)
    private var isLaunchAnimationComplete by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as WAMemoryApplication
        val settingsFlow = app.settingsRepository.settings

        setContent {
            val settings by settingsFlow.collectAsState()
            val navController = rememberNavController()

            WAMemoryTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = CharcoalDarkest
                ) {
                    if (!isLaunchAnimationComplete) {
                        LaunchLoader()
                        LaunchedEffect(Unit) {
                            kotlinx.coroutines.delay(2_000)
                            isLaunchAnimationComplete = true
                            if (settings.isBiometricEnabled && !isAuthenticatedInSession) {
                                triggerBiometricPrompt()
                            }
                        }
                    } else {
                        WAMemoryContent(
                            settings = settings,
                            isAuthenticated = isAuthenticatedInSession,
                            onUnlock = { triggerBiometricPrompt() },
                            navController = navController
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as? WAMemoryApplication ?: return
        if (isLaunchAnimationComplete && app.settingsRepository.settings.value.isBiometricEnabled && !isAuthenticatedInSession) {
            triggerBiometricPrompt()
        }
        com.wamemory.app.service.WhatsAppNotificationListenerService.ensureListenerBound(this)
    }

    private fun triggerBiometricPrompt() {
        if (!BiometricAuthManager.isBiometricAvailable(this)) {
            // Fallback if biometric was disabled at OS level
            isAuthenticatedInSession = true
            return
        }

        BiometricAuthManager.authenticate(
            activity = this,
            title = "Unlock WAMemory",
            subtitle = "Verify fingerprint or device lock to view your archive",
            onSuccess = {
                isAuthenticatedInSession = true
            },
            onError = { errorMsg ->
                Toast.makeText(this, errorMsg, Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun WAMemoryContent(
    settings: com.wamemory.app.data.repository.AppSettings,
    isAuthenticated: Boolean,
    onUnlock: () -> Unit,
    navController: androidx.navigation.NavHostController
) {
    val requiresAuth = settings.isBiometricEnabled && !isAuthenticated
    if (requiresAuth) {
        BiometricLockScreen(onUnlockClicked = onUnlock)
    } else {
        val startDestination = if (settings.hasCompletedOnboarding) Screen.Dashboard.route else Screen.Onboarding.route
        AppNavHost(navController = navController, startDestination = startDestination)
    }
}
