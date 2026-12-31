package com.example.root

import android.content.Context
import android.content.pm.PackageManager
import com.example.diagnostics.LogCollector
import com.example.model.HealthFixAction
import com.example.model.HealthStatus
import com.example.model.HookHealthCheck
import com.example.model.InstalledAppInfo
import com.example.model.RootEnvironmentInfo
import com.example.model.V4l2NodeInfo
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import java.io.File

/**
 * Direct root-level camera hooking controller for JRS V CAM.
 * Includes deep module/binary discovery, 1-tap auto-setup, Termux ffmpeg auto-install,
 * V4L2 node classification, SELinux live rules, and honest readiness diagnostics.
 */
object RootHookController {

    private val loopbackKeywords = listOf("loopback", "dummy", "virtual", "vcam", "jrs")

    suspend fun probeEnvironment(): RootEnvironmentInfo {
        val idRes = RootShellExecutor.runSu("id", timeoutMs = 4_000L)
        val granted = idRes.isSuccess && idRes.stdout.contains("uid=0")
        if (!granted) {
            val errMsg = idRes.combinedOutput.ifBlank { "Root access denied or unavailable" }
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
echo "KERNEL=$(uname -r 2>/dev/null || echo Unknown)"
echo "CHIP=$(getprop ro.hardware 2>/dev/null || getprop ro.board.platform 2>/dev/null || echo '')"
if [ -d /data/data/com.termux/files/usr/bin ]; then echo "TERMUX=1"; else echo "TERMUX=0"; fi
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
    echo "MGR=Root (su)"
    echo "VER="
fi
ZYG=0
if magisk --sqlite "SELECT value FROM settings WHERE key='zygisk'" 2>/dev/null | grep -q "1"; then
    ZYG=1
elif [ -d /data/adb/modules/zygisksu ] || [ -d /data/adb/modules/rezygisk ]; then
    ZYG=1
fi
echo "ZYGISK=${'$'}ZYG"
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
FFBIN=""
for c in "$(command -v ffmpeg 2>/dev/null)" /data/local/tmp/ffmpeg /system/bin/ffmpeg /system/xbin/ffmpeg /data/adb/modules/ffmpeg/system/bin/ffmpeg /data/data/com.termux/files/usr/bin/ffmpeg; do
    if [ -n "${'$'}c" ] && [ -x "${'$'}c" ]; then
        FFBIN="${'$'}c"
        break
    fi
done
if [ -z "${'$'}FFBIN" ]; then
    FFBIN=$(find /data/adb/modules -maxdepth 4 -type f -name ffmpeg 2>/dev/null | head -n 1)
fi
echo "FFMPEG_BIN=${'$'}FFBIN"
if command -v tinyplay >/dev/null 2>&1; then echo "TINYPLAY=1"; else echo "TINYPLAY=0"; fi
if [ -d ${VirtualCamConstants.MAGISK_MODULE_DIR} ]; then echo "MOD=1"; else echo "MOD=0"; fi
VMOD=""
for ko in ${VirtualCamConstants.MAGISK_MODULE_DIR}/v4l2loopback.ko /data/local/tmp/v4l2loopback.ko /vendor/lib/modules/v4l2loopback.ko /system/lib/modules/v4l2loopback.ko; do
    if [ -f "${'$'}ko" ]; then
        VMOD="${'$'}ko"
        break
    fi
done
if [ -z "${'$'}VMOD" ]; then
    VMOD=$(find /vendor/lib/modules /system/lib/modules /lib/modules /data/adb/modules /data/local/tmp -maxdepth 4 -name 'v4l2loopback*.ko' 2>/dev/null | head -n 1)
fi
echo "V4L2_MOD=${'$'}VMOD"
CAMCNT=$(dumpsys media.camera 2>/dev/null | grep -cE 'Camera ID:|Device [0-9]+ is' || echo 0)
echo "CAM_COUNT=${'$'}CAMCNT"
echo "ALSA=$(ls /dev/snd/pcm* 2>/dev/null | tr '\n' ',' | sed 's/,$//')"
echo "STAGED=$(ls ${VirtualCamConstants.ROOT_WORK_DIR}/${VirtualCamConstants.ROOT_STAGED_MEDIA_PREFIX}* 2>/dev/null | head -n1)"
for dev in /dev/video*; do
    if [ -e "${'$'}dev" ]; then
        b=$(basename "${'$'}dev")
        n=$(cat "/sys/class/video4linux/${'$'}b/name" 2>/dev/null | tr '\n|' '  ')
        echo "VNODE=${'$'}dev|${'$'}n"
    fi
done
""".trimIndent()

        val probeRes = RootShellExecutor.runSu(probeCmd, timeoutMs = 8_000L)
        val kv = mutableMapOf<String, String>()
        val nodeDetails = mutableListOf<V4l2NodeInfo>()

        probeRes.stdout.lines().forEach { line ->
            if (line.startsWith("VNODE=")) {
                val payload = line.removePrefix("VNODE=")
                val path = payload.substringBefore('|').trim()
                val name = payload.substringAfter('|', "").trim()
                if (path.startsWith("/dev/video")) {
                    val lower = name.lowercase()
                    val isLoop = loopbackKeywords.any { lower.contains(it) }
                    nodeDetails += V4l2NodeInfo(path = path, name = name.ifBlank { "video" }, isLoopback = isLoop)
                }
            } else {
                val idx = line.indexOf('=')
                if (idx > 0) {
                    kv[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
            }
        }

        val pid = kv["DAEMON_PID"]?.toIntOrNull()
        val ffmpegPath = kv["FFMPEG_BIN"].orEmpty()
        val alsaNodes = kv["ALSA"].orEmpty().split(',').filter { it.startsWith("/dev/snd/pcm") }

        return RootEnvironmentInfo(
            probed = true,
            rootGranted = true,
            rootManager = kv["MGR"].orEmpty().ifBlank { "Root (su)" },
            rootVersion = kv["VER"].orEmpty(),
            uidLine = idRes.stdout,
            selinuxMode = kv["SELINUX"].orEmpty().ifBlank { "Unknown" },
            kernelVersion = kv["KERNEL"].orEmpty(),
            chipVendor = kv["CHIP"].orEmpty(),
            termuxInstalled = kv["TERMUX"] == "1",
            zygiskActive = kv["ZYGISK"] == "1",
            hookModuleActive = com.example.provider.VirtualCamMediaProvider.lastHookHeartbeatMs > 0L,
            lastHookPackage = com.example.provider.VirtualCamMediaProvider.lastHookPackage,
            daemonRunning = pid != null,
            daemonPid = pid,
            ffmpegAvailable = ffmpegPath.isNotBlank(),
            ffmpegPath = ffmpegPath,
            tinyplayAvailable = kv["TINYPLAY"] == "1",
            v4l2Nodes = nodeDetails.map { it.path },
            v4l2NodeDetails = nodeDetails.sortedByDescending { it.isLoopback },
            v4l2ModulePath = kv["V4L2_MOD"].orEmpty(),
            alsaCaptureNodes = alsaNodes,
            cameraServiceCount = kv["CAM_COUNT"]?.trim()?.toIntOrNull() ?: 0,
            magiskModuleInstalled = kv["MOD"] == "1",
            activeStagedPath = kv["STAGED"].orEmpty(),
            lastProbeAtMs = System.currentTimeMillis(),
            lastError = if (probeRes.isSuccess) null else probeRes.stderr.ifBlank { null }
        )
    }

    fun buildHealthChecks(env: RootEnvironmentInfo, config: VirtualCamConfig): List<HookHealthCheck> {
        val checks = mutableListOf<HookHealthCheck>()

        checks += if (env.rootGranted) {
            HookHealthCheck(
                id = "root",
                title = "Root Access",
                detail = "${env.rootManager} ${env.rootVersion}".trim(),
                status = HealthStatus.PASS
            )
        } else {
            HookHealthCheck(
                id = "root",
                title = "Root Access",
                detail = "Grant su permission",
                status = HealthStatus.FAIL,
                fixLabel = "Retry",
                fixAction = HealthFixAction.PROBE_ROOT
            )
        }

        checks += when {
            env.hookModuleActive -> HookHealthCheck(
                id = "v4l2",
                title = "Camera1/2 Hook Engine",
                detail = "Active (${env.lastHookPackage.ifBlank { "ready" }})",
                status = HealthStatus.PASS
            )
            env.hasV4l2Loopback -> {
                HookHealthCheck(
                    id = "v4l2",
                    title = "Virtual Camera Driver",
                    detail = env.preferredLoopbackNode.orEmpty(),
                    status = HealthStatus.PASS
                )
            }
            env.rootGranted -> {
                HookHealthCheck(
                    id = "v4l2",
                    title = "Camera Hook Engine",
                    detail = "Enable JRS V CAM in Vector/LSPosed",
                    status = HealthStatus.WARN,
                    fixLabel = "Check",
                    fixAction = HealthFixAction.PROBE_ROOT
                )
            }
            else -> {
                HookHealthCheck(
                    id = "v4l2",
                    title = "Camera Hook Engine",
                    detail = "Needs root",
                    status = HealthStatus.WARN
                )
            }
        }

        checks += when {
            env.hookModuleActive -> HookHealthCheck(
                id = "ffmpeg",
                title = "Video Pipeline",
                detail = "In-process Camera2 ready",
                status = HealthStatus.PASS
            )
            env.ffmpegAvailable -> HookHealthCheck(
                id = "ffmpeg",
                title = "Video Streamer (ffmpeg)",
                detail = env.ffmpegPath.ifBlank { "Ready" },
                status = HealthStatus.PASS
            )
            env.termuxInstalled -> HookHealthCheck(
                id = "ffmpeg",
                title = "Video Streamer (ffmpeg)",
                detail = "Optional (only for V4L2)",
                status = HealthStatus.WARN,
                fixLabel = "Install",
                fixAction = HealthFixAction.INSTALL_FFMPEG
            )
            else -> HookHealthCheck(
                id = "ffmpeg",
                title = "Video Streamer (ffmpeg)",
                detail = "Optional (not needed with Vector/LSPosed)",
                status = HealthStatus.WARN
            )
        }

        checks += when {
            !env.rootGranted -> HookHealthCheck(
                id = "selinux",
                title = "SELinux Camera Rules",
                detail = "Needs root",
                status = HealthStatus.WARN
            )
            env.selinuxMode.equals("Permissive", true) -> HookHealthCheck(
                id = "selinux",
                title = "SELinux Camera Rules",
                detail = "Permissive",
                status = HealthStatus.PASS
            )
            else -> HookHealthCheck(
                id = "selinux",
                title = "SELinux Camera Rules",
                detail = "Enforcing — tap Apply",
                status = HealthStatus.WARN,
                fixLabel = "Apply",
                fixAction = HealthFixAction.APPLY_SELINUX
            )
        }

        checks += if (config.selectedMedia.hasMedia) {
            HookHealthCheck(
                id = "media",
                title = "Selected Media",
                detail = config.selectedMedia.displayName.ifBlank { "Ready" },
                status = HealthStatus.PASS
            )
        } else {
            HookHealthCheck(
                id = "media",
                title = "Selected Media",
                detail = "Pick a video or photo",
                status = HealthStatus.WARN
            )
        }

        checks += if (env.daemonRunning) {
            HookHealthCheck(
                id = "daemon",
                title = "Root Engine Daemon",
                detail = if (env.isCameraHookReady) "Streaming ready (PID ${env.daemonPid ?: "OK"})"
                else "Standby — missing driver/ffmpeg",
                status = if (env.isCameraHookReady) HealthStatus.PASS else HealthStatus.WARN
            )
        } else {
            HookHealthCheck(
                id = "daemon",
                title = "Root Engine Daemon",
                detail = "Stopped",
                status = if (env.rootGranted) HealthStatus.WARN else HealthStatus.FAIL,
                fixLabel = "Start",
                fixAction = HealthFixAction.START_DAEMON
            )
        }

        return checks
    }

    suspend fun loadV4l2Loopback(): Result<String> {
        val cmd = """
FOUND=""
if modprobe v4l2loopback video_nr=10 card_label="JRS V CAM" exclusive_caps=1 2>/dev/null; then
    FOUND="modprobe"
else
    for ko in ${VirtualCamConstants.MAGISK_MODULE_DIR}/v4l2loopback.ko /data/local/tmp/v4l2loopback.ko /vendor/lib/modules/v4l2loopback.ko /system/lib/modules/v4l2loopback.ko; do
        if [ -f "${'$'}ko" ] && insmod "${'$'}ko" video_nr=10 card_label="JRS V CAM" exclusive_caps=1 2>/dev/null; then
            FOUND="${'$'}ko"
            break
        fi
    done
fi
if [ -z "${'$'}FOUND" ]; then
    DEEP=$(find /vendor/lib/modules /system/lib/modules /lib/modules /data/adb/modules /data/local/tmp -maxdepth 4 -name 'v4l2loopback*.ko' 2>/dev/null | head -n 1)
    if [ -n "${'$'}DEEP" ] && insmod "${'$'}DEEP" video_nr=10 card_label="JRS V CAM" exclusive_caps=1 2>/dev/null; then
        FOUND="${'$'}DEEP"
    fi
fi
if [ -n "${'$'}FOUND" ]; then
    chmod 666 /dev/video10 2>/dev/null || true
    chcon u:object_r:video_device:s0 /dev/video10 2>/dev/null || true
    echo "LOADED:${'$'}FOUND"
else
    echo "MISSING"
    exit 1
fi
""".trimIndent()
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 8_000L)
        return if (res.isSuccess && res.stdout.contains("LOADED:")) {
            val src = res.stdout.substringAfter("LOADED:").trim()
            LogCollector.recordEvent("RootV4L2", "Loaded v4l2loopback via $src")
            Result.success("v4l2loopback loaded ($src)")
        } else {
            LogCollector.recordEvent("RootV4L2", "v4l2loopback.ko not found in kernel/modules")
            Result.failure(IllegalStateException("v4l2loopback.ko missing on kernel"))
        }
    }

    suspend fun installFfmpegViaTermux(): Result<String> {
        val cmd = """
TERMUX_BIN="/data/data/com.termux/files/usr/bin"
if [ ! -d "${'$'}TERMUX_BIN" ]; then
    echo "NO_TERMUX"
    exit 1
fi
export PREFIX="/data/data/com.termux/files/usr"
export PATH="${'$'}TERMUX_BIN:${'$'}PATH"
export TMPDIR="/data/data/com.termux/files/usr/tmp"
export LD_LIBRARY_PATH="/data/data/com.termux/files/usr/lib"
TERMUX_UID=$(stat -c %u /data/data/com.termux 2>/dev/null)
if [ -n "${'$'}TERMUX_UID" ]; then
    su "${'$'}TERMUX_UID" -c "PREFIX=/data/data/com.termux/files/usr PATH=/data/data/com.termux/files/usr/bin pkg install -y ffmpeg" 2>&1 || \
        pkg install -y ffmpeg 2>&1
else
    pkg install -y ffmpeg 2>&1
fi
if [ -x "${'$'}TERMUX_BIN/ffmpeg" ]; then
    ln -sf "${'$'}TERMUX_BIN/ffmpeg" /data/local/tmp/ffmpeg 2>/dev/null || true
    echo "OK"
else
    echo "FAILED"
    exit 1
fi
""".trimIndent()
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 120_000L)
        return if (res.isSuccess && res.stdout.contains("OK")) {
            LogCollector.recordEvent("RootFFmpeg", "Installed ffmpeg via Termux")
            Result.success("ffmpeg installed!")
        } else {
            LogCollector.recordEvent("RootFFmpeg", "Termux ffmpeg install failed")
            Result.failure(IllegalStateException("Install Termux first or add ffmpeg binary"))
        }
    }

    suspend fun applySelinuxRules(targetVideoNode: String? = null): Result<String> {
        val nodeFix = if (!targetVideoNode.isNullOrBlank()) {
            """
if [ -e ${RootShellExecutor.shellQuote(targetVideoNode)} ]; then
    chmod 666 ${RootShellExecutor.shellQuote(targetVideoNode)} 2>/dev/null || true
    chcon u:object_r:video_device:s0 ${RootShellExecutor.shellQuote(targetVideoNode)} 2>/dev/null || true
fi
""".trimIndent()
        } else {
            ""
        }
        val cmd = """
POLICY_APPLIED=0
if command -v magiskpolicy >/dev/null 2>&1; then
    magiskpolicy --live "allow cameraserver video_device chr_file { read write open ioctl getattr }" \
        "allow cameraserver shell_data_file file { read open getattr }" \
        "allow untrusted_app video_device chr_file { read write open ioctl getattr }" \
        "allow untrusted_app_all video_device chr_file { read write open ioctl getattr }" 2>/dev/null && POLICY_APPLIED=1
elif command -v ksud >/dev/null 2>&1; then
    ksud sepolicy patch "allow cameraserver video_device chr_file { read write open ioctl getattr }" \
        "allow untrusted_app video_device chr_file { read write open ioctl getattr }" 2>/dev/null && POLICY_APPLIED=1
fi
$nodeFix
echo "POLICY=${'$'}POLICY_APPLIED"
""".trimIndent()
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 6_000L)
        return if (res.isSuccess) {
            val patched = res.stdout.contains("POLICY=1")
            LogCollector.recordEvent("RootSELinux", "Live policy applied=$patched")
            Result.success(if (patched) "SELinux rules applied" else "Node permissions updated")
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "SELinux update failed" }))
        }
    }

    suspend fun loadInstalledUserApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val res = RootShellExecutor.runSu("pm list packages -3", timeoutMs = 6_000L)
        val pkgNames = if (res.isSuccess && res.stdout.isNotBlank()) {
            res.stdout.lines()
                .mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("package:")) trimmed.removePrefix("package:").trim() else null
                }
                .filter { it.isNotBlank() && it != context.packageName }
                .distinct()
        } else {
            runCatching {
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
                    .map { it.packageName }
                    .filter { it != context.packageName }
            }.getOrDefault(emptyList())
        }

        return pkgNames.map { pkg ->
            val label = runCatching {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
            }.getOrElse {
                pkg.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() }
            }
            InstalledAppInfo(packageName = pkg, label = label, isSystem = false)
        }.sortedBy { it.label.lowercase() }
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
                if (stagedPath.isNotBlank()) "Staged media -> $stagedPath" else "Synced root config"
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

        applySelinuxRules(config.v4l2DevicePath)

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
            LogCollector.recordEvent("RootDaemon", "Started daemon (pid=${pid ?: "pending"})")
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
            LogCollector.recordEvent("RootDaemon", "Stopped daemon")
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
            LogCollector.recordEvent("RootSetup", "Granted overlay, notifications & battery whitelist")
            Result.success("Overlay & battery permissions granted")
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Permission setup failed" }))
        }
    }

    suspend fun forceStopTargetApps(packages: List<String>): Result<Int> {
        if (packages.isEmpty()) return Result.success(0)
        val cmd = packages.joinToString("\n") { "am force-stop ${RootShellExecutor.shellQuote(it)}" }
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 7_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootTargets", "Restarted ${packages.size} target app(s)")
            Result.success(packages.size)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Force-stop failed" }))
        }
    }

    suspend fun restartCameraServer(): Result<Unit> {
        val cmd = "setprop ctl.restart cameraserver 2>/dev/null || killall cameraserver 2>/dev/null || true"
        val res = RootShellExecutor.runSu(cmd, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootHAL", "Restarted cameraserver")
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
            appendLine("cat <<'SEP_EOF' > ${RootShellExecutor.shellQuote("$modDir/sepolicy.rule")}")
            append(RootDaemonScriptBuilder.buildMagiskSepolicyRule())
            appendLine("SEP_EOF")
            appendLine("cat <<'POST_EOF' > ${RootShellExecutor.shellQuote("$modDir/post-fs-data.sh")}")
            append(RootDaemonScriptBuilder.buildMagiskPostFsDataSh())
            appendLine("POST_EOF")
            appendLine("cat <<'SVC_EOF' > ${RootShellExecutor.shellQuote("$modDir/service.sh")}")
            append(RootDaemonScriptBuilder.buildMagiskServiceSh())
            appendLine("SVC_EOF")
            appendLine("cat <<'UN_EOF' > ${RootShellExecutor.shellQuote("$modDir/uninstall.sh")}")
            append(RootDaemonScriptBuilder.buildMagiskUninstallSh())
            appendLine("UN_EOF")
            appendLine("chmod 644 ${RootShellExecutor.shellQuote("$modDir/module.prop")} ${RootShellExecutor.shellQuote("$modDir/sepolicy.rule")}")
            appendLine("chmod 755 ${RootShellExecutor.shellQuote("$modDir/post-fs-data.sh")} ${RootShellExecutor.shellQuote("$modDir/service.sh")} ${RootShellExecutor.shellQuote("$modDir/uninstall.sh")}")
            appendLine("echo INSTALLED")
        }
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 8_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootModule", "Installed boot module at $modDir")
            Result.success("Boot module installed")
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Module install failed" }))
        }
    }

    suspend fun removeMagiskModule(): Result<Unit> {
        val cmd = "rm -rf ${RootShellExecutor.shellQuote(VirtualCamConstants.MAGISK_MODULE_DIR)}"
        val res = RootShellExecutor.runSu(cmd, useMountMaster = true, timeoutMs = 5_000L)
        return if (res.isSuccess) {
            LogCollector.recordEvent("RootModule", "Removed boot module")
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Module remove failed" }))
        }
    }
}
