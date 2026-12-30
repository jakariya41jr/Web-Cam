package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.CamEngineState
import com.example.model.MediaKind
import com.example.model.RootEnvironmentInfo
import com.example.model.SelectedMediaInfo
import com.example.ui.VirtualCamUiState
import com.example.ui.theme.AmberBypass
import com.example.ui.theme.CrimsonStop
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonViolet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    state: VirtualCamUiState,
    onPickVideo: () -> Unit,
    onPickPhoto: () -> Unit,
    onBrowseFiles: () -> Unit,
    onClearMedia: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleQuickBypass: () -> Unit,
    onToggleAudio: (Boolean) -> Unit,
    onToggleMic: (Boolean) -> Unit,
    onToggleLoop: (Boolean) -> Unit,
    onToggleMirror: (Boolean) -> Unit,
    onCycleRotation: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSetResolution: (Int, Int) -> Unit,
    onSetFps: (Int) -> Unit,
    onTogglePreviewPlaying: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onAutoSetup: () -> Unit,
    onInstallFfmpeg: () -> Unit,
    onToggleSetupGuide: (Boolean) -> Unit,
    onCopiedFeedback: (String) -> Unit
) {
    val cfg = state.config
    val env = state.rootEnv
    val engineState = cfg.resolveEngineState(env.isCameraHookReady, env.daemonRunning)
    val warnings = remember(cfg.selectedMedia) { cfg.selectedMedia.buildPreCheckWarnings() }

    if (state.showSetupGuide) {
        SetupGuideSheet(
            env = env,
            isBusy = state.isRootActionBusy,
            onDismiss = { onToggleSetupGuide(false) },
            onInstallFfmpeg = onInstallFfmpeg,
            onAutoSetup = onAutoSetup,
            onCopied = onCopiedFeedback
        )
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Viewfinder Hero Card
            item {
                ViewfinderCard(
                    media = cfg.selectedMedia,
                    engineState = engineState,
                    isPlaying = state.isPreviewPlaying,
                    isImporting = state.isImporting,
                    mirrorHorizontal = cfg.mirrorHorizontal,
                    rotationDegrees = cfg.rotationDegrees,
                    loopVideo = cfg.loopVideo,
                    audioEnabled = cfg.audioEnabled,
                    onTogglePreviewPlaying = onTogglePreviewPlaying,
                    onClearMedia = onClearMedia
                )
            }

            // One-Tap Auto Setup Card (shown only when kernel driver / ffmpeg / root missing)
            if (env.probed && !env.isCameraHookReady) {
                item {
                    OneTapSetupCard(
                        env = env,
                        busy = state.isRootActionBusy,
                        stepText = state.autoSetupStep,
                        onAutoSetup = onAutoSetup,
                        onOpenGuide = { onToggleSetupGuide(true) }
                    )
                }
            }

            // Primary Master Control Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val (btnBg, btnFg, btnLabel, btnIcon) = when (engineState) {
                        CamEngineState.LIVE_STREAMING -> Quad(
                            EmeraldSignal, Color(0xFF022C22), "LIVE ON", Icons.Filled.CheckCircle
                        )
                        CamEngineState.NEEDS_SETUP -> Quad(
                            NeonViolet, Color.White, "AUTO SETUP", Icons.Filled.AutoFixHigh
                        )
                        CamEngineState.READY -> Quad(
                            NeonCyan, Color(0xFF042029), "GO LIVE", Icons.Filled.PowerSettingsNew
                        )
                        CamEngineState.BYPASS_REAL -> Quad(
                            NeonCyan, Color(0xFF042029), "RESUME CAM", Icons.Filled.PlayArrow
                        )
                        CamEngineState.IDLE -> Quad(
                            NeonCyan, Color(0xFF042029), "PICK MEDIA", Icons.Filled.Videocam
                        )
                    }

                    Button(
                        onClick = {
                            when (engineState) {
                                CamEngineState.IDLE -> onPickVideo()
                                CamEngineState.NEEDS_SETUP -> onAutoSetup()
                                CamEngineState.LIVE_STREAMING -> onToggleEnabled(false)
                                else -> onToggleEnabled(true)
                            }
                        },
                        enabled = !state.isRootActionBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = btnBg,
                            contentColor = btnFg
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1.45f)
                            .height(56.dp)
                            .testTag("master_power_button")
                    ) {
                        if (state.isRootActionBusy && state.autoSetupStep != null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = btnFg
                            )
                        } else {
                            Icon(imageVector = btnIcon, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = if (state.isRootActionBusy && state.autoSetupStep != null) "SETTING UP..." else btnLabel,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp
                            )
                        )
                    }

                    OutlinedButton(
                        onClick = onToggleQuickBypass,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            1.dp,
                            if (cfg.forceBypass) AmberBypass else MaterialTheme.colorScheme.outline
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (cfg.forceBypass) AmberBypass.copy(alpha = 0.16f) else Color.Transparent,
                            contentColor = if (cfg.forceBypass) AmberBypass else MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("quick_bypass_button")
                    ) {
                        Icon(imageVector = Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = if (cfg.forceBypass) "REAL" else "BYPASS",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp
                            )
                        )
                    }
                }
            }

            // Media Picker Buttons
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PickerTile(
                        icon = Icons.Filled.Videocam,
                        label = stringResource(R.string.action_pick_video),
                        accent = NeonCyan,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_video_button"),
                        onClick = onPickVideo
                    )
                    PickerTile(
                        icon = Icons.Filled.Image,
                        label = stringResource(R.string.action_pick_photo),
                        accent = NeonViolet,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_photo_button"),
                        onClick = onPickPhoto
                    )
                    PickerTile(
                        icon = Icons.Filled.FolderOpen,
                        label = stringResource(R.string.action_pick_document),
                        accent = NeonPurple,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("browse_files_button"),
                        onClick = onBrowseFiles
                    )
                }
            }

            // Compact Media Warnings
            item {
                AnimatedVisibility(visible = warnings.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        warnings.take(2).forEach { w ->
                            val tint = if (w.isSevere) CrimsonStop else AmberBypass
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tint.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = w.title,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.2.sp
                                    ),
                                    color = tint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Quick Controls Grid
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Controls",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TogglePill(
                                label = if (cfg.audioEnabled) "Sound" else "Muted",
                                icon = if (cfg.audioEnabled) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                                selected = cfg.audioEnabled,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toggle_audio"),
                                onClick = { onToggleAudio(!cfg.audioEnabled) }
                            )
                            TogglePill(
                                label = if (cfg.micEnabled) "Mic ON" else "Mic OFF",
                                icon = if (cfg.micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                                selected = cfg.micEnabled,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toggle_mic"),
                                onClick = { onToggleMic(!cfg.micEnabled) }
                            )
                            TogglePill(
                                label = "Loop",
                                icon = Icons.Filled.Loop,
                                selected = cfg.loopVideo,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toggle_loop"),
                                onClick = { onToggleLoop(!cfg.loopVideo) }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TogglePill(
                                label = "Mirror",
                                icon = Icons.Filled.Flip,
                                selected = cfg.mirrorHorizontal,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toggle_mirror"),
                                onClick = { onToggleMirror(!cfg.mirrorHorizontal) }
                            )
                            TogglePill(
                                label = "${cfg.rotationDegrees}°",
                                icon = Icons.Filled.RotateRight,
                                selected = cfg.rotationDegrees != 0,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cycle_rotation"),
                                onClick = onCycleRotation
                            )
                            val speedLabel = if (cfg.playbackSpeed == 1.0f) "1x" else "${cfg.playbackSpeed}x"
                            TogglePill(
                                label = speedLabel,
                                icon = Icons.Filled.Speed,
                                selected = cfg.playbackSpeed != 1.0f,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cycle_speed"),
                                onClick = onCycleSpeed
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TogglePill(
                                label = if (cfg.targetHeight >= 1080) "1080p" else "720p",
                                icon = Icons.Filled.Videocam,
                                selected = cfg.targetHeight >= 1080,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toggle_resolution"),
                                onClick = {
                                    if (cfg.targetHeight >= 1080) onSetResolution(1280, 720)
                                    else onSetResolution(1920, 1080)
                                }
                            )
                            listOf(24, 30, 60).forEach { fps ->
                                FilterChip(
                                    selected = cfg.targetFps == fps,
                                    onClick = { onSetFps(fps) },
                                    label = {
                                        Text(
                                            "$fps",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(0.75f)
                                        .height(48.dp)
                                        .testTag("fps_chip_$fps")
                                )
                            }
                        }
                    }
                }
            }

            // Floating Quick-Switch Overlay Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PictureInPictureAlt,
                            contentDescription = null,
                            tint = NeonCyan
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Floating Button",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.2.sp
                                )
                            )
                            Text(
                                text = if (!state.canDrawOverlays) "Tap to allow"
                                else if (env.isCameraHookReady) "Quick live switch"
                                else "Shows SETUP until ready",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!state.canDrawOverlays) {
                            OutlinedButton(
                                onClick = onRequestOverlayPermission,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("request_overlay_button")
                            ) {
                                Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Allow")
                            }
                        } else {
                            Switch(
                                checked = cfg.overlayRunning,
                                onCheckedChange = onToggleFloatingOverlay,
                                modifier = Modifier.testTag("overlay_switch")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OneTapSetupCard(
    env: RootEnvironmentInfo,
    busy: Boolean,
    stepText: String?,
    onAutoSetup: () -> Unit,
    onOpenGuide: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CrimsonStop.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, CrimsonStop.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("one_tap_setup_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusDotPill("Root", env.rootGranted, Modifier.weight(1f))
                StatusDotPill("Driver", env.hasV4l2Loopback, Modifier.weight(1f))
                StatusDotPill("ffmpeg", env.ffmpegAvailable, Modifier.weight(1f))
            }

            if (stepText != null) {
                Text(
                    text = stepText,
                    style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.2.sp),
                    color = NeonCyan
                )
            } else {
                Text(
                    text = when {
                        !env.rootGranted -> "Grant root permission to start."
                        env.onlyCodecNodesDetected && !env.ffmpegAvailable -> "This phone needs v4l2loopback + ffmpeg."
                        !env.hasV4l2Loopback -> "Virtual camera driver (v4l2loopback) missing."
                        else -> "Install ffmpeg to stream video."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.2.sp),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onAutoSetup,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonViolet,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("auto_setup_button")
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.size(6.dp))
                    Text("Auto Setup", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                }
                OutlinedButton(
                    onClick = onOpenGuide,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("fix_guide_button")
                ) {
                    Icon(Icons.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Fix Guide")
                }
            }
        }
    }
}

