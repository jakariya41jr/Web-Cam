package com.example.ui

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.AppPreset
import com.example.model.HealthFixAction
import com.example.model.HookHealthCheck
import com.example.model.InstalledAppInfo
import com.example.model.MediaKind
import com.example.model.RootEnvironmentInfo
import com.example.model.RootInjectionMethod
import com.example.model.SelectedMediaInfo
import com.example.model.TargetAppScope
import com.example.model.VirtualCamConfig
import com.example.root.RootHookController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VirtualCamUiState(
    val config: VirtualCamConfig = VirtualCamConfig(),
    val rootEnv: RootEnvironmentInfo = RootEnvironmentInfo(),
    val healthChecks: List<HookHealthCheck> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val isProbingRoot: Boolean = false,
    val isRootActionBusy: Boolean = false,
    val autoSetupStep: String? = null,
    val showSetupGuide: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val isImporting: Boolean = false,
    val isPreviewPlaying: Boolean = true,
    val logs: List<String> = emptyList(),
    val isCollectingLogs: Boolean = false,
    val useRootLogs: Boolean = true,
    val feedbackMessage: String? = null
)

class VirtualCamViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = VirtualCamRepository(appContext)

    private val _uiState = MutableStateFlow(
        VirtualCamUiState(
            config = repository.loadConfig(),
            canDrawOverlays = Settings.canDrawOverlays(appContext),
            logs = LogCollector.getInternalEvents()
        )
    )
    val uiState: StateFlow<VirtualCamUiState> = _uiState.asStateFlow()

    init {
        val cfg = _uiState.value.config
        _uiState.update {
            it.copy(healthChecks = RootHookController.buildHealthChecks(it.rootEnv, cfg))
        }
        LogCollector.recordEvent("App", "JRS V CAM ready")
        probeRootEnvironment()
        loadInstalledApps()
        refreshLogs(useRootOverride = true)
    }

    fun refreshStatus() {
        val loaded = repository.loadConfig()
        val overlayAllowed = Settings.canDrawOverlays(appContext)
        _uiState.update {
            it.copy(
                config = loaded,
                canDrawOverlays = overlayAllowed,
                healthChecks = RootHookController.buildHealthChecks(it.rootEnv, loaded)
            )
        }
    }

    fun probeRootEnvironment() {
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingRoot = true) }
            val info = RootHookController.probeEnvironment()
            LogCollector.recordEvent(
                "Root",
                "granted=${info.rootGranted}, mgr=${info.rootManager}, chip=${info.chipVendor}, v4l2Loop=${info.hasV4l2Loopback}, ffmpeg=${info.ffmpegAvailable}"
            )
            applyProbedEnv(info)
        }
    }

    private fun applyProbedEnv(info: RootEnvironmentInfo) {
        _uiState.update { state ->
            val preferred = info.preferredLoopbackNode
            val nextCfg = repository.saveConfig(
                state.config.copy(
                    v4l2DevicePath = preferred ?: state.config.v4l2DevicePath,
                    lastHookReady = info.isCameraHookReady
                )
            )
            state.copy(
                config = nextCfg,
                rootEnv = info,
                healthChecks = RootHookController.buildHealthChecks(info, nextCfg),
                isProbingRoot = false
            )
        }
    }

    /**
     * One-tap automatic root setup:
     * 1. Probe root
     * 2. Grant overlay + notification + battery whitelist
     * 3. Search & load v4l2loopback.ko
     * 4. Install ffmpeg automatically if Termux exists
     * 5. Apply SELinux camera policy
     * 6. Install boot module
     * 7. Start root daemon & stage media
     */
    fun runOneTapAutoSetup() {
        if (_uiState.value.isRootActionBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true, autoSetupStep = "Checking root...") }
            var env = RootHookController.probeEnvironment()
            applyProbedEnv(env)

            if (!env.rootGranted) {
                _uiState.update {
                    it.copy(
                        isRootActionBusy = false,
                        autoSetupStep = null,
                        feedbackMessage = "Root permission required"
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(autoSetupStep = "Setting permissions...") }
            RootHookController.grantOverlayAndWhitelist()

            if (!env.hasV4l2Loopback) {
                _uiState.update { it.copy(autoSetupStep = "Loading camera driver...") }
                RootHookController.loadV4l2Loopback()
            }

            if (!env.ffmpegAvailable && env.termuxInstalled) {
                _uiState.update { it.copy(autoSetupStep = "Installing ffmpeg...") }
                RootHookController.installFfmpegViaTermux()
            }

            _uiState.update { it.copy(autoSetupStep = "Applying SELinux rules...") }
            RootHookController.applySelinuxRules(_uiState.value.config.v4l2DevicePath)

            if (!env.magiskModuleInstalled) {
                _uiState.update { it.copy(autoSetupStep = "Installing boot module...") }
                RootHookController.installMagiskModule()
            }

            _uiState.update { it.copy(autoSetupStep = "Starting engine...") }
            RootHookController.startDaemon(_uiState.value.config)

            env = RootHookController.probeEnvironment()
            applyProbedEnv(env)

            val ready = env.isCameraHookReady
            val msg = when {
                ready -> "All set! You're ready to go live"
                !env.hasV4l2Loopback && !env.ffmpegAvailable -> "Driver & ffmpeg missing — see Fix Guide"
                !env.hasV4l2Loopback -> "v4l2loopback.ko missing on kernel — see Fix Guide"
                else -> "ffmpeg missing — see Fix Guide"
            }

            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    autoSetupStep = null,
                    canDrawOverlays = Settings.canDrawOverlays(appContext),
                    showSetupGuide = !ready,
                    feedbackMessage = msg
                )
            }
            refreshLogs()
        }
    }

    fun setSetupGuideVisible(visible: Boolean) {
        _uiState.update { it.copy(showSetupGuide = visible) }
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = RootHookController.loadInstalledUserApps(appContext)
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun runHealthFix(action: HealthFixAction) {
        when (action) {
            HealthFixAction.PROBE_ROOT -> probeRootEnvironment()
            HealthFixAction.LOAD_V4L2 -> loadV4l2Loopback()
            HealthFixAction.INSTALL_FFMPEG -> installFfmpeg()
            HealthFixAction.APPLY_SELINUX -> applySelinuxRules()
            HealthFixAction.START_DAEMON -> startOrRestartRootDaemon()
            HealthFixAction.GRANT_SETUP -> grantRootOverlayAndWhitelist()
            HealthFixAction.NONE -> Unit
        }
    }

    fun loadV4l2Loopback() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.loadV4l2Loopback()
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { "v4l2loopback.ko missing on this kernel" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun installFfmpeg() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true, autoSetupStep = "Installing ffmpeg...") }
            val res = RootHookController.installFfmpegViaTermux()
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    autoSetupStep = null,
                    feedbackMessage = res.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { err -> err.message ?: "ffmpeg install failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun applySelinuxRules() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.applySelinuxRules(_uiState.value.config.v4l2DevicePath)
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { it.message ?: "SELinux failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun startOrRestartRootDaemon() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val cfg = _uiState.value.config
            val res = RootHookController.startDaemon(cfg)
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { pid ->
                            if (env.isCameraHookReady) "Live engine running (PID ${pid ?: env.daemonPid ?: "OK"})"
                            else "Daemon standby — driver/ffmpeg missing"
                        },
                        onFailure = { err -> err.message ?: "Start failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun stopRootDaemon() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.stopDaemon()
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { "Engine stopped" },
                        onFailure = { it.message ?: "Stop failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun grantRootOverlayAndWhitelist() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.grantOverlayAndWhitelist()
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    canDrawOverlays = Settings.canDrawOverlays(appContext),
                    feedbackMessage = res.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { it.message ?: "Setup failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun forceStopEnabledTargets() {
        val enabledPkgs = _uiState.value.config.targetApps
            .filter { it.isEnabled }
            .map { it.packageName }
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.forceStopTargetApps(enabledPkgs)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { count -> "Restarted $count target app(s)" },
                        onFailure = { it.message ?: "Force-stop failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun restartCameraServer() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.restartCameraServer()
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { "Camera server restarted" },
                        onFailure = { it.message ?: "Restart failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun installMagiskModule() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.installMagiskModule()
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { it.message ?: "Install failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun removeMagiskModule() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.removeMagiskModule()
            val env = RootHookController.probeEnvironment()
            applyProbedEnv(env)
            _uiState.update {
                it.copy(
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { "Boot module removed" },
                        onFailure = { it.message ?: "Remove failed" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun setInjectionMethod(method: RootInjectionMethod) {
        updateConfigAndSync(syncRoot = true) { copy(injectionMethod = method) }
    }

    fun setV4l2DevicePath(path: String) {
        val clean = path.trim()
        if (clean.isBlank()) return
        updateConfigAndSync(syncRoot = true) { copy(v4l2DevicePath = clean) }
    }

    fun setResolution(width: Int, height: Int) {
        updateConfigAndSync(syncRoot = true) { copy(targetWidth = width, targetHeight = height) }
    }

    fun setTargetFps(fps: Int) {
        updateConfigAndSync(syncRoot = true) { copy(targetFps = fps) }
    }

    fun cycleSpeed() {
        val speeds = listOf(0.5f, 1.0f, 1.5f, 2.0f)
        val curr = _uiState.value.config.playbackSpeed
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - curr) < 0.05f }
        val next = speeds[(idx + 1) % speeds.size]
        updateConfigAndSync(syncRoot = true) { copy(playbackSpeed = next) }
    }

    fun importMedia(uri: Uri, hintKind: MediaKind? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, feedbackMessage = null) }
            val result = repository.importMedia(uri, hintKind)
            result.fold(
                onSuccess = { mediaInfo ->
                    val env = _uiState.value.rootEnv
                    val updated = repository.saveConfig(
                        _uiState.value.config.copy(
                            enabled = env.isCameraHookReady,
                            forceBypass = false,
                            lastHookReady = env.isCameraHookReady,
                            selectedMedia = mediaInfo
                        )
                    )
                    if (env.rootGranted) {
                        RootHookController.stageMediaAndSyncConfig(updated)
                    }
                    _uiState.update { state ->
                        state.copy(
                            config = updated,
                            healthChecks = RootHookController.buildHealthChecks(state.rootEnv, updated),
                            isImporting = false,
                            isPreviewPlaying = true,
                            feedbackMessage = if (env.isCameraHookReady) {
                                "Ready: ${mediaInfo.displayName}"
                            } else {
                                "Loaded! Tap Auto Setup to go live"
                            }
                        )
                    }
                    refreshLogs()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            feedbackMessage = "Load failed: ${error.message ?: "Invalid file"}"
                        )
                    }
                }
            )
        }
    }

    fun clearMedia() {
        viewModelScope.launch {
            repository.clearPersistedMedia()
            val updated = repository.saveConfig(
                _uiState.value.config.copy(
                    enabled = false,
                    forceBypass = false,
                    selectedMedia = SelectedMediaInfo()
                )
            )
            if (_uiState.value.rootEnv.rootGranted) {
                RootHookController.syncConfigLive(updated)
            }
            _uiState.update { state ->
                state.copy(
                    config = updated,
                    healthChecks = RootHookController.buildHealthChecks(state.rootEnv, updated),
                    feedbackMessage = "Media cleared"
                )
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        val env = _uiState.value.rootEnv
        if (enabled && !env.isCameraHookReady) {
            runOneTapAutoSetup()
            return
        }
        updateConfigAndSync(syncRoot = true) {
            copy(
                enabled = enabled,
                forceBypass = if (enabled) false else forceBypass
            )
        }
        if (enabled && env.rootGranted && !env.daemonRunning) {
            startOrRestartRootDaemon()
        }
    }

    fun toggleQuickBypass() {
        val nextBypass = !_uiState.value.config.forceBypass
        updateConfigAndSync(syncRoot = true) {
            copy(
                enabled = if (!nextBypass && _uiState.value.rootEnv.isCameraHookReady) true else enabled,
                forceBypass = nextBypass
            )
        }
        _uiState.update {
            it.copy(
                feedbackMessage = when {
                    nextBypass -> "Real camera active"
                    it.rootEnv.isCameraHookReady -> "Virtual camera live"
                    else -> "Setup needed first"
                }
            )
        }
    }

    fun setAudioEnabled(enabled: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(audioEnabled = enabled) }
    }

    fun setMicEnabled(enabled: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(micEnabled = enabled) }
    }

    fun setLoopVideo(loop: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(loopVideo = loop) }
    }

    fun setMirrorHorizontal(mirror: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(mirrorHorizontal = mirror) }
    }

    fun cycleRotation() {
        val next = (_uiState.value.config.rotationDegrees + 90) % 360
        updateConfigAndSync(syncRoot = true) { copy(rotationDegrees = next) }
    }

    fun togglePreviewPlaying() {
        _uiState.update { it.copy(isPreviewPlaying = !it.isPreviewPlaying) }
    }

    fun setAllowAllTargetApps(allow: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(allowAllTargetApps = allow) }
    }

    fun setAutoApplyPresets(autoApply: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(autoApplyPresets = autoApply) }
    }

    fun saveCurrentAsPreset(packageName: String) {
        val cfg = _uiState.value.config
        val preset = AppPreset(
            packageName = packageName,
            virtualModeEnabled = !cfg.forceBypass,
            audioEnabled = cfg.audioEnabled,
            micEnabled = cfg.micEnabled,
            loopVideo = cfg.loopVideo,
            mirrorHorizontal = cfg.mirrorHorizontal,
            rotationDegrees = cfg.rotationDegrees
        )
        updateConfigAndSync(syncRoot = true) {
            copy(appPresets = appPresets + (packageName to preset))
        }
        _uiState.update { it.copy(feedbackMessage = "Preset saved") }
    }

    fun applyPreset(packageName: String) {
        val preset = _uiState.value.config.appPresets[packageName] ?: return
        updateConfigAndSync(syncRoot = true) {
            copy(
                enabled = _uiState.value.rootEnv.isCameraHookReady,
                forceBypass = !preset.virtualModeEnabled,
                audioEnabled = preset.audioEnabled,
                micEnabled = preset.micEnabled,
                loopVideo = preset.loopVideo,
                mirrorHorizontal = preset.mirrorHorizontal,
                rotationDegrees = preset.rotationDegrees
            )
        }
        _uiState.update { it.copy(feedbackMessage = "Preset applied") }
    }

    fun deletePreset(packageName: String) {
        updateConfigAndSync(syncRoot = true) {
            copy(appPresets = appPresets - packageName)
        }
    }

    fun toggleTargetApp(packageName: String) {
        updateConfigAndSync(syncRoot = true) {
            copy(
                targetApps = targetApps.map { scope ->
                    if (scope.packageName == packageName) scope.copy(isEnabled = !scope.isEnabled) else scope
                }
            )
        }
    }

    fun addOrToggleInstalledApp(app: InstalledAppInfo) {
        val existing = _uiState.value.config.targetApps.firstOrNull { it.packageName == app.packageName }
        if (existing != null) {
            toggleTargetApp(app.packageName)
            return
        }
        val newScope = TargetAppScope(
            packageName = app.packageName,
            displayName = app.label,
            category = "Installed",
            isEnabled = true,
            isBuiltIn = false
        )
        updateConfigAndSync(syncRoot = true) { copy(targetApps = listOf(newScope) + targetApps) }
        _uiState.update { it.copy(feedbackMessage = "Added ${app.label}") }
    }

    fun addCustomTargetApp(rawPackage: String) {
        val pkg = rawPackage.trim()
        val validRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        if (!validRegex.matches(pkg)) {
            _uiState.update { it.copy(feedbackMessage = "Invalid package name") }
            return
        }
        if (_uiState.value.config.targetApps.any { it.packageName == pkg }) {
            _uiState.update { it.copy(feedbackMessage = "Already added") }
            return
        }
        val newScope = TargetAppScope(
            packageName = pkg,
            displayName = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
            category = "Custom",
            isEnabled = true,
            isBuiltIn = false
        )
        updateConfigAndSync(syncRoot = true) { copy(targetApps = listOf(newScope) + targetApps) }
        _uiState.update { it.copy(feedbackMessage = "Added $pkg") }
    }

    fun removeCustomTargetApp(packageName: String) {
        updateConfigAndSync(syncRoot = true) {
            copy(
                targetApps = targetApps.filterNot { it.packageName == packageName && !it.isBuiltIn },
                appPresets = appPresets - packageName
            )
        }
    }

    fun setUseRootLogs(useRoot: Boolean) {
        _uiState.update { it.copy(useRootLogs = useRoot) }
        refreshLogs(useRootOverride = useRoot)
    }

    fun refreshLogs(useRootOverride: Boolean? = null) {
        val useRoot = useRootOverride ?: _uiState.value.useRootLogs
        viewModelScope.launch {
            _uiState.update { it.copy(isCollectingLogs = true) }
            val result = LogCollector.collectLogs(useRoot = useRoot)
            _uiState.update { state ->
                state.copy(
                    isCollectingLogs = false,
                    logs = result.getOrElse { listOf("Log error: ${it.message}") }
                )
            }
        }
    }

    fun clearLogs() {
        LogCollector.clearInternalEvents()
        _uiState.update {
            it.copy(
                logs = listOf("=== JRS V CAM Events ===", "(Cleared)"),
                feedbackMessage = "Logs cleared"
            )
        }
    }

    fun showFeedback(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun updateConfigAndSync(
        syncRoot: Boolean,
        transform: VirtualCamConfig.() -> VirtualCamConfig
    ) {
        val next = repository.saveConfig(_uiState.value.config.transform())
        _uiState.update {
            it.copy(
                config = next,
                healthChecks = RootHookController.buildHealthChecks(it.rootEnv, next),
                canDrawOverlays = Settings.canDrawOverlays(appContext)
            )
        }
        if (syncRoot && _uiState.value.rootEnv.rootGranted) {
            viewModelScope.launch {
                RootHookController.syncConfigLive(next)
            }
        }
    }
}
