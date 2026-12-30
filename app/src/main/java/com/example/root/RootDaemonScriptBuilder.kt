package com.example.root

import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants

/**
 * Pure Kotlin builders for root-level configuration files, presets, daemon script,
 * and optional Magisk/KernelSU/APatch boot-persistent module files.
 */
object RootDaemonScriptBuilder {

    fun buildConfigEnv(config: VirtualCamConfig, stagedMediaPath: String): String {
        val enabledPackages = config.targetApps
            .filter { it.isEnabled }
            .joinToString(",") { it.packageName }

        return buildString {
            appendLine("# VirtualCam Direct Root Runtime Config")
            appendLine("VCAM_ENABLED=${if (config.enabled) 1 else 0}")
            appendLine("VCAM_BYPASS=${if (config.forceBypass) 1 else 0}")
            appendLine("VCAM_ARMED=${if (config.isEffectivelyArmed) 1 else 0}")
            appendLine("VCAM_VIDEO_AUDIO=${if (config.audioEnabled) 1 else 0}")
            appendLine("VCAM_MAIN_MIC=${if (config.micEnabled) 1 else 0}")
            appendLine("VCAM_LOOP=${if (config.loopVideo) 1 else 0}")
            appendLine("VCAM_MIRROR=${if (config.mirrorHorizontal) 1 else 0}")
            appendLine("VCAM_ROTATION=${config.rotationDegrees}")
            appendLine("VCAM_METHOD=${config.injectionMethod.wireValue}")
            appendLine("VCAM_V4L2_NODE=${RootShellExecutor.shellQuote(config.v4l2DevicePath)}")
            appendLine("VCAM_ALSA_NODE=${RootShellExecutor.shellQuote(config.alsaDevicePath)}")
            appendLine("VCAM_TARGET_WIDTH=${config.targetWidth.coerceAtLeast(320)}")
            appendLine("VCAM_TARGET_HEIGHT=${config.targetHeight.coerceAtLeast(240)}")
            appendLine("VCAM_TARGET_FPS=${config.targetFps.coerceIn(15, 60)}")
            appendLine("VCAM_MEDIA_KIND=${config.selectedMedia.kind.wireValue}")
            appendLine("VCAM_MEDIA_PATH=${RootShellExecutor.shellQuote(stagedMediaPath)}")
            appendLine("VCAM_MEDIA_HAS_AUDIO=${if (config.selectedMedia.hasAudioTrack) 1 else 0}")
            appendLine("VCAM_ALLOW_ALL=${if (config.allowAllTargetApps) 1 else 0}")
            appendLine("VCAM_AUTO_PRESETS=${if (config.autoApplyPresets) 1 else 0}")
            appendLine("VCAM_TARGET_PKGS=${RootShellExecutor.shellQuote(enabledPackages)}")
            appendLine("VCAM_UPDATED_AT=${System.currentTimeMillis()}")
        }
    }

    fun buildPresetsConf(config: VirtualCamConfig): String {
        return buildString {
            appendLine("# package|virtualMode|videoAudio|mainMic|loop|mirror|rotation")
            config.appPresets.values.sortedBy { it.packageName }.forEach { preset ->
                appendLine(
                    "${preset.packageName}|" +
                        "${if (preset.virtualModeEnabled) 1 else 0}|" +
                        "${if (preset.audioEnabled) 1 else 0}|" +
                        "${if (preset.micEnabled) 1 else 0}|" +
                        "${if (preset.loopVideo) 1 else 0}|" +
                        "${if (preset.mirrorHorizontal) 1 else 0}|" +
                        "${preset.rotationDegrees}"
                )
            }
        }
    }