@Composable
private fun StatusDotPill(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    val tint = if (ok) EmeraldSignal else CrimsonStop
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.2.sp
                ),
                color = tint
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupGuideSheet(
    env: RootEnvironmentInfo,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onInstallFfmpeg: () -> Unit,
    onAutoSetup: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val ffmpegCmd = "pkg update -y && pkg install -y ffmpeg && su -c 'ln -sf /data/data/com.termux/files/usr/bin/ffmpeg /data/local/tmp/ffmpeg'"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Easy Fix Guide",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )

            // Device info chip
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                val infoLine = buildString {
                    append(env.rootManager)
                    if (env.chipVendor.isNotBlank()) append("  •  ${env.chipVendor}")
                    if (env.kernelVersion.isNotBlank()) append("\nKernel: ${env.kernelVersion}")
                }
                Text(
                    text = infoLine,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }

            if (!env.ffmpegAvailable) {
                Text(
                    text = "1. Install ffmpeg",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = NeonCyan)
                )
                if (env.termuxInstalled) {
                    Button(
                        onClick = onInstallFfmpeg,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("1-Tap Install ffmpeg (Termux)")
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF07060F),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = ffmpegCmd,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("ffmpeg cmd", ffmpegCmd))
                                    onCopied("Command copied")
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy", tint = NeonCyan)
                            }
                        }
                    }
                }
            }

            if (!env.hasV4l2Loopback) {
                Text(
                    text = "2. Virtual Camera Driver (v4l2loopback.ko)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = AmberBypass)
                )
                Text(
                    text = if (env.onlyCodecNodesDetected) {
                        "This phone (${env.chipVendor.ifBlank { "stock kernel" }}) only exposes codec video nodes — apps like OmeTV/WhatsApp use Camera2 directly. Place a matching v4l2loopback.ko in /data/local/tmp/ and tap Auto Setup."
                    } else {
                        "Copy a kernel-matched v4l2loopback.ko to /data/local/tmp/ and tap Auto Setup."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = {
                    onDismiss()
                    onAutoSetup()
                },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Re-run Auto Setup")
            }
        }
    }
}

