package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.screens.AgentScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.ModelManagerScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SystemHubScreen
import com.example.ui.screens.VoiceScreen
import com.example.ui.theme.JarvisTheme

object JarvisRoutes {
    const val HOME = "home"
    const val CHAT = "chat"
    const val MODELS = "models"
    const val AGENT = "agent"
    const val SYSTEM = "system"
    const val VOICE = "voice"
    const val MEMORY = "memory"
    const val PERMISSIONS = "permissions"
    const val MONITOR = "monitor"
    const val SETTINGS = "settings"
}

private data class TopLevelNavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val topLevelDestinations = listOf(
    TopLevelNavItem(JarvisRoutes.HOME, "Home", Icons.Filled.Home, Icons.Outlined.Home),
    TopLevelNavItem(JarvisRoutes.CHAT, "Chat", Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat),
    TopLevelNavItem(JarvisRoutes.MODELS, "Models", Icons.Filled.Memory, Icons.Outlined.Memory),
    TopLevelNavItem(JarvisRoutes.AGENT, "Screen", Icons.Filled.AutoAwesomeMosaic, Icons.Outlined.AutoAwesomeMosaic),
    TopLevelNavItem(JarvisRoutes.SYSTEM, "System", Icons.Filled.Tune, Icons.Outlined.Tune),
)

