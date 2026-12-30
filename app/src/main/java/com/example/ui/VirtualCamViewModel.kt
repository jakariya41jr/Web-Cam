package com.example.ui

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.AppPreset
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
    val isProbingRoot: Boolean = false,
    val isRootActionBusy: Boolean = false,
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
        LogCollector.recordEvent(
            "App",
            "Started direct-root mode: method=${cfg.injectionMethod.wireValue}, armed=${cfg.isEffectivelyArmed}"
        )
        probeRootEnvironment()
        refreshLogs(useRootOverride = true)
    }

    fun refreshStatus() {
        val loaded = repository.loadConfig()
        val overlayAllowed = Settings.canDrawOverlays(appContext)
        _uiState.update {
            it.copy(
                config = loaded,
                canDrawOverlays = overlayAllowed
            )
        }
    }

    fun probeRootEnvironment() {
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingRoot = true) }
            val info = RootHookController.probeEnvironment()
            LogCollector.recordEvent(
                "RootProbe",
                "granted=${info.rootGranted}, mgr=${info.rootManager}, selinux=${info.selinuxMode}, " +
                    "daemon=${info.daemonRunning}(pid=${info.daemonPid}), v4l2=${info.v4l2Nodes.size}, ffmpeg=${info.ffmpegAvailable}"
            )
            _uiState.update { state ->
                val syncedConfig = if (info.v4l2Nodes.isNotEmpty() && !info.v4l2Nodes.contains(state.config.v4l2DevicePath)) {
                    repository.saveConfig(state.config.copy(v4l2DevicePath = info.v4l2Nodes.first()))
                } else {
                    state.config
                }
                state.copy(
                    config = syncedConfig,
                    rootEnv = info,
                    isProbingRoot = false
                )
            }
        }
    }

    fun startOrRestartRootDaemon() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val cfg = _uiState.value.config
            val res = RootHookController.startDaemon(cfg)
            res.fold(
                onSuccess = { pid ->
                    val env = RootHookController.probeEnvironment()
                    _uiState.update {
                        it.copy(
                            rootEnv = env,
                            isRootActionBusy = false,
                            feedbackMessage = "Root daemon running (PID ${pid ?: env.daemonPid ?: "active"})"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isRootActionBusy = false,
                            feedbackMessage = "Root daemon failed: ${err.message ?: "Check root permission"}"
                        )
                    }
                }
            )
            refreshLogs()
        }
    }

    fun stopRootDaemon() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRootActionBusy = true) }
            val res = RootHookController.stopDaemon()
            val env = RootHookController.probeEnvironment()
            _uiState.update {
                it.copy(
                    rootEnv = env,
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { "Root daemon stopped" },
                        onFailure = { "Stop failed: ${it.message}" }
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
                        onSuccess = { it },
                        onFailure = { "Root setup failed: ${it.message}" }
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
                        onSuccess = { count -> "Force-stopped $count target app(s) via root" },
                        onFailure = { "Force-stop failed: ${it.message}" }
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
                        onSuccess = { "Triggered cameraserver restart via root" },
                        onFailure = { "Restart failed: ${it.message}" }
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
            _uiState.update {
                it.copy(
                    rootEnv = env,
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { it },
                        onFailure = { "Module install failed: ${it.message}" }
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
            _uiState.update {
                it.copy(
                    rootEnv = env,
                    isRootActionBusy = false,
                    feedbackMessage = res.fold(
                        onSuccess = { "Removed persistent root module" },
                        onFailure = { "Module remove failed: ${it.message}" }
                    )
                )
            }
            refreshLogs()
        }
    }

    fun setInjectionMethod(method: RootInjectionMethod) {
        updateConfigAndSync(syncRoot = true) { copy(injectionMethod = method) }
        LogCollector.recordEvent("RootMethod", "Selected injection method -> ${method.wireValue}")
    }

    fun setV4l2DevicePath(path: String) {
        val clean = path.trim()
        if (clean.isBlank()) return
        updateConfigAndSync(syncRoot = true) { copy(v4l2DevicePath = clean) }
        LogCollector.recordEvent("RootNode", "V4L2 node -> $clean")
    }

    fun importMedia(uri: Uri, hintKind: MediaKind? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, feedbackMessage = null) }
            val result = repository.importMedia(uri, hintKind)
            result.fold(
                onSuccess = { mediaInfo ->
                    val updated = repository.saveConfig(
                        _uiState.value.config.copy(
                            enabled = true,
                            forceBypass = false,
                            selectedMedia = mediaInfo
                        )
                    )
                    LogCollector.recordEvent(
                        "Media",
                        "Imported ${mediaInfo.displayName} (${mediaInfo.width}x${mediaInfo.height}, " +
                            "${mediaInfo.fps.toInt()}fps, audio=${mediaInfo.hasAudioTrack}, codec=${mediaInfo.videoCodec.ifBlank { "unknown" }})"
                    )
                    var stageMsg = "Persisted ${mediaInfo.displayName}"
                    if (_uiState.value.rootEnv.rootGranted) {
                        RootHookController.stageMediaAndSyncConfig(updated).onSuccess { staged ->
                            stageMsg = "Staged ${mediaInfo.displayName} to $staged"
                        }
                    }
                    _uiState.update {
                        it.copy(
                            config = updated,
                            isImporting = false,
                            isPreviewPlaying = true,
                            feedbackMessage = stageMsg
                        )
                    }
                    refreshLogs()
                },
                onFailure = { error ->
                    LogCollector.recordEvent("Media", "Import failed: ${error.message}")
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            feedbackMessage = "Import failed: ${error.message ?: "Unable to read URI"}"
                        )
                    }
                    refreshLogs()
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
            LogCollector.recordEvent("Media", "Cleared persisted virtual media")
            _uiState.update {
                it.copy(
                    config = updated,
                    feedbackMessage = "Cleared persisted virtual camera media"
                )
            }
            refreshLogs()
        }
    }

    fun setEnabled(enabled: Boolean) {
        updateConfigAndSync(syncRoot = true) {
            copy(
                enabled = enabled,
                forceBypass = if (enabled) false else forceBypass
            )
        }
        LogCollector.recordEvent("Control", "Root Virtual Camera ${if (enabled) "ENABLED" else "STANDBY"}")
    }

    fun toggleQuickBypass() {
        val current = _uiState.value.config
        val nextBypass = !current.forceBypass
        updateConfigAndSync(syncRoot = true) { copy(forceBypass = nextBypass) }
        LogCollector.recordEvent("Control", if (nextBypass) "Bypass ON (Original Camera)" else "Bypass OFF (Virtual Feed)")
        _uiState.update {
            it.copy(
                feedbackMessage = if (nextBypass) {
                    "Bypass active: root daemon paused virtual output"
                } else {
                    "Bypass released: root virtual feed resumed"
                }
            )
        }
    }

    fun setAudioEnabled(enabled: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(audioEnabled = enabled) }
        LogCollector.recordEvent("Audio", "Video Audio -> ${if (enabled) "ON" else "OFF"}")
    }

    fun setMicEnabled(enabled: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(micEnabled = enabled) }
        LogCollector.recordEvent("Audio", "Main Mic -> ${if (enabled) "ON" else "MUTED"}")
    }

    fun setLoopVideo(loop: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(loopVideo = loop) }
    }

    fun setMirrorHorizontal(mirror: Boolean) {
        updateConfigAndSync(syncRoot = true) { copy(mirrorHorizontal = mirror) }
    }

    fun cycleRotation() {
        val current = _uiState.value.config.rotationDegrees
        val next = (current + 90) % 360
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
        LogCollector.recordEvent("Presets", "Auto-apply per-app presets -> $autoApply")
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
        LogCollector.recordEvent(
            "Presets",
            "Saved preset for $packageName (vcam=${preset.virtualModeEnabled}, vidAudio=${preset.audioEnabled}, mic=${preset.micEnabled}, rot=${preset.rotationDegrees}°)"
        )
        _uiState.update { it.copy(feedbackMessage = "Saved current settings as preset for $packageName") }
    }

    fun applyPreset(packageName: String) {
        val preset = _uiState.value.config.appPresets[packageName] ?: return
        updateConfigAndSync(syncRoot = true) {
            copy(
                enabled = true,
                forceBypass = !preset.virtualModeEnabled,
                audioEnabled = preset.audioEnabled,
                micEnabled = preset.micEnabled,
                loopVideo = preset.loopVideo,
                mirrorHorizontal = preset.mirrorHorizontal,
                rotationDegrees = preset.rotationDegrees
            )
        }
        LogCollector.recordEvent("Presets", "Applied preset for $packageName")
        _uiState.update { it.copy(feedbackMessage = "Applied preset for $packageName") }
    }

    fun deletePreset(packageName: String) {
        updateConfigAndSync(syncRoot = true) {
            copy(appPresets = appPresets - packageName)
        }
        LogCollector.recordEvent("Presets", "Removed preset for $packageName")
        _uiState.update { it.copy(feedbackMessage = "Reset preset for $packageName") }
    }

    fun toggleTargetApp(packageName: String) {
        updateConfigAndSync(syncRoot = true) {
            copy(
                targetApps = targetApps.map { scope ->
                    if (scope.packageName == packageName) {
                        scope.copy(isEnabled = !scope.isEnabled)
                    } else {
                        scope
                    }
                }
            )
        }
    }

    fun addCustomTargetApp(rawPackage: String) {
        val pkg = rawPackage.trim()
        val validRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        if (!validRegex.matches(pkg)) {
            _uiState.update {
                it.copy(feedbackMessage = "Enter a valid package ID (e.g. com.example.cam)")
            }
            return
        }
        val current = _uiState.value.config
        if (current.targetApps.any { it.packageName == pkg }) {
            _uiState.update {
                it.copy(feedbackMessage = "$pkg is already in target apps")
            }
            return
        }
        val newScope = TargetAppScope(
            packageName = pkg,
            displayName = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
            category = "Custom",
            isEnabled = true,
            isBuiltIn = false
        )
        updateConfigAndSync(syncRoot = true) { copy(targetApps = targetApps + newScope) }
        LogCollector.recordEvent("Targets", "Added custom target $pkg")
        _uiState.update { it.copy(feedbackMessage = "Added $pkg to root target apps") }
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
                    logs = result.getOrElse { listOf("Log collection error: ${it.message}") }
                )
            }
        }
    }

    fun clearLogs() {
        LogCollector.clearInternalEvents()
        _uiState.update {
            it.copy(
                logs = listOf("=== VirtualCam App Events ===", "(Cleared)"),
                feedbackMessage = "Cleared diagnostic log buffer"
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
