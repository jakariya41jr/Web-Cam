package com.example.root

import com.example.diagnostics.LogCollector
import com.example.model.RootEnvironmentInfo
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import java.io.File

/**
 * Direct root-level controller replacing all LSPosed / Xposed framework hooks.
 * Manages:
 * - Root & manager probing (Magisk / KernelSU / APatch)
 * - Kernel capability probes (/dev/video nodes, /dev/snd/pcm nodes, SELinux, ffmpeg, tinyplay)
 * - Atomic media staging and config.env / presets.conf deployment
 * - Root background daemon lifecycle (start / stop / restart / status)
 * - One-tap root permissions (SYSTEM_ALERT_WINDOW, POST_NOTIFICATIONS, battery whitelist)
 * - Optional Magisk/KernelSU/APatch persistent boot module installation
 */
object RootHookController {

    suspend fun probeEnvironment(): RootEnvironmentInfo {
        val idRes = RootShellExecutor.runSu("id", timeoutMs = 4_000L)
        val granted = idRes.isSuccess && idRes.stdout.contains("uid=0")
        if (!granted) {
            val errMsg = idRes.combinedOutput.ifBlank { "su binary unavailable or root denied" }
            return RootEnvironmentInfo(
                probed = true,
                rootGranted = false,
                rootManager = "No Root",
                uidLine = idRes.stdout.ifBlank { "unprivileged" },
                lastProbeAtMs = System.currentTimeMillis(),
                lastError = errMsg
            )
        }

        val probeCmd = """
echo "SELINUX=$(getenforce 2>/dev/null || echo Unknown)"
if [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then
    echo "MGR=KernelSU"
    echo "VER=$(ksud --version 2>/dev/null || cat /data/adb/ksu/version 2>/dev/null || echo '')"
elif [ -d /data/adb/ap ] || command -v apd >/dev/null 2>&1; then
    echo "MGR=APatch"
    echo "VER=$(apd --version 2>/dev/null || echo '')"
elif command -v magisk >/dev/null 2>&1 || [ -d /data/adb/magisk ]; then
    echo "MGR=Magisk"
    echo "VER=$(magisk -v 2>/dev/null || echo '')"
else
    echo "MGR=Generic su"
    echo "VER="
fi
if [ -f ${VirtualCamConstants.ROOT_DAEMON_PID_FILE} ]; then
    dpid=$(cat ${VirtualCamConstants.ROOT_DAEMON_PID_FILE} 2>/dev/null)
    if [ -n "${'$'}dpid" ] && kill -0 "${'$'}dpid" 2>/dev/null; then
        echo "DAEMON_PID=${'$'}dpid"
    else
        echo "DAEMON_PID="
    fi
else
    echo "DAEMON_PID="
fi
if command -v ffmpeg >/dev/null 2>&1 || [ -x /data/data/com.termux/files/usr/bin/ffmpeg ]; then
    echo "FFMPEG=1"
else
    echo "FFMPEG=0"
fi
if command -v tinyplay >/dev/null 2>&1; then
    echo "TINYPLAY=1"
else
    echo "TINYPLAY=0"
fi
if [ -d ${VirtualCamConstants.MAGISK_MODULE_DIR} ]; then
    echo "MOD=1"
else
    echo "MOD=0"
fi
echo "V4L2=$(ls /dev/video* 2>/dev/null | tr '\n' ',' | sed 's/,$//')"
echo "ALSA=$(ls /dev/snd/pcm* 2>/dev/null | tr '\n' ',' | sed 's/,$//')"
echo "STAGED=$(ls ${VirtualCamConstants.ROOT_WORK_DIR}/${VirtualCamConstants.ROOT_STAGED_MEDIA_PREFIX}* 2>/dev/null | head -n1)"
""".trimIndent()

        val probeRes = RootShellExecutor.runSu(probeCmd, timeoutMs = 6_000L)
        val kv = mutableMapOf<String, String>()
        probeRes.stdout.lines().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                kv[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }

        val pid = kv["DAEMON_PID"]?.toIntOrNull()
        val v4l2Nodes = kv["V4L2"].orEmpty().split(',').filter { it.startsWith("/dev/video") }
        val alsaNodes = kv["ALSA"].orEmpty().split(',').filter { it.startsWith("/dev/snd/pcm") }

        return RootEnvironmentInfo(
            probed = true,
            rootGranted = true,
            rootManager = kv["MGR"].orEmpty().ifBlank { "Root (su)" },
            rootVersion = kv["VER"].orEmpty(),
            uidLine = idRes.stdout,
            selinuxMode = kv["SELINUX"].orEmpty().ifBlank { "Unknown" },
            daemonRunning = pid != null,
            daemonPid = pid,
            ffmpegAvailable = kv["FFMPEG"] == "1",
            tinyplayAvailable = kv["TINYPLAY"] == "1",
            v4l2Nodes = v4l2Nodes,
            alsaCaptureNodes = alsaNodes,
            magiskModuleInstalled = kv["MOD"] == "1",
            activeStagedPath = kv["STAGED"].orEmpty(),
            lastProbeAtMs = System.currentTimeMillis(),
            lastError = if (probeRes.isSuccess) null else probeRes.stderr.ifBlank { null }
        )
    }

