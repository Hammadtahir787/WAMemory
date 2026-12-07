package com.wamemory.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.wamemory.app.ui.screens.bookmarks.BookmarksScreen
import com.wamemory.app.ui.screens.bookmarks.BookmarksViewModel
import com.wamemory.app.ui.screens.dashboard.DashboardScreen
import com.wamemory.app.ui.screens.dashboard.DashboardViewModel
import com.wamemory.app.ui.screens.media.ImageViewerScreen
import com.wamemory.app.ui.screens.media.MediaGalleryScreen
import com.wamemory.app.ui.screens.media.MediaViewModel
import com.wamemory.app.ui.screens.media.VideoPlayerScreen
import com.wamemory.app.ui.screens.messages.ConversationDetailScreen
import com.wamemory.app.ui.screens.messages.ConversationListScreen
import com.wamemory.app.ui.screens.messages.MessagesViewModel
import com.wamemory.app.ui.screens.onboarding.OnboardingScreen
import com.wamemory.app.ui.screens.search.SearchArchiveScreen
import com.wamemory.app.ui.screens.search.SearchViewModel
import com.wamemory.app.ui.screens.settings.BackupRestoreScreen
import com.wamemory.app.ui.screens.settings.SettingsScreen
import com.wamemory.app.ui.screens.settings.SettingsViewModel
import com.wamemory.app.ui.screens.settings.StorageManagementScreen
import com.wamemory.app.ui.screens.troubleshooting.TroubleshootingScreen
import com.wamemory.app.ui.screens.vault.KeepForeverVaultScreen
import com.wamemory.app.ui.screens.vault.KeepForeverVaultViewModel
import com.wamemory.app.ui.screens.vault.SmartVaultScreen
import com.wamemory.app.ui.screens.vault.SmartVaultViewModel
import com.wamemory.app.ui.screens.vault.VaultScreen
import com.wamemory.app.ui.screens.vault.VaultViewModel
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen

data class BottomNavItem(
    val title: String,
    val route: String,
    val icon: ImageVector
)

// ---------------------------------------------------------------------------
// Transition specs - subtle and fast (<=220ms)
// ---------------------------------------------------------------------------

private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private const val PUSH_DURATION = 220
private const val POP_DURATION = 180

private val TAB_ROUTES = setOf(
    Screen.Conversations.route,
    Screen.MediaGallery.route,
    Screen.Search.route,
    Screen.Settings.route
)
private val MEDIA_ROUTES = setOf(Screen.ImageViewer.route, Screen.VideoPlayer.route)

private typealias NavTransitionScope = AnimatedContentTransitionScope<NavBackStackEntry>

private val NavTransitionScope.fromRoute: String? get() = initialState.destination.route
private val NavTransitionScope.toRoute: String? get() = targetState.destination.route
private val NavTransitionScope.isTabSwitch: Boolean
    get() = fromRoute in TAB_ROUTES && toRoute in TAB_ROUTES

private fun NavTransitionScope.appEnter(): EnterTransition =
    fadeIn(animationSpec = tween(75))

private fun NavTransitionScope.appExit(): ExitTransition =
    fadeOut(animationSpec = tween(55))

private fun NavTransitionScope.appPopEnter(): EnterTransition =
    fadeIn(animationSpec = tween(75))

private fun NavTransitionScope.appPopExit(): ExitTransition =
    fadeOut(animationSpec = tween(55))

