package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.HealthFixAction
import com.example.model.HealthStatus
import com.example.model.HookHealthCheck
import com.example.ui.VirtualCamUiState
import com.example.ui.theme.AmberBypass
import com.example.ui.theme.CrimsonStop
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.NeonCyan

@Composable
fun NotesScreen(
    state: VirtualCamUiState,
    onProbeRoot: () -> Unit,
    onRunFix: (HealthFixAction) -> Unit,
    onLoadV4l2: () -> Unit,
    onApplySelinux: () -> Unit,
    onGrantSetup: () -> Unit,
    onRestartCameraServer: () -> Unit,
    onInstallMagiskModule: () -> Unit,
    onRemoveMagiskModule: () -> Unit,
    onUpdateV4l2Node: (String) -> Unit,
    onToggleUseRootLogs: (Boolean) -> Unit,
    onRefreshLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onLogsCopied: () -> Unit
) {
    val context = LocalContext.current
    val env = state.rootEnv

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 6-Point Root Hook Readiness Check
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Hook Check",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            IconButton(
                                onClick = onProbeRoot,
                                enabled = !state.isProbingRoot,
                                modifier = Modifier.testTag("probe_root_button")
                            ) {
                                if (state.isProbingRoot) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Re-check root")
                                }
                            }
                        }

                        state.healthChecks.forEach { check ->
                            HealthCheckRow(
                                check = check,
                                busy = state.isRootActionBusy,
                                onFix = { onRunFix(check.fixAction) }
                            )
                        }
                    }
                }
            }

            // V4L2 Camera Nodes Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                Icon(Icons.Filled.Videocam, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Camera Nodes",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                            Text(
                                text = "HAL: ${env.cameraServiceCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (env.v4l2NodeDetails.isEmpty()) {
                            Text(
                                text = "No /dev/video* nodes detected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            env.v4l2NodeDetails.forEach { node ->
                                val selected = state.config.v4l2DevicePath == node.path
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            node.isLoopback -> EmeraldSignal.copy(alpha = 0.7f)
                                            selected -> NeonCyan.copy(alpha = 0.6f)
                                            else -> MaterialTheme.colorScheme.outline
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onUpdateV4l2Node(node.path) }
                                        .testTag("v4l2_node_${node.path.substringAfterLast('/')}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = node.path,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            )
                                            Text(
                                                text = node.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = if (node.isLoopback) EmeraldSignal.copy(alpha = 0.2f) else AmberBypass.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = if (node.isLoopback) "VIRTUAL" else "REAL",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = if (node.isLoopback) EmeraldSignal else AmberBypass,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onLoadV4l2,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("load_v4l2_button")
                            ) {
                                Text("Load V4L2")
                            }
                            OutlinedButton(
                                onClick = onApplySelinux,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("apply_selinux_button")
                            ) {
                                Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("SELinux")
                            }
                        }
                    }
                }
            }

            // Quick Root Tools Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Root Tools",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onGrantSetup,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("grant_setup_button")
                            ) {
                                Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Permissions")
                            }
                            OutlinedButton(
                                onClick = onRestartCameraServer,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("restart_cameraserver_button")
                            ) {
                                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Reset HAL")
                            }
                        }

                        if (env.magiskModuleInstalled) {
                            OutlinedButton(
                                onClick = onRemoveMagiskModule,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonStop),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("remove_magisk_module_button")
                            ) {
                                Icon(Icons.Filled.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Remove Boot Module")
                            }
                        } else {
                            Button(
                                onClick = onInstallMagiskModule,
                                enabled = env.rootGranted && !state.isRootActionBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("install_magisk_module_button")
                            ) {
                                Icon(Icons.Filled.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Install Boot Module")
                            }
                        }
                    }
                }
            }

            // Compact Log Console
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Logs",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                            Row {
                                FilterChip(
                                    selected = state.useRootLogs,
                                    onClick = { onToggleUseRootLogs(!state.useRootLogs) },
                                    label = { Text(if (state.useRootLogs) "Root" else "App") },
                                    modifier = Modifier.height(48.dp)
                                )
                                IconButton(
                                    onClick = onRefreshLogs,
                                    modifier = Modifier.testTag("refresh_logs_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh logs")
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("JRS V CAM Logs", state.logs.joinToString("\n")))
                                        onLogsCopied()
                                    },
                                    modifier = Modifier.testTag("copy_logs_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy logs")
                                }
                                IconButton(
                                    onClick = onClearLogs,
                                    modifier = Modifier.testTag("clear_logs_button")
                                ) {
                                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear logs")
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF07060F),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                state.logs.take(40).forEach { line ->
                                    Text(
                                        text = line,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        color = when {
                                            line.startsWith("===") -> NeonCyan
                                            line.contains("ERROR", true) || line.contains("SAFEGUARD", true) -> CrimsonStop
                                            line.contains("Live stream", true) -> EmeraldSignal
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthCheckRow(
    check: HookHealthCheck,
    busy: Boolean,
    onFix: () -> Unit
) {
    val (icon, tint) = when (check.status) {
        HealthStatus.PASS -> Icons.Filled.CheckCircle to EmeraldSignal
        HealthStatus.WARN -> Icons.Filled.Warning to AmberBypass
        HealthStatus.FAIL -> Icons.Filled.Error to CrimsonStop
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(imageVector = icon, contentDescription = check.status.name, tint = tint, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = check.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = check.detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (check.fixLabel != null && check.fixAction != HealthFixAction.NONE) {
            OutlinedButton(
                onClick = onFix,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("fix_${check.id}")
            ) {
                Text(check.fixLabel, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}