    suspend fun stageMediaAndSyncConfig(config: VirtualCamConfig): Result<String> {
        val workDir = VirtualCamConstants.ROOT_WORK_DIR
        val srcPath = config.selectedMedia.localFilePath
        var stagedPath = ""

        val stageCmd = buildString {
            appendLine("mkdir -p ${RootShellExecutor.shellQuote(workDir)}")
            appendLine("chmod 755 ${RootShellExecutor.shellQuote(workDir)}")
            if (config.selectedMedia.hasMedia && srcPath.isNotBlank() && File(srcPath).exists()) {
                val ext = srcPath.substringAfterLast('.', if (config.selectedMedia.kind.wireValue == "video") "mp4" else "jpg")
                stagedPath = "$workDir/${VirtualCamConstants.ROOT_STAGED_MEDIA_PREFIX}$ext"
                appendLine("rm -f ${RootShellExecutor.shellQuote(workDir)}/${VirtualCamConstants.ROOT_STAGED_MEDIA_PREFIX}*")
                appendLine("cp -f ${RootShellExecutor.shellQuote(srcPath)} ${RootShellExecutor.shellQuote(stagedPath)}")
                appendLine("chmod 644 ${RootShellExecutor.shellQuote(stagedPath)}")
                appendLine("chcon u:object_r:shell_data_file:s0 ${RootShellExecutor.shellQuote(stagedPath)} 2>/dev/null || true")
            }
            val cfgContent = RootDaemonScriptBuilder.buildConfigEnv(config, stagedPath)
            val presetsContent = RootDaemonScriptBuilder.buildPresetsConf(config)
            appendLine("cat <<'VCAM_EOF' > ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE + ".tmp")}")
            append(cfgContent)
            appendLine("VCAM_EOF")
            appendLine("mv ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE + ".tmp")} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE)}")
            appendLine("chmod 644 ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE)}")

            appendLine("cat <<'VCAM_PRESETS_EOF' > ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE + ".tmp")}")
            append(presetsContent)
            appendLine("VCAM_PRESETS_EOF")
            appendLine("mv ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE + ".tmp")} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE)}")
            appendLine("chmod 644 ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE)}")
        }

        val res = RootShellExecutor.runSu(stageCmd, useMountMaster = true, timeoutMs = 10_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent(
                "RootStage",
                if (stagedPath.isNotBlank()) "Staged media & config to $stagedPath" else "Synced config.env & presets.conf"
            )
            Result.success(stagedPath)
        } else {
            val msg = res.combinedOutput.ifBlank { "Root staging failed (exit=${res.exitCode})" }
            LogCollector.recordEvent("RootStage", "Failed: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun syncConfigLive(config: VirtualCamConfig): Result<Unit> {
        val stagedPath = if (config.selectedMedia.hasMedia) {
            val ext = config.selectedMedia.localFilePath.substringAfterLast(
                '.',
                if (config.selectedMedia.kind.wireValue == "video") "mp4" else "jpg"
            )
            "${VirtualCamConstants.ROOT_WORK_DIR}/${VirtualCamConstants.ROOT_STAGED_MEDIA_PREFIX}$ext"
        } else {
            ""
        }
        val cfgContent = RootDaemonScriptBuilder.buildConfigEnv(config, stagedPath)
        val presetsContent = RootDaemonScriptBuilder.buildPresetsConf(config)

        val cmd = buildString {
            appendLine("mkdir -p ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_WORK_DIR)}")
            appendLine("cat <<'VCAM_EOF' > ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE + ".tmp")}")
            append(cfgContent)
            appendLine("VCAM_EOF")
            appendLine("mv ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE + ".tmp")} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_CONFIG_FILE)}")
            appendLine("cat <<'VCAM_PRESETS_EOF' > ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE + ".tmp")}")
            append(presetsContent)
            appendLine("VCAM_PRESETS_EOF")
            appendLine("mv ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE + ".tmp")} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_PRESETS_FILE)}")
        }

        val res = RootShellExecutor.runSu(cmd, useMountMaster = false, timeoutMs = 4_000L)
        return if (res.isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Root config sync failed" }))
        }
    }

    suspend fun startDaemon(config: VirtualCamConfig): Result<Int?> {
        val stageRes = stageMediaAndSyncConfig(config)
        if (stageRes.isFailure) return Result.failure(stageRes.exceptionOrNull()!!)

        val script = RootDaemonScriptBuilder.buildDaemonScript()
        val cmd = buildString {
            appendLine("mkdir -p ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_WORK_DIR)}")
            appendLine("if [ -f ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_PID_FILE)} ]; then")
            appendLine("  oldpid=$(cat ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_PID_FILE)} 2>/dev/null)")
            appendLine("  [ -n \"\$oldpid\" ] && kill \"\$oldpid\" 2>/dev/null || true")
            appendLine("  sleep 0.2")
            appendLine("fi")
            appendLine("cat <<'VCAM_DAEMON_EOF' > ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_SCRIPT)}")
            append(script)
            appendLine("VCAM_DAEMON_EOF")
            appendLine("chmod 755 ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_SCRIPT)}")
            appendLine("nohup sh ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_SCRIPT)} >/dev/null 2>&1 &")
            appendLine("sleep 0.4")
            appendLine("cat ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_PID_FILE)} 2>/dev/null || true")
        }

        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 8_000L)
        return if (res.isSuccess) {
            val pid = res.stdout.lines().lastOrNull()?.trim()?.toIntOrNull()
            LogCollector.recordEvent("RootDaemon", "Started root daemon (pid=${pid ?: "pending"})")
            Result.success(pid)
        } else {
            val msg = res.combinedOutput.ifBlank { "Unable to start root daemon" }
            LogCollector.recordEvent("RootDaemon", "Start failed: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun stopDaemon(): Result<Unit> {
        val cmd = """
for pf in ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_FFMPEG_PID_FILE)} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_AUDIO_PID_FILE)} ${RootShellExecutor.shellQuote(VirtualCamConstants.ROOT_DAEMON_PID_FILE)}; do
    if [ -f "${'$'}pf" ]; then
        cpid=$(cat "${'$'}pf" 2>/dev/null)
        [ -n "${'$'}cpid" ] && kill "${'$'}cpid" 2>/dev/null || true
        rm -f "${'$'}pf"
    fi
done
""".trimIndent()
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootDaemon", "Stopped root daemon")
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Failed to stop daemon" }))
        }
    }

    suspend fun grantOverlayAndWhitelist(packageName: String = VirtualCamConstants.MODULE_PACKAGE): Result<String> {
        val pkg = RootShellExecutor.shellQuote(packageName)
        val cmd = """
appops set $pkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true
dumpsys deviceidle whitelist +$pkg 2>/dev/null || true
echo "OK"
""".trimIndent()
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootSetup", "Granted overlay, notification & battery whitelist for $packageName")
            Result.success("Granted Overlay, Notifications & Battery Whitelist via root")
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Root permission setup failed" }))
        }
    }

    suspend fun forceStopTargetApps(packages: List<String>): Result<Int> {
        if (packages.isEmpty()) return Result.success(0)
        val cmd = packages.joinToString("\n") { "am force-stop ${RootShellExecutor.shellQuote(it)}" }
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 7_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootTargets", "Force-stopped ${packages.size} target app(s)")
            Result.success(packages.size)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Force-stop failed" }))
        }
    }