@Composable
fun AppNavHost(
    navController: NavHostController,
    startDestination: String,
    modifier: Modifier = Modifier,
    messagesViewModel: MessagesViewModel = viewModel(),
    mediaViewModel: MediaViewModel = viewModel(),
    searchViewModel: SearchViewModel = viewModel(),
    settingsViewModel: SettingsViewModel = viewModel()
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Strictly 4 bottom navigation tabs: Chats (Home), Media, Search, Settings
    val bottomNavItems = listOf(
        BottomNavItem("Chats", Screen.Conversations.route, Icons.Default.Forum),
        BottomNavItem("Media", Screen.MediaGallery.route, Icons.Default.PermMedia),
        BottomNavItem("Search", Screen.Search.route, Icons.Default.Search),
        BottomNavItem("Settings", Screen.Settings.route, Icons.Default.Settings)
    )

    // Swipeable pager state across the 4 main tabs
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })
    val coroutineScope = rememberCoroutineScope()

    val showBottomBar = currentRoute in TAB_ROUTES
    val density = LocalDensity.current
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }

    // Start on Chats as the main home screen
    val effectiveStartDestination = if (startDestination == Screen.Dashboard.route) {
        Screen.Conversations.route
    } else {
        startDestination
    }

    Scaffold(
        containerColor = CharcoalDarkest
    ) { innerPadding ->
        val tabBottomPadding: Dp = if (bottomBarHeightPx > 0) {
            (with(density) { bottomBarHeightPx.toDp() } - innerPadding.calculateBottomPadding())
                .coerceAtLeast(0.dp)
        } else {
            80.dp
        }

        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = effectiveStartDestination,
                modifier = modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                enterTransition = { appEnter() },
                exitTransition = { appExit() },
                popEnterTransition = { appPopEnter() },
                popExitTransition = { appPopExit() }
            ) {
                composable(Screen.Onboarding.route) {
                    OnboardingScreen(
                        onFinishOnboarding = {
                            settingsViewModel.setOnboardingCompleted()
                            navController.navigate(Screen.Conversations.route) {
                                popUpTo(Screen.Onboarding.route) { inclusive = true }
                            }
                        },
                        onAttachFolder = { uri ->
                            mediaViewModel.addFolderSubscription(uri, uri.lastPathSegment ?: "WhatsApp Media")
                        }
                    )
                }

                composable(Screen.Dashboard.route) {
                    val dashboardViewModel: DashboardViewModel = viewModel()
                    Box(Modifier.padding(bottom = tabBottomPadding)) {
                        DashboardScreen(
                            viewModel = dashboardViewModel,
                            onNavigateToConversations = {
                                coroutineScope.launch { pagerState.scrollToPage(0) }
                                navController.navigate(Screen.Conversations.route)
                            },
                            onNavigateToConversation = { title, pkg -> navController.navigate(Screen.ConversationDetail.createRoute(title, pkg)) },
                            onNavigateToVault = { navController.navigate(Screen.Vault.route) },
                            onNavigateToMedia = {
                                coroutineScope.launch { pagerState.scrollToPage(1) }
                                navController.navigate(Screen.Conversations.route)
                            },
                            onNavigateToStorage = { navController.navigate(Screen.StorageManagement.route) },
                            onNavigateToTroubleshooting = { navController.navigate(Screen.Troubleshooting.route) },
                            onNavigateToSettings = {
                                coroutineScope.launch { pagerState.scrollToPage(3) }
                                navController.navigate(Screen.Conversations.route)
                            }
                        )
                    }
                }

                // Main Swipeable Tab Container (Chats <-> Media <-> Search <-> Settings)
                composable(Screen.Conversations.route) {
                    BackHandler(enabled = pagerState.currentPage != 0) {
                        coroutineScope.launch {
                            pagerState.scrollToPage(0)
                        }
                    }

                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        Box(Modifier.padding(bottom = tabBottomPadding)) {
                            when (page) {
                                0 -> ConversationListScreen(
                                    viewModel = messagesViewModel,
                                    onNavigateToConversation = { title, pkg, convId ->
                                        navController.navigate(Screen.ConversationDetail.createRoute(title, pkg, conversationId = convId))
                                    },
                                    onNavigateToSearch = {
                                        coroutineScope.launch { pagerState.scrollToPage(2) }
                                    },
                                    onNavigateToBookmarks = {
                                        navController.navigate(Screen.Bookmarks.route)
                                    },
                                    onNavigateToSmartVault = {
                                        navController.navigate(Screen.SmartVault.route)
                                    },
                                    onNavigateToKeepForeverVault = {
                                        navController.navigate(Screen.KeepForeverVault.route)
                                    }
                                )
                                1 -> MediaGalleryScreen(
                                    viewModel = mediaViewModel,
                                    onNavigateToImageViewer = { id ->
                                        navController.navigate(Screen.ImageViewer.createRoute(id))
                                    },
                                    onNavigateToVideoPlayer = { id ->
                                        navController.navigate(Screen.VideoPlayer.createRoute(id))
                                    }
                                )
                                2 -> SearchArchiveScreen(
                                    viewModel = searchViewModel,
                                    messagesViewModel = messagesViewModel,
                                    onNavigateBack = {
                                        coroutineScope.launch { pagerState.scrollToPage(0) }
                                    },
                                    onNavigateToConversation = { title, pkg, msgId, convId ->
                                        navController.navigate(Screen.ConversationDetail.createRoute(title, pkg, msgId, convId))
                                    }
                                )
                                3 -> SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onNavigateToStorage = { navController.navigate(Screen.StorageManagement.route) },
                                    onNavigateToBackup = { navController.navigate(Screen.BackupRestore.route) },
                                    onNavigateToTroubleshooting = { navController.navigate(Screen.Troubleshooting.route) },
                                    onNavigateToVault = { navController.navigate(Screen.Vault.route) },
                                    onNavigateToSmartVault = { navController.navigate(Screen.SmartVault.route) },
                                    onNavigateToKeepForeverVault = { navController.navigate(Screen.KeepForeverVault.route) }
                                )
                            }
                        }
                    }
                }

                composable(Screen.Bookmarks.route) {
                    val bookmarksViewModel: BookmarksViewModel = viewModel()
                    BookmarksScreen(
                        viewModel = bookmarksViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToConversation = { title, pkg -> navController.navigate(Screen.ConversationDetail.createRoute(title, pkg)) },
                        onNavigateToImage = { id -> navController.navigate(Screen.ImageViewer.createRoute(id)) },
                        onNavigateToVideo = { id -> navController.navigate(Screen.VideoPlayer.createRoute(id)) }
                    )
                }

                composable(
                    route = Screen.ConversationDetail.route,
                    arguments = listOf(
                        navArgument("conversationTitle") { type = NavType.StringType },
                        navArgument("packageName") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("messageId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("conversationId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val rawTitle = backStackEntry.arguments?.getString("conversationTitle") ?: ""
                    val decodedTitle = Screen.ConversationDetail.decodeTitle(rawTitle)
                    val rawPkg = backStackEntry.arguments?.getString("packageName")
                    val decodedPkg = Screen.ConversationDetail.decodePackageName(rawPkg)
                    val rawMsgId = backStackEntry.arguments?.getString("messageId")
                    val targetMessageId = Screen.ConversationDetail.decodeMessageId(rawMsgId)
                    val rawConvId = backStackEntry.arguments?.getString("conversationId")
                    val decodedConvId = Screen.ConversationDetail.decodeConversationId(rawConvId)
                    ConversationDetailScreen(
                        conversationTitle = decodedTitle,
                        packageName = decodedPkg,
                        conversationId = decodedConvId,
                        targetMessageId = targetMessageId,
                        viewModel = messagesViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToImageViewer = { id, filePath ->
                            navController.navigate(Screen.ImageViewer.createRoute(id, filePath))
                        },
                        onNavigateToVideoPlayer = { id, filePath ->
                            navController.navigate(Screen.VideoPlayer.createRoute(id, filePath))
                        }
                    )
                }

                composable(Screen.Vault.route) {
                    val vaultViewModel: VaultViewModel = viewModel()
                    Box(Modifier.padding(bottom = tabBottomPadding)) {
                        VaultScreen(
                            viewModel = vaultViewModel,
                            onNavigateToImageViewer = { id -> navController.navigate(Screen.ImageViewer.createRoute(id)) },
                            onNavigateToVideoPlayer = { id -> navController.navigate(Screen.VideoPlayer.createRoute(id)) }
                        )
                    }
                }

                composable(Screen.MediaGallery.route) {
                    LaunchedEffect(Unit) {
                        pagerState.scrollToPage(1)
                        navController.navigate(Screen.Conversations.route) {
                            popUpTo(Screen.Conversations.route) { inclusive = true }
                        }
                    }
                }

                composable(
                    route = Screen.ImageViewer.route,
                    arguments = listOf(
                        navArgument("mediaId") { type = NavType.LongType },
                        navArgument("filePath") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val mediaId = backStackEntry.arguments?.getLong("mediaId") ?: 0L
                    val filePath = backStackEntry.arguments?.getString("filePath")
                    ImageViewerScreen(
                        mediaId = mediaId,
                        filePath = filePath,
                        viewModel = mediaViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToVideoPlayer = { vId, vPath ->
                            navController.navigate(Screen.VideoPlayer.createRoute(vId, vPath))
                        }
                    )
                }

                composable(
                    route = Screen.VideoPlayer.route,
                    arguments = listOf(
                        navArgument("mediaId") { type = NavType.LongType },
                        navArgument("filePath") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val mediaId = backStackEntry.arguments?.getLong("mediaId") ?: 0L
                    val filePath = backStackEntry.arguments?.getString("filePath")
                    VideoPlayerScreen(
                        mediaId = mediaId,
                        filePath = filePath,
                        viewModel = mediaViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToImageViewer = { id, path ->
                            navController.popBackStack()
                            navController.navigate(Screen.ImageViewer.createRoute(id, path))
                        }
                    )
                }

                composable(Screen.Search.route) {
                    LaunchedEffect(Unit) {
                        pagerState.scrollToPage(2)
                        navController.navigate(Screen.Conversations.route) {
                            popUpTo(Screen.Conversations.route) { inclusive = true }
                        }
                    }
                }

                composable(Screen.StorageManagement.route) {
                    StorageManagementScreen(
                        viewModel = settingsViewModel,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable(Screen.BackupRestore.route) {
                    BackupRestoreScreen(
                        viewModel = settingsViewModel,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable(Screen.Settings.route) {
                    LaunchedEffect(Unit) {
                        pagerState.scrollToPage(3)
                        navController.navigate(Screen.Conversations.route) {
                            popUpTo(Screen.Conversations.route) { inclusive = true }
                        }
                    }
                }

                composable(Screen.Troubleshooting.route) {
                    TroubleshootingScreen(
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable(Screen.SmartVault.route) {
                    val smartVaultViewModel: SmartVaultViewModel = viewModel()
                    SmartVaultScreen(
                        viewModel = smartVaultViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToConversation = { title, pkg, msgId, convId ->
                            navController.navigate(Screen.ConversationDetail.createRoute(title, pkg, msgId, convId))
                        },
                        onNavigateToImageViewer = { mediaId ->
                            navController.navigate(Screen.ImageViewer.createRoute(mediaId))
                        }
                    )
                }

                composable(Screen.KeepForeverVault.route) {
                    val keepForeverViewModel: KeepForeverVaultViewModel = viewModel()
                    KeepForeverVaultScreen(
                        viewModel = keepForeverViewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToConversation = { title, pkg, msgId, convId ->
                            navController.navigate(Screen.ConversationDetail.createRoute(title, pkg, msgId, convId))
                        },
                        onNavigateToImageViewer = { mediaId ->
                            navController.navigate(Screen.ImageViewer.createRoute(mediaId))
                        },
                        onNavigateToVideoPlayer = { mediaId ->
                            navController.navigate(Screen.VideoPlayer.createRoute(mediaId))
                        }
                    )
                }
            }

            // Bottom bar as an animated overlay: slides away smoothly instead of popping out
            AnimatedVisibility(
                visible = showBottomBar,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(POP_DURATION, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(200)),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(PUSH_DURATION, easing = EmphasizedDecelerate)
                ) + fadeOut(animationSpec = tween(220))
            ) {
                Column(
                    modifier = Modifier
                        .onSizeChanged { size ->
                            if (size.height > 0) bottomBarHeightPx = size.height
                        }
                ) {
                    androidx.compose.material3.HorizontalDivider(
                        thickness = 0.5.dp,
                        color = CharcoalBorder.copy(alpha = 0.6f)
                    )
                    NavigationBar(
                        containerColor = CharcoalSurface,
                        contentColor = TextPrimary,
                        tonalElevation = 0.dp
                    ) {
                        bottomNavItems.forEachIndexed { index, item ->
                            val isSelected = currentRoute == Screen.Conversations.route && pagerState.currentPage == index
                            NavigationBarItem(
                                icon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.title,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        item.title,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                alwaysShowLabel = true,
                                selected = isSelected,
                                onClick = {
                                    if (currentRoute != Screen.Conversations.route) {
                                        navController.navigate(Screen.Conversations.route) {
                                            popUpTo(Screen.Conversations.route) { inclusive = true }
                                        }
                                    }
                                    coroutineScope.launch {
                                        pagerState.scrollToPage(index)
                                    }
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CharcoalDarkest,
                                    selectedTextColor = WhatsAppGreen,
                                    indicatorColor = WhatsAppGreen,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