@Composable
fun JarvisApp(
    viewModel: JarvisViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: JarvisRoutes.HOME

    LaunchedEffect(state.runtimeNotice) {
        val notice = state.runtimeNotice
        if (notice != null) {
            snackbarHostState.showSnackbar(notice)
            viewModel.dismissRuntimeNotice()
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val showBottomBar = topLevelDestinations.any { it.route == currentRoute }

    JarvisTheme(darkTheme = state.darkTheme) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (showBottomBar) {
                    Box {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                        ) {
                            topLevelDestinations.forEach { item ->
                                val selected = currentRoute == item.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.testTag("nav_${item.route}"),
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = JarvisRoutes.HOME,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                composable(JarvisRoutes.HOME) {
                    HomeScreen(
                        state = state,
                        onOpenChat = { convId ->
                            if (convId != null) viewModel.selectConversation(convId)
                            navigateTopLevel(JarvisRoutes.CHAT)
                        },
                        onOpenModels = { navigateTopLevel(JarvisRoutes.MODELS) },
                        onOpenAgent = { navigateTopLevel(JarvisRoutes.AGENT) },
                        onOpenVoice = { navController.navigate(JarvisRoutes.VOICE) },
                        onOpenMonitor = { navController.navigate(JarvisRoutes.MONITOR) },
                        onOpenPermissions = { navController.navigate(JarvisRoutes.PERMISSIONS) },
                        onUnloadModel = viewModel::unloadActiveModel,
                    )
                }

                composable(JarvisRoutes.CHAT) {
                    ChatScreen(
                        state = state,
                        onSelectConversation = viewModel::selectConversation,
                        onNewConversation = viewModel::createNewConversation,
                        onSendPrompt = viewModel::sendPrompt,
                        onStopGeneration = viewModel::stopGeneration,
                        onToggleMemoryInjection = viewModel::toggleMemoryInjection,
                        onToggleScreenContext = viewModel::toggleScreenContextAttachment,
                        onOpenModels = { navigateTopLevel(JarvisRoutes.MODELS) },
                        onOpenVoice = { navController.navigate(JarvisRoutes.VOICE) },
                    )
                }

                composable(JarvisRoutes.MODELS) {
                    ModelManagerScreen(
                        state = state,
                        onSelectBackendFilter = viewModel::setBackendFilter,
                        onImportLocalGguf = viewModel::importLocalGguf,
                        onStartVerifiedDownload = viewModel::startVerifiedModelDownload,
                        onStartCustomDownload = viewModel::startCustomGgufDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onDeleteModel = viewModel::deleteInstalledModel,
                        onLoadModel = viewModel::loadModel,
                        onUnloadModel = viewModel::unloadActiveModel,
                    )
                }

                composable(JarvisRoutes.AGENT) {
                    AgentScreen(
                        state = state,
                        createMediaProjectionIntent = viewModel::createMediaProjectionIntent,
                        onMediaProjectionResult = viewModel::onMediaProjectionResult,
                        onStopScreenCapture = viewModel::stopScreenCapture,
                        onClearScreenCapture = viewModel::clearScreenCapture,
                        onAskAboutScreenInChat = {
                            if (!state.attachScreenContext) {
                                viewModel.toggleScreenContextAttachment()
                            }
                            navigateTopLevel(JarvisRoutes.CHAT)
                            viewModel.sendPrompt(
                                rawPrompt = "Review the attached screen capture metadata (resolution and FLAG_SECURE status). Visual AI analysis is not implemented in PALM V1.",
                                attachScreenContextOverride = true,
                            )
                        },
                        onApproveAction = viewModel::approvePendingAction,
                        onDenyAction = viewModel::denyPendingAction,
                        onRefreshPermissions = viewModel::refreshOsPermissions,
                    )
                }

                composable(JarvisRoutes.SYSTEM) {
                    SystemHubScreen(
                        state = state,
                        onOpenVoice = { navController.navigate(JarvisRoutes.VOICE) },
                        onOpenMemory = { navController.navigate(JarvisRoutes.MEMORY) },
                        onOpenPermissions = { navController.navigate(JarvisRoutes.PERMISSIONS) },
                        onOpenMonitor = { navController.navigate(JarvisRoutes.MONITOR) },
                        onOpenSettings = { navController.navigate(JarvisRoutes.SETTINGS) },
                    )
                }

                composable(JarvisRoutes.VOICE) {
                    VoiceScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onStartListening = viewModel::startVoiceListening,
                        onStopListening = viewModel::stopVoiceListening,
                        onPermissionChanged = viewModel::refreshOsPermissions,
                        onSpeakOffline = viewModel::speakLastAssistantMessage,
                        onStopSpeaking = viewModel::stopSpeaking,
                        onWakeWordClick = viewModel::notifyWakeWordUnsupported,
                        onSendTranscriptToChat = { transcript ->
                            navigateTopLevel(JarvisRoutes.CHAT)
                            viewModel.sendPrompt(transcript)
                        },
                    )
                }

                composable(JarvisRoutes.MEMORY) {
                    MemoryScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSearchChange = viewModel::updateMemorySearch,
                        onCategoryFilterChange = viewModel::setMemoryCategoryFilter,
                        onAddMemoryFact = viewModel::addMemoryFact,
                        onTogglePin = viewModel::toggleMemoryPin,
                        onDeleteMemory = viewModel::deleteMemory,
                        onDeleteConversation = viewModel::deleteConversation,
                    )
                }

                composable(JarvisRoutes.PERMISSIONS) {
                    PermissionsScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onRefreshPermissions = viewModel::refreshOsPermissions,
                        createMediaProjectionIntent = viewModel::createMediaProjectionIntent,
                        onMediaProjectionResult = viewModel::onMediaProjectionResult,
                    )
                }

                composable(JarvisRoutes.MONITOR) {
                    MonitorScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(JarvisRoutes.SETTINGS) {
                    SettingsScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSetOfflineOnly = viewModel::setOfflineOnly,
                        onSetAutoUnloadMinutes = viewModel::setAutoUnloadMinutes,
                        onSetContextWindow = viewModel::setContextWindow,
                        onSetMaxModelRamMb = viewModel::setMaxModelRamMb,
                        onSetRequireAgentConfirm = viewModel::setRequireAgentConfirmation,
                        onSetDarkTheme = viewModel::setDarkTheme,
                        onSetKvQuant = viewModel::setKvQuant,
                        onClearAllLocalMemory = viewModel::clearAllLocalMemory,
                    )
                }
            }
        }
    }
}
