package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.MediaKind
import com.example.model.RootInjectionMethod
import com.example.model.SelectedMediaInfo
import com.example.ui.VirtualCamUiState
import com.example.ui.theme.AmberBypass
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonViolet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
    onSetResolution: (Int, Int) -> Unit,
    onSetFps: (Int) -> Unit,
    onTogglePreviewPlaying: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onSelectInjectionMethod: (RootInjectionMethod) -> Unit,
    onStartRootDaemon: () -> Unit,
    onStopRootDaemon: () -> Unit,
    onOpenRootTab: () -> Unit
) {
    val cfg = state.config
    val env = state.rootEnv
    val isLive = cfg.isEffectivelyArmed
    val warnings = remember(cfg.selectedMedia) { cfg.selectedMedia.buildPreCheckWarnings() }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact Hook Readiness Banner (only when action needed)
            if (!env.isCameraHookReady && env.probed) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = AmberBypass.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AmberBypass.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenRootTab)
                            .testTag("root_warning_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = AmberBypass,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = when {
                                    !env.rootGranted -> "Root required"
                                    !env.hasV4l2Loopback -> "V4L2 driver missing"
                                    !env.ffmpegAvailable -> "ffmpeg missing"
                                    else -> "Check root setup"
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "FIX →",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = AmberBypass
                            )
                        }
                    }
                }
            }

            // Viewfinder Hero Card
            item {
                ViewfinderCard(
                    media = cfg.selectedMedia,
                    isLive = isLive,
                    isBypassed = cfg.forceBypass,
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

            // Primary Master Control Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val masterColors = when {
                        isLive -> ButtonDefaults.buttonColors(
                            containerColor = EmeraldSignal,
                            contentColor = Color(0xFF022C22)
                        )
                        else -> ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Button(
                        onClick = { onToggleEnabled(!cfg.enabled) },
                        colors = masterColors,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(56.dp)
                            .testTag("master_power_button")
                    ) {
                        Icon(
                            imageVector = if (isLive) Icons.Filled.CheckCircle else Icons.Filled.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = when {
                                isLive -> "LIVE ON"
                                cfg.enabled && !cfg.selectedMedia.hasMedia -> "PICK MEDIA"
                                else -> "START CAM"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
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
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = if (cfg.forceBypass) "REAL" else "BYPASS",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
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

            // Media Warnings (compact chips only)
            item {
                AnimatedVisibility(visible = warnings.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        warnings.take(2).forEach { w ->
                            val tint = if (w.isSevere) MaterialTheme.colorScheme.error else AmberBypass
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tint.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = w.title,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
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
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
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
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(24, 30, 60).forEach { fps ->
                                FilterChip(
                                    selected = cfg.targetFps == fps,
                                    onClick = { onSetFps(fps) },
                                    label = {
                                        Text(
                                            "$fps FPS",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("fps_chip_$fps")
                                )
                            }
                        }
                    }
                }
            }

            // Root Daemon & Engine Mode Card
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(if (env.daemonRunning) EmeraldSignal else AmberBypass)
                                )
                                Text(
                                    text = if (env.daemonRunning) "Engine Running" else "Engine Stopped",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (env.daemonRunning) {
                                    OutlinedButton(
                                        onClick = onStopRootDaemon,
                                        enabled = !state.isRootActionBusy,
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("stop_daemon_button")
                                    ) {
                                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Stop")
                                    }
                                } else {
                                    Button(
                                        onClick = onStartRootDaemon,
                                        enabled = !state.isRootActionBusy && env.rootGranted,
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("start_daemon_button")
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Start")
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RootInjectionMethod.entries.forEach { method ->
                                FilterChip(
                                    selected = cfg.injectionMethod == method,
                                    onClick = { onSelectInjectionMethod(method) },
                                    label = {
                                        Text(
                                            method.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("method_chip_${method.wireValue}")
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
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                            Text(
                                text = if (state.canDrawOverlays) "Ready" else "Tap to allow",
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
private fun ViewfinderCard(
    media: SelectedMediaInfo,
    isLive: Boolean,
    isBypassed: Boolean,
    isPlaying: Boolean,
    isImporting: Boolean,
    mirrorHorizontal: Boolean,
    rotationDegrees: Int,
    loopVideo: Boolean,
    audioEnabled: Boolean,
    onTogglePreviewPlaying: () -> Unit,
    onClearMedia: () -> Unit
) {
    val borderBrush = when {
        isLive -> Brush.linearGradient(listOf(EmeraldSignal, NeonCyan))
        isBypassed -> Brush.linearGradient(listOf(AmberBypass, AmberBypass))
        else -> Brush.linearGradient(listOf(NeonPurple, NeonCyan))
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
                                    colors = listOf(
                                        NeonPurple.copy(alpha = 0.20f),
                                        Color(0xFF07060F)
                                    )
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
                                text = "Select a Video or Photo",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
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
                Surface(
                    shape = CircleShape,
                    color = Color(0xBB07060F)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val dotColor = when {
                            isLive -> EmeraldSignal
                            isBypassed -> AmberBypass
                            else -> NeonCyan
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = when {
                                isLive -> "LIVE"
                                isBypassed -> "REAL CAM"
                                media.hasMedia -> "READY"
                                else -> "IDLE"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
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

            // Bottom file badge
            if (media.hasMedia) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xBB07060F),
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
                        style = MaterialTheme.typography.labelSmall,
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
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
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
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.size(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
