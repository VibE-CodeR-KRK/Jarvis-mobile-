package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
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
import com.example.ui.screens.AdvancedScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.ModelManagerScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VoiceScreen
import com.example.ui.theme.JarvisTheme

object JarvisRoutes {
    const val CHAT = "chat"
    const val MODELS = "models"
    const val SETTINGS = "settings"
    const val ADVANCED = "advanced"
    const val VOICE = "voice"
    const val MEMORY = "memory"
    const val PERMISSIONS = "permissions"
    const val MONITOR = "monitor"
}

private data class TopLevelNavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val topLevelDestinations = listOf(
    TopLevelNavItem(JarvisRoutes.CHAT, "Chat", Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat),
    TopLevelNavItem(JarvisRoutes.MODELS, "Models", Icons.Filled.Memory, Icons.Outlined.Memory),
    TopLevelNavItem(JarvisRoutes.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
)

@Composable
fun JarvisApp(
    viewModel: JarvisViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val appScope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: JarvisRoutes.CHAT

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(state.runtimeNotice) {
        val notice = state.runtimeNotice
        if (notice != null) {
            snackbarHostState.showSnackbar(notice)
            viewModel.dismissRuntimeNotice()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.openChatEvents.collect {
            navigateTopLevel(JarvisRoutes.CHAT)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.memorySavedEvents.collect { notice ->
            val result = snackbarHostState.showSnackbar(
                message = notice.message,
                actionLabel = "Undo",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoMemorySave(notice.undoTokens)
            }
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
                startDestination = JarvisRoutes.CHAT,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                composable(JarvisRoutes.CHAT) {
                    ChatScreen(
                        state = state,
                        onSelectConversation = viewModel::selectConversation,
                        onNewConversation = viewModel::createNewConversation,
                        onSendPrompt = viewModel::sendPrompt,
                        onStopGeneration = viewModel::stopGeneration,
                        onToggleMemoryInjection = viewModel::toggleMemoryInjection,
                        onSetUseWebSearchForNextMessage = viewModel::setUseWebSearchForNextMessage,
                        onOpenMemory = { navController.navigate(JarvisRoutes.MEMORY) },
                        onAttachDocument = viewModel::attachDocument,
                        onAttachImageForOcr = viewModel::attachImageForOcr,
                        onRemoveAttachment = viewModel::removeAttachment,
                        onStartOneTapDownload = viewModel::startOneTapModelDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onLoadModel = viewModel::switchModel,
                        onOpenModels = { navigateTopLevel(JarvisRoutes.MODELS) },
                        onOpenVoice = { navController.navigate(JarvisRoutes.VOICE) },
                        onSetRouteChatOnline = viewModel::setRouteChatOnline,
                        onAcknowledgeOnlineConsent = viewModel::acknowledgeOnlineConsent,
                        onGenerateImage = viewModel::generateImageFromPrompt,
                        onShowNotice = { notice ->
                            appScope.launch { snackbarHostState.showSnackbar(notice) }
                        },
                        onSelectModelFromPicker = viewModel::selectModelFromPicker,
                        onSaveProviderConfig = viewModel::saveProviderConfig,
                        onDeleteProviderKey = viewModel::deleteProviderKey,
                        onRemoveCustomProvider = viewModel::removeCustomProvider,
                        getMaskedProviderKey = viewModel::getMaskedProviderKey,
                        onSaveImageProviderConfig = viewModel::saveImageProviderConfig,
                        getMaskedImageKey = viewModel::getMaskedImageKey,
                        onSetPersonaPreset = viewModel::setPersonaPreset,
                        onExportChatAsMarkdown = viewModel::exportCurrentChatAsMarkdown,
                        onExportChatAsJson = viewModel::exportCurrentChatAsJson,
                        onShareChatText = viewModel::shareChatText,
                        onAcceptFallbackOffer = viewModel::acceptFallbackOffer,
                        onDismissFallbackOffer = viewModel::dismissFallbackOffer,
                        onStopWakeWord = { viewModel.setWakeWordEnabled(false) },
                    )
                }

                composable(JarvisRoutes.MODELS) {
                    ModelManagerScreen(
                        state = state,
                        onStartOneTapDownload = viewModel::startOneTapModelDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onDeleteModel = viewModel::deleteInstalledModel,
                        onLoadModel = { viewModel.loadModel(it, openChatOnSuccess = true) },
                        onUnloadModel = viewModel::unloadActiveModel,
                        onImportVisionProjector = viewModel::importVisionProjector,
                        onRemoveVisionProjector = viewModel::removeVisionProjector,
                        onOpenAdvanced = { navController.navigate(JarvisRoutes.ADVANCED) },
                    )
                }

                composable(JarvisRoutes.SETTINGS) {
                    SettingsScreen(
                        state = state,
                        onSetOfflineOnly = viewModel::setOfflineOnly,
                        onSetWebSearchEnabled = viewModel::setWebSearchEnabled,
                        onSetAutoUnloadMinutes = viewModel::setAutoUnloadMinutes,
                        onSetMaxModelRamMb = viewModel::setMaxModelRamMb,
                        onSetDarkTheme = viewModel::setDarkTheme,
                        onOpenMemory = { navController.navigate(JarvisRoutes.MEMORY) },
                        onOpenVoice = { navController.navigate(JarvisRoutes.VOICE) },
                        onOpenAdvanced = { navController.navigate(JarvisRoutes.ADVANCED) },
                        onClearAllLocalMemory = viewModel::clearAllLocalMemory,
                        onSetOnlineAiEnabled = viewModel::setOnlineAiEnabled,
                        onSaveOnlineApiSettings = viewModel::saveOnlineApiSettings,
                        onTestOnlineConnection = viewModel::testOnlineConnection,
                        onDeleteOnlineApiKey = viewModel::deleteOnlineApiKey,
                    )
                }

                composable(JarvisRoutes.ADVANCED) {
                    AdvancedScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSetContextWindow = viewModel::setContextWindow,
                        onSetKvQuant = viewModel::setKvQuant,
                        onImportLocalGguf = viewModel::importLocalGguf,
                        onStartCustomDownload = viewModel::startCustomGgufDownload,
                        onOpenMonitor = { navController.navigate(JarvisRoutes.MONITOR) },
                        onOpenPermissions = { navController.navigate(JarvisRoutes.PERMISSIONS) },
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
                        onSelectTtsVoice = viewModel::selectTtsVoice,
                        onDownloadPiperVoice = viewModel::downloadPiperVoice,
                        onDeletePiperVoice = viewModel::deletePiperVoice,
                        onSetWakeWordEnabled = viewModel::setWakeWordEnabled,
                        onAcknowledgeWakeWordConsent = viewModel::acknowledgeWakeWordConsent,
                        onSetSpeechSpeedPercent = viewModel::setSpeechSpeedPercent,
                        onSaveOnlineTtsConfig = viewModel::saveOnlineTtsConfig,
                        onDeleteOnlineTtsKey = viewModel::deleteOnlineTtsKey,
                        getMaskedOnlineTtsKey = viewModel::getMaskedOnlineTtsKey,
                    )
                }

                composable(JarvisRoutes.MEMORY) {
                    MemoryScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSetMemoryEnabled = viewModel::setMemoryEnabled,
                        onSearchChange = viewModel::updateMemorySearch,
                        onCategoryFilterChange = viewModel::setMemoryCategoryFilter,
                        onAddMemoryFact = viewModel::addMemoryFact,
                        onUpdateMemoryFact = viewModel::updateMemoryFact,
                        onTogglePin = viewModel::toggleMemoryPin,
                        onDeleteMemory = viewModel::deleteMemory,
                        onDeleteConversation = viewModel::deleteConversation,
                        onExportMemoriesJson = viewModel::exportMemoriesJson,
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
            }
        }
    }
}