@Composable
private fun ViewfinderCard(
    media: SelectedMediaInfo,
    engineState: CamEngineState,
    isPlaying: Boolean,
    isImporting: Boolean,
    mirrorHorizontal: Boolean,
    rotationDegrees: Int,
    loopVideo: Boolean,
    audioEnabled: Boolean,
    onTogglePreviewPlaying: () -> Unit,
    onClearMedia: () -> Unit
) {
    val borderBrush = when (engineState) {
        CamEngineState.LIVE_STREAMING -> Brush.linearGradient(listOf(EmeraldSignal, NeonCyan))
        CamEngineState.NEEDS_SETUP -> Brush.linearGradient(listOf(CrimsonStop, NeonPurple))
        CamEngineState.BYPASS_REAL -> Brush.linearGradient(listOf(AmberBypass, AmberBypass))
        else -> Brush.linearGradient(listOf(NeonPurple, NeonCyan))
    }

    val (dotColor, badgeText) = when (engineState) {
        CamEngineState.LIVE_STREAMING -> EmeraldSignal to "LIVE"
        CamEngineState.NEEDS_SETUP -> CrimsonStop to "SETUP"
        CamEngineState.BYPASS_REAL -> AmberBypass to "REAL CAM"
        CamEngineState.READY -> NeonCyan to "READY"
        CamEngineState.IDLE -> NeonCyan to "IDLE"
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF0A0817),
        border = BorderStroke(1.5.dp, borderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                isImporting -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = NeonCyan)
                    }
                }
                !media.hasMedia -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(NeonPurple.copy(alpha = 0.22f), Color(0xFF07060F))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.jrs_vcam_logo),
                                contentDescription = stringResource(R.string.app_name),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(92.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, borderBrush, CircleShape)
                            )
                            Text(
                                text = "Pick a Video or Photo",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.2.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                media.kind == MediaKind.IMAGE -> {
                    ImagePreview(
                        path = media.localFilePath,
                        mirrorHorizontal = mirrorHorizontal,
                        rotationDegrees = rotationDegrees
                    )
                }
                else -> {
                    VideoPreview(
                        path = media.localFilePath,
                        isPlaying = isPlaying,
                        loopVideo = loopVideo,
                        audioEnabled = audioEnabled,
                        mirrorHorizontal = mirrorHorizontal,
                        rotationDegrees = rotationDegrees
                    )
                }
            }

            // Top status badge + clear button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(shape = CircleShape, color = Color(0xCC07060F)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.4.sp
                            ),
                            color = Color.White
                        )
                    }
                }

                if (media.hasMedia) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (media.kind == MediaKind.VIDEO) {
                            IconButton(
                                onClick = onTogglePreviewPlaying,
                                modifier = Modifier
                                    .background(Color(0xAA07060F), CircleShape)
                                    .testTag("preview_play_pause_button")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White
                                )
                            }
                        }
                        IconButton(
                            onClick = onClearMedia,
                            modifier = Modifier
                                .background(Color(0xAA07060F), CircleShape)
                                .testTag("clear_media_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.action_clear_media),
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            if (media.hasMedia) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xCC07060F),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                ) {
                    val meta = buildString {
                        append(media.displayName.ifBlank { media.kind.wireValue })
                        if (media.width > 0 && media.height > 0) append("  •  ${media.width}×${media.height}")
                        if (media.fps >= 1f) append("  •  ${media.fps.toInt()}fps")
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ImagePreview(path: String, mirrorHorizontal: Boolean, rotationDegrees: Int) {
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    bitmap?.let { bmp ->
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Virtual photo preview",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = if (mirrorHorizontal) -1f else 1f
                    rotationZ = rotationDegrees.toFloat()
                }
        )
    }
}

