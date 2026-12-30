package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.MediaKind
import com.example.model.VirtualCamConstants
import com.example.overlay.FloatingControlService
import com.example.ui.VirtualCamViewModel
import com.example.ui.screens.NotesScreen
import com.example.ui.screens.ScopesScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.VirtualCamTheme

private enum class VirtualCamTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_studio"
    ),
    APPS(
        labelRes = R.string.nav_scopes,
        selectedIcon = Icons.Filled.Apps,
        unselectedIcon = Icons.Outlined.Apps,
        testTag = "nav_scopes"
    ),
    ROOT(
        labelRes = R.string.nav_notes,
        selectedIcon = Icons.Filled.Security,
        unselectedIcon = Icons.Outlined.Security,
        testTag = "nav_notes"
    )
}

class MainActivity : ComponentActivity() {

    private val viewModel: VirtualCamViewModel by viewModels()

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.importMedia(uri, MediaKind.VIDEO) }

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.importMedia(uri, MediaKind.IMAGE) }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.importMedia(uri, null) }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshStatus()
        if (Settings.canDrawOverlays(this)) {
            startFloatingOverlayWithNotificationCheck()
        } else {
            viewModel.showFeedback("Overlay permission denied")
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (Settings.canDrawOverlays(this)) FloatingControlService.start(this)
    }

    private val configBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.refreshStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        ContextCompat.registerReceiver(
            this,
            configBroadcastReceiver,
            IntentFilter(VirtualCamConstants.ACTION_CONFIG_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            VirtualCamTheme(darkTheme = true) {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                JrsVCamShell(
                    viewModel = viewModel,
                    feedbackMessage = uiState.feedbackMessage,
                    onPickVideo = {
                        pickVideoLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                        )
                    },
                    onPickPhoto = {
                        pickPhotoLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onBrowseFiles = {
                        openDocumentLauncher.launch(arrayOf("video/*", "image/*"))
                    },
                    onRequestOverlayPermission = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        overlayPermissionLauncher.launch(intent)
                    },
                    onToggleFloatingOverlay = { enable ->
                        if (enable) {
                            if (Settings.canDrawOverlays(this)) {
                                startFloatingOverlayWithNotificationCheck()
                            } else {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                                overlayPermissionLauncher.launch(intent)
                            }
                        } else {
                            FloatingControlService.stop(this)
                            viewModel.refreshStatus()
                        }
                    }
                )
            }
        }
    }

    private fun startFloatingOverlayWithNotificationCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            FloatingControlService.start(this)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshStatus()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(configBroadcastReceiver) }
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JrsVCamShell(
    viewModel: VirtualCamViewModel,
    feedbackMessage: String?,
    onPickVideo: () -> Unit,
    onPickPhoto: () -> Unit,
    onBrowseFiles: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleFloatingOverlay: (Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(VirtualCamTab.HOME) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(feedbackMessage) {
        if (!feedbackMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(feedbackMessage)
            viewModel.dismissFeedback()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 720.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.jrs_vcam_logo),
                                contentDescription = stringResource(R.string.app_name),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = 1.5.dp,
                                        brush = Brush.sweepGradient(listOf(NeonPurple, NeonCyan, NeonPurple)),
                                        shape = CircleShape
                                    )
                            )
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    },
                    actions = {
                        val rootOk = uiState.rootEnv.rootGranted
                        Surface(
                            shape = CircleShape,
                            color = if (rootOk) EmeraldSignal.copy(alpha = 0.16f) else MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (rootOk) EmeraldSignal else MaterialTheme.colorScheme.error)
                                )
                                Text(
                                    text = if (rootOk) "ROOT" else "NO SU",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (rootOk) EmeraldSignal else MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        modifier = Modifier.navigationBarsPadding(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        VirtualCamTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        VirtualCamTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    when (currentTab) {
                        VirtualCamTab.HOME -> StudioScreen(
                            state = uiState,
                            onPickVideo = onPickVideo,
                            onPickPhoto = onPickPhoto,
                            onBrowseFiles = onBrowseFiles,
                            onClearMedia = viewModel::clearMedia,
                            onToggleEnabled = viewModel::setEnabled,
                            onToggleQuickBypass = viewModel::toggleQuickBypass,
                            onToggleAudio = viewModel::setAudioEnabled,
                            onToggleMic = viewModel::setMicEnabled,
                            onToggleLoop = viewModel::setLoopVideo,
                            onToggleMirror = viewModel::setMirrorHorizontal,
                            onCycleRotation = viewModel::cycleRotation,
                            onCycleSpeed = viewModel::cycleSpeed,
                            onSetResolution = viewModel::setResolution,
                            onSetFps = viewModel::setTargetFps,
                            onTogglePreviewPlaying = viewModel::togglePreviewPlaying,
                            onRequestOverlayPermission = onRequestOverlayPermission,
                            onToggleFloatingOverlay = onToggleFloatingOverlay,
                            onAutoSetup = viewModel::runOneTapAutoSetup,
                            onInstallFfmpeg = viewModel::installFfmpeg,
                            onToggleSetupGuide = viewModel::setSetupGuideVisible,
                            onCopiedFeedback = viewModel::showFeedback
                        )

                        VirtualCamTab.APPS -> ScopesScreen(
                            config = uiState.config,
                            installedApps = uiState.installedApps,
                            isLoadingApps = uiState.isLoadingApps,
                            rootGranted = uiState.rootEnv.rootGranted,
                            isRootBusy = uiState.isRootActionBusy,
                            onToggleAllowAllTargets = viewModel::setAllowAllTargetApps,
                            onToggleAutoApplyPresets = viewModel::setAutoApplyPresets,
                            onRefreshInstalledApps = viewModel::loadInstalledApps,
                            onForceStopTargets = viewModel::forceStopEnabledTargets,
                            onToggleTargetApp = viewModel::toggleTargetApp,
                            onPickInstalledApp = viewModel::addOrToggleInstalledApp,
                            onSavePreset = viewModel::saveCurrentAsPreset,
                            onApplyPreset = viewModel::applyPreset,
                            onDeletePreset = viewModel::deletePreset,
                            onAddCustomPackage = viewModel::addCustomTargetApp,
                            onRemoveCustomPackage = viewModel::removeCustomTargetApp
                        )

                        VirtualCamTab.ROOT -> NotesScreen(
                            state = uiState,
                            onProbeRoot = viewModel::probeRootEnvironment,
                            onRunFix = viewModel::runHealthFix,
                            onLoadV4l2 = viewModel::loadV4l2Loopback,
                            onApplySelinux = viewModel::applySelinuxRules,
                            onGrantSetup = viewModel::grantRootOverlayAndWhitelist,
                            onRestartCameraServer = viewModel::restartCameraServer,
                            onInstallMagiskModule = viewModel::installMagiskModule,
                            onRemoveMagiskModule = viewModel::removeMagiskModule,
                            onUpdateV4l2Node = viewModel::setV4l2DevicePath,
                            onToggleUseRootLogs = viewModel::setUseRootLogs,
                            onRefreshLogs = { viewModel.refreshLogs() },
                            onClearLogs = viewModel::clearLogs,
                            onLogsCopied = { viewModel.showFeedback("Logs copied") }
                        )
                    }
                }
            }
        }
    }
}