    suspend fun restartCameraServer(): Result<Unit> {
        val cmd = "setprop ctl.restart cameraserver 2>/dev/null || killall cameraserver 2>/dev/null || true"
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootHAL", "Triggered cameraserver restart")
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "cameraserver restart failed" }))
        }
    }

    suspend fun installMagiskModule(): Result<String> {
        val modDir = VirtualCamConstants.MAGISK_MODULE_DIR
        val cmd = buildString {
            appendLine("mkdir -p ${RootShellExecutor.shellQuote(modDir)}")
            appendLine("cat <<'PROP_EOF' > ${RootShellExecutor.shellQuote("$modDir/module.prop")}")
            append(RootDaemonScriptBuilder.buildMagiskModuleProp())
            appendLine("PROP_EOF")
            appendLine("cat <<'SVC_EOF' > ${RootShellExecutor.shellQuote("$modDir/service.sh")}")
            append(RootDaemonScriptBuilder.buildMagiskServiceSh())
            appendLine("SVC_EOF")
            appendLine("cat <<'UN_EOF' > ${RootShellExecutor.shellQuote("$modDir/uninstall.sh")}")
            append(RootDaemonScriptBuilder.buildMagiskUninstallSh())
            appendLine("UN_EOF")
            appendLine("chmod 644 ${RootShellExecutor.shellQuote("$modDir/module.prop")}")
            appendLine("chmod 755 ${RootShellExecutor.shellQuote("$modDir/service.sh")} ${RootShellExecutor.shellQuote("$modDir/uninstall.sh")}")
            appendLine("echo INSTALLED")
        }
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 8_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootModule", "Installed persistent boot module at $modDir")
            Result.success("Installed persistent root module at $modDir (takes effect on next boot)")
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Module install failed" }))
        }
    }

    suspend fun removeMagiskModule(): Result<Unit> {
        val cmd = "rm -rf ${RootShellExecutor.shellQuote(VirtualCamConstants.MAGISK_MODULE_DIR)}"
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootModule", "Removed persistent boot module")
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Module removal failed" }))
        }
    }
}