    fun buildDaemonScript(): String {
        val workDir = VirtualCamConstants.ROOT_WORK_DIR
        val cfg = VirtualCamConstants.ROOT_CONFIG_FILE
        val presets = VirtualCamConstants.ROOT_PRESETS_FILE
        val activePreset = VirtualCamConstants.ROOT_ACTIVE_PRESET_FILE
        val pidFile = VirtualCamConstants.ROOT_DAEMON_PID_FILE
        val ffmpegPidFile = VirtualCamConstants.ROOT_FFMPEG_PID_FILE
        val audioPidFile = VirtualCamConstants.ROOT_AUDIO_PID_FILE
        val logFile = VirtualCamConstants.ROOT_DAEMON_LOG_FILE

        return """#!/system/bin/sh
# VirtualCam Direct Root Daemon (LSPosed-free)
WORK_DIR="$workDir"
CFG="$cfg"
PRESETS="$presets"
ACTIVE_PRESET="$activePreset"
PID_FILE="$pidFile"
FFMPEG_PID_FILE="$ffmpegPidFile"
AUDIO_PID_FILE="$audioPidFile"
LOG_FILE="$logFile"

mkdir -p "${'$'}WORK_DIR"
chmod 755 "${'$'}WORK_DIR"

log() {
    echo "[$(date '+%H:%M:%S')] [RootDaemon] ${'$'}1" >> "${'$'}LOG_FILE"
    # Keep log compact (~300 lines)
    if [ -f "${'$'}LOG_FILE" ] && [ "$(wc -l < "${'$'}LOG_FILE" 2>/dev/null || echo 0)" -gt 350 ]; then
        tail -n 200 "${'$'}LOG_FILE" > "${'$'}LOG_FILE.tmp" && mv "${'$'}LOG_FILE.tmp" "${'$'}LOG_FILE"
    fi
}

stop_child() {
    pf="${'$'}1"
    if [ -f "${'$'}pf" ]; then
        cpid="$(cat "${'$'}pf" 2>/dev/null)"
        if [ -n "${'$'}cpid" ] && kill -0 "${'$'}cpid" 2>/dev/null; then
            kill "${'$'}cpid" 2>/dev/null
            sleep 0.2
            kill -9 "${'$'}cpid" 2>/dev/null
        fi
        rm -f "${'$'}pf"
    fi
}

cleanup() {
    stop_child "${'$'}FFMPEG_PID_FILE"
    stop_child "${'$'}AUDIO_PID_FILE"
    rm -f "${'$'}PID_FILE"
    log "Daemon stopped cleanly"
    exit 0
}

trap cleanup INT TERM HUP EXIT
echo $$ > "${'$'}PID_FILE"
log "Started root daemon pid=$$ (uid=$(id -u))"

LAST_SIG=""
LAST_TOP_PKG=""
FFMPEG_BIN="$(command -v ffmpeg 2>/dev/null)"
[ -z "${'$'}FFMPEG_BIN" ] && [ -x /data/data/com.termux/files/usr/bin/ffmpeg ] && FFMPEG_BIN="/data/data/com.termux/files/usr/bin/ffmpeg"

resolve_top_pkg() {
    dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity=|mResumedActivity:' | sed -n 's/.* \([a-zA-Z0-9._]*\)\/.*/\1/p'
}

build_vf_filter() {
    rot="${'$'}1"
    mir="${'$'}2"
    tw="${'$'}3"
    th="${'$'}4"
    vf="scale=${'$'}tw:${'$'}th:force_original_aspect_ratio=increase,crop=${'$'}tw:${'$'}th"
    if [ "${'$'}mir" = "1" ]; then
        vf="${'$'}vf,hflip"
    fi
    case "${'$'}rot" in
        90) vf="${'$'}vf,transpose=1" ;;
        180) vf="${'$'}vf,transpose=1,transpose=1" ;;
        270) vf="${'$'}vf,transpose=2" ;;
    esac
    echo "${'$'}vf"
}

apply_preset_for_pkg() {
    pkg="${'$'}1"
    if [ "${'$'}VCAM_AUTO_PRESETS" != "1" ] || [ ! -f "${'$'}PRESETS" ] || [ -z "${'$'}pkg" ]; then
        return
    fi
    line="$(grep -m1 "^${'$'}pkg|" "${'$'}PRESETS" 2>/dev/null)"
    if [ -n "${'$'}line" ]; then
        p_virt="$(echo "${'$'}line" | cut -d'|' -f2)"
        p_aud="$(echo "${'$'}line" | cut -d'|' -f3)"
        p_mic="$(echo "${'$'}line" | cut -d'|' -f4)"
        p_loop="$(echo "${'$'}line" | cut -d'|' -f5)"
        p_mir="$(echo "${'$'}line" | cut -d'|' -f6)"
        p_rot="$(echo "${'$'}line" | cut -d'|' -f7)"
        echo "PRESET_PKG=${'$'}pkg" > "${'$'}ACTIVE_PRESET"
        echo "VCAM_BYPASS=${'$'}([ "${'$'}p_virt" = "1" ] && echo 0 || echo 1)" >> "${'$'}ACTIVE_PRESET"
        echo "VCAM_VIDEO_AUDIO=${'$'}p_aud" >> "${'$'}ACTIVE_PRESET"
        echo "VCAM_MAIN_MIC=${'$'}p_mic" >> "${'$'}ACTIVE_PRESET"
        echo "VCAM_LOOP=${'$'}p_loop" >> "${'$'}ACTIVE_PRESET"
        echo "VCAM_MIRROR=${'$'}p_mir" >> "${'$'}ACTIVE_PRESET"
        echo "VCAM_ROTATION=${'$'}p_rot" >> "${'$'}ACTIVE_PRESET"
        log "Applied preset for foreground app: ${'$'}pkg (virt=${'$'}p_virt vidAudio=${'$'}p_aud mic=${'$'}p_mic rot=${'$'}p_rot)"
        [ "${'$'}p_virt" = "0" ] && VCAM_BYPASS=1
        VCAM_VIDEO_AUDIO="${'$'}p_aud"
        VCAM_MAIN_MIC="${'$'}p_mic"
        VCAM_LOOP="${'$'}p_loop"
        VCAM_MIRROR="${'$'}p_mir"
        VCAM_ROTATION="${'$'}p_rot"
    fi
}

while true; do
    if [ -f "${'$'}CFG" ]; then
        # Load current config atomically
        . "${'$'}CFG"
    else
        sleep 1
        continue
    fi

    TOP_PKG="$(resolve_top_pkg)"
    if [ -n "${'$'}TOP_PKG" ] && [ "${'$'}TOP_PKG" != "${'$'}LAST_TOP_PKG" ]; then
        LAST_TOP_PKG="${'$'}TOP_PKG"
        apply_preset_for_pkg "${'$'}TOP_PKG"
    fi

    SIG="${'$'}VCAM_ENABLED|${'$'}VCAM_BYPASS|${'$'}VCAM_METHOD|${'$'}VCAM_MEDIA_PATH|${'$'}VCAM_MEDIA_KIND|${'$'}VCAM_V4L2_NODE|${'$'}VCAM_ALSA_NODE|${'$'}VCAM_VIDEO_AUDIO|${'$'}VCAM_MAIN_MIC|${'$'}VCAM_LOOP|${'$'}VCAM_MIRROR|${'$'}VCAM_ROTATION|${'$'}VCAM_TARGET_WIDTH|${'$'}VCAM_TARGET_HEIGHT|${'$'}VCAM_TARGET_FPS|${'$'}VCAM_UPDATED_AT"

    if [ "${'$'}SIG" != "${'$'}LAST_SIG" ]; then
        LAST_SIG="${'$'}SIG"
        stop_child "${'$'}FFMPEG_PID_FILE"
        stop_child "${'$'}AUDIO_PID_FILE"

        if [ "${'$'}VCAM_ENABLED" = "1" ] && [ "${'$'}VCAM_BYPASS" != "1" ] && [ -n "${'$'}VCAM_MEDIA_PATH" ] && [ -f "${'$'}VCAM_MEDIA_PATH" ]; then
            chmod 644 "${'$'}VCAM_MEDIA_PATH" 2>/dev/null
            chcon u:object_r:shell_data_file:s0 "${'$'}VCAM_MEDIA_PATH" 2>/dev/null

            if [ "${'$'}VCAM_METHOD" = "v4l2_loopback" ] || [ "${'$'}VCAM_METHOD" = "alsa_audio" ]; then
                if [ -e "${'$'}VCAM_V4L2_NODE" ]; then
                    chmod 666 "${'$'}VCAM_V4L2_NODE" 2>/dev/null
                    if [ -n "${'$'}FFMPEG_BIN" ]; then
                        VF="$(build_vf_filter "${'$'}VCAM_ROTATION" "${'$'}VCAM_MIRROR" "${'$'}VCAM_TARGET_WIDTH" "${'$'}VCAM_TARGET_HEIGHT")"
                        if [ "${'$'}VCAM_MEDIA_KIND" = "image" ]; then
                            "${'$'}FFMPEG_BIN" -loglevel error -loop 1 -re -i "${'$'}VCAM_MEDIA_PATH" -r "${'$'}VCAM_TARGET_FPS" -vf "${'$'}VF" -pix_fmt yuv420p -f v4l2 "${'$'}VCAM_V4L2_NODE" >> "${'$'}LOG_FILE" 2>&1 &
                        else
                            if [ "${'$'}VCAM_LOOP" = "1" ]; then
                                "${'$'}FFMPEG_BIN" -loglevel error -re -stream_loop -1 -i "${'$'}VCAM_MEDIA_PATH" -r "${'$'}VCAM_TARGET_FPS" -vf "${'$'}VF" -pix_fmt yuv420p -f v4l2 "${'$'}VCAM_V4L2_NODE" >> "${'$'}LOG_FILE" 2>&1 &
                            else
                                "${'$'}FFMPEG_BIN" -loglevel error -re -i "${'$'}VCAM_MEDIA_PATH" -r "${'$'}VCAM_TARGET_FPS" -vf "${'$'}VF" -pix_fmt yuv420p -f v4l2 "${'$'}VCAM_V4L2_NODE" >> "${'$'}LOG_FILE" 2>&1 &
                            fi
                        fi
                        echo $! > "${'$'}FFMPEG_PID_FILE"
                        log "Streaming video to ${'$'}VCAM_V4L2_NODE via ffmpeg (pid=$!)"
                    else
                        log "V4L2 node ${'$'}VCAM_V4L2_NODE found, but ffmpeg binary is not installed"
                    fi
                else
                    log "Staged media ready (no v4l2loopback node at ${'$'}VCAM_V4L2_NODE)"
                fi
            else
                log "HAL Staging active: ${'$'}VCAM_MEDIA_PATH (${'$'}VCAM_TARGET_WIDTH x ${'$'}VCAM_TARGET_HEIGHT @ ${'$'}VCAM_TARGET_FPS fps)"
            fi

            if [ "${'$'}VCAM_METHOD" = "alsa_audio" ] && [ "${'$'}VCAM_VIDEO_AUDIO" = "1" ] && [ "${'$'}VCAM_MEDIA_HAS_AUDIO" = "1" ]; then
                if [ -n "${'$'}FFMPEG_BIN" ] && [ -e "${'$'}VCAM_ALSA_NODE" ]; then
                    "${'$'}FFMPEG_BIN" -loglevel error -re -stream_loop -1 -i "${'$'}VCAM_MEDIA_PATH" -vn -ac 1 -ar 48000 -f s16le "${'$'}VCAM_ALSA_NODE" >> "${'$'}LOG_FILE" 2>&1 &
                    echo $! > "${'$'}AUDIO_PID_FILE"
                    log "Streaming audio PCM to ${'$'}VCAM_ALSA_NODE (pid=$!)"
                else
                    log "ALSA audio loop waiting for snd-aloop node (${'$'}VCAM_ALSA_NODE) or ffmpeg"
                fi
            fi
        else
            log "Bypass or standby active (enabled=${'$'}VCAM_ENABLED bypass=${'$'}VCAM_BYPASS)"
        fi
    fi

    sleep 1
done
"""
    }

    fun buildMagiskModuleProp(): String = """id=${VirtualCamConstants.MAGISK_MODULE_ID}
name=VirtualCam Direct Root Controller
version=v1.0
versionCode=1
author=VirtualCam
description=Boot-persistent direct root VirtualCam daemon and media staging bridge (no LSPosed/Xposed required).
"""

    fun buildMagiskServiceSh(): String = """#!/system/bin/sh
MODDIR=${'$'}{0%/*}
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done
if [ -x "${VirtualCamConstants.ROOT_DAEMON_SCRIPT}" ]; then
    nohup sh "${VirtualCamConstants.ROOT_DAEMON_SCRIPT}" >/dev/null 2>&1 &
fi
"""

    fun buildMagiskUninstallSh(): String = """#!/system/bin/sh
if [ -f "${VirtualCamConstants.ROOT_DAEMON_PID_FILE}" ]; then
    kill "$(cat "${VirtualCamConstants.ROOT_DAEMON_PID_FILE}" 2>/dev/null)" 2>/dev/null
fi
rm -rf "${VirtualCamConstants.ROOT_WORK_DIR}"
"""
}
