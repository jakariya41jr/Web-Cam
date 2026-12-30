package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.RootEnvironmentInfo
import com.example.model.VirtualCamConstants
import com.example.ui.VirtualCamUiState

@Composable
fun NotesScreen(
    state: VirtualCamUiState,
    onProbeRoot: () -> Unit,
    onRestartCameraServer: () -> Unit,
    onInstallMagiskModule: () -> Unit,
    onRemoveMagiskModule: () -> Unit,
    onUpdateV4l2Node: (String) -> Unit,
    onToggleUseRootLogs: (Boolean) -> Unit,
    onRefreshLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onLogsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = state.config
    val rootEnv = state.rootEnv
    val scrollState = rememberScrollState()
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            RootEnvironmentCard(
                rootEnv = rootEnv,
                v4l2NodePath = config.v4l2DevicePath,
                isProbing = state.isProbingRoot,
                isRootBusy = state.isRootActionBusy,
                onProbeRoot = onProbeRoot,
                onRestartCameraServer = onRestartCameraServer,
                onUpdateV4l2Node = onUpdateV4l2Node
            )

            MagiskModuleCard(
                rootEnv = rootEnv,
                isRootBusy = state.isRootActionBusy,
                onInstallModule = onInstallMagiskModule,
                onRemoveModule = onRemoveMagiskModule
            )

            LogCollectorCard(
                logs = state.logs,
                isCollecting = state.isCollectingLogs,
                useRootLogs = state.useRootLogs,
                onToggleUseRootLogs = onToggleUseRootLogs,
                onRefreshLogs = onRefreshLogs,
                onClearLogs = onClearLogs,
                onCopyLogs = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("VirtualCam Root Logs", state.logs.joinToString("\n"))
                    )
                    onLogsCopied()
                }
            )

            NoteCard(
                icon = Icons.Default.CameraAlt,
                title = "Direct Root V4L2 & Media Staging Architecture",
                tag = "No LSPosed",
                body = "• Completely removed Xposed/LSPosed API dependencies, xposed_init, and XSharedPreferences.\n" +
                    "• Active media is copied to ${VirtualCamConstants.ROOT_WORK_DIR}/active_media.* with chmod 644 and SELinux labeling.\n" +
                    "• Runtime settings and per-app presets sync atomically to config.env and presets.conf.\n" +
                    "• When a kernel v4l2loopback node (/dev/video*) and ffmpeg binary are present, the root daemon feeds real transformed YUV420p frames directly into the camera node."
            )

            NoteCard(
                icon = Icons.Default.GraphicEq,
                title = "Root Audio Loopback (snd-aloop / ALSA)",
                tag = "Audio Pipeline",
                body = "In V4L2+ALSA mode, the root daemon monitors Video Audio & Main Mic flags and pipes decoded 48kHz mono s16le PCM to the configured /dev/snd/pcm* loopback device when ffmpeg and a kernel snd-aloop node exist."
            )

            NoteCard(
                icon = Icons.Default.FolderSpecial,
                title = "Scoped Storage & Persistent Module Paths",
                tag = "Android 11–15+",
                body = "Files are picked via Photo Picker / SAF (no broad storage permissions) and staged via root (`su -mm`) into ${VirtualCamConstants.ROOT_WORK_DIR}. Persistent boot scripts install cleanly under ${VirtualCamConstants.MAGISK_MODULE_DIR}."
            )

            NoteCard(
                icon = Icons.Default.Security,
                title = "Important Kernel Requirement Note",
                tag = "Honest Scope",
                body = "Without LSPosed/Zygisk hooking into target app memory, Android apps only consume virtual camera or virtual mic streams directly from a kernel/HAL device node (e.g., v4l2loopback / snd-aloop or a custom Camera HAL). Use the Root Probes card above to verify which nodes and binaries your kernel currently exposes."
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootEnvironmentCard(
    rootEnv: RootEnvironmentInfo,
    v4l2NodePath: String,
    isProbing: Boolean,
    isRootBusy: Boolean,
    onProbeRoot: () -> Unit,
    onRestartCameraServer: () -> Unit,
    onUpdateV4l2Node: (String) -> Unit
) {
    var nodeDraft by remember(v4l2NodePath) { mutableStateOf(v4l2NodePath) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("root_environment_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = if (rootEnv.rootGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                    )
                    Column {
                        Text(
                            text = "Root Environment & Kernel Probes",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (rootEnv.rootGranted) {
                                "${rootEnv.rootManager} ${rootEnv.rootVersion}".trim() + " • ${rootEnv.uidLine}"
                            } else {
                                rootEnv.lastError ?: "Root access not detected"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (isProbing) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProbePill("SELINUX: ${rootEnv.selinuxMode}", rootEnv.rootGranted)
                ProbePill(
                    if (rootEnv.daemonRunning) "DAEMON: PID ${rootEnv.daemonPid}" else "DAEMON: STOPPED",
                    rootEnv.daemonRunning
                )
                ProbePill(if (rootEnv.ffmpegAvailable) "FFMPEG: FOUND" else "FFMPEG: MISSING", rootEnv.ffmpegAvailable)
                ProbePill(if (rootEnv.tinyplayAvailable) "TINYPLAY: FOUND" else "TINYPLAY: MISSING", rootEnv.tinyplayAvailable)
                ProbePill("V4L2: ${rootEnv.v4l2Nodes.size} node(s)", rootEnv.hasV4l2Loopback)
                ProbePill("ALSA: ${rootEnv.alsaCaptureNodes.size} node(s)", rootEnv.hasAlsaLoopback)
            }

            if (rootEnv.v4l2Nodes.isNotEmpty()) {
                Text(
                    text = "Detected video nodes: ${rootEnv.v4l2Nodes.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = nodeDraft,
                    onValueChange = { nodeDraft = it },
                    label = { Text("V4L2 Loopback Node") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("v4l2_node_input")
                )
                FilledTonalButton(
                    onClick = { onUpdateV4l2Node(nodeDraft) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("save_v4l2_node_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Save")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onProbeRoot,
                    enabled = !isProbing,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("root_lab_probe_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Re-Probe")
                }

                OutlinedButton(
                    onClick = onRestartCameraServer,
                    enabled = rootEnv.rootGranted && !isRootBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("restart_cameraserver_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Restart Camera")
                }
            }
        }
    }
}

@Composable
private fun MagiskModuleCard(
    rootEnv: RootEnvironmentInfo,
    isRootBusy: Boolean,
    onInstallModule: () -> Unit,
    onRemoveModule: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("magisk_module_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Column {
                    Text(
                        text = "Persistent Boot Module (Magisk / KSU / APatch)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (rootEnv.magiskModuleInstalled) {
                            "Installed at ${VirtualCamConstants.MAGISK_MODULE_DIR}"
                        } else {
                            "Auto-starts vcam_root_daemon.sh at boot without LSPosed"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onInstallModule,
                    enabled = rootEnv.rootGranted && !isRootBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("install_boot_module_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(if (rootEnv.magiskModuleInstalled) "Reinstall Module" else "Install Boot Module")
                }

                if (rootEnv.magiskModuleInstalled) {
                    OutlinedButton(
                        onClick = onRemoveModule,
                        enabled = rootEnv.rootGranted && !isRootBusy,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("remove_boot_module_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogCollectorCard(
    logs: List<String>,
    isCollecting: Boolean,
    useRootLogs: Boolean,
    onToggleUseRootLogs: (Boolean) -> Unit,
    onRefreshLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyLogs: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("log_collector_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Root Daemon & System Log Collector",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Async collector reading daemon logs + camera/audio logcat",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (isCollecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Include Root (su) Daemon & Logcat",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Reads ${VirtualCamConstants.ROOT_DAEMON_LOG_FILE} + filtered cameraserver/AudioFlinger/v4l2/ffmpeg lines",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = useRootLogs,
                    onCheckedChange = onToggleUseRootLogs,
                    modifier = Modifier.testTag("root_logs_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onRefreshLogs,
                    enabled = !isCollecting,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("refresh_logs_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Refresh")
                }

                OutlinedButton(
                    onClick = onCopyLogs,
                    enabled = logs.isNotEmpty(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("copy_logs_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Copy")
                }

                TextButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("clear_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 240.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF070B12))
                    .padding(10.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (logs.isEmpty()) "(No logs collected yet)" else logs.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = Color(0xFFCBD5E1)
                )
            }
        }
    }
}

@Composable
private fun ProbePill(label: String, ok: Boolean) {
    val tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun NoteCard(
    icon: ImageVector,
    title: String,
    tag: String,
    body: String
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