@Composable
private fun VideoPreview(
    path: String,
    isPlaying: Boolean,
    loopVideo: Boolean,
    audioEnabled: Boolean,
    mirrorHorizontal: Boolean,
    rotationDegrees: Int
) {
    var fallbackThumb by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path) {
        fallbackThumb = withContext(Dispatchers.IO) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(path)
                mmr.getFrameAtTime(0)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { mmr.release() }
            }
        }
    }

    val fileExists = remember(path) { File(path).exists() }
    if (!fileExists) {
        fallbackThumb?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = "Video preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    AndroidView(
        factory = { context ->
            VideoView(context).apply {
                val controller = MediaController(context)
                controller.visibility = android.view.View.GONE
                setVideoPath(path)
                setOnPreparedListener { mp ->
                    mp.isLooping = loopVideo
                    val vol = if (audioEnabled) 1f else 0f
                    mp.setVolume(vol, vol)
                    if (isPlaying) start() else pause()
                }
                setOnErrorListener { _, _, _ -> true }
                videoViewRef = this
            }
        },
        update = { vv ->
            if (isPlaying && !vv.isPlaying) {
                runCatching { vv.start() }
            } else if (!isPlaying && vv.isPlaying) {
                runCatching { vv.pause() }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = if (mirrorHorizontal) -1f else 1f
                rotationZ = rotationDegrees.toFloat()
            }
    )

    DisposableEffect(path) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }
}

@Composable
private fun PickerTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .height(64.dp)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.2.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TogglePill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val border = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .height(48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp
                ),
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
