package com.example.root

import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants

/**
 * Pure Kotlin builders for JRS V CAM root runtime config, presets, daemon script,
 * and Magisk/KernelSU/APatch boot-persistent module files.
 */
object RootDaemonScriptBuilder {

    fun buildConfigEnv(config: VirtualCamConfig, stagedMediaPath: String): String {
        val enabledPackages = config.targetApps
            .filter { it.isEnabled }
            .joinToString(",") { it.packageName }

        return buildString {
            appendLine("# JRS V CAM Direct Root Config")
            appendLine("VCAM_ENABLED=${if (config.enabled) 1 else 0}")
            appendLine("VCAM_BYPASS=${if (config.forceBypass) 1 else 0}")
            appendLine("VCAM_ARMED=${if (config.isEffectivelyArmed) 1 else 0}")
            appendLine("VCAM_VIDEO_AUDIO=${if (config.audioEnabled) 1 else 0}")
            appendLine("VCAM_MAIN_MIC=${if (config.micEnabled) 1 else 0}")
            appendLine("VCAM_LOOP=${if (config.loopVideo) 1 else 0}")
            appendLine("VCAM_MIRROR=${if (config.mirrorHorizontal) 1 else 0}")
            appendLine("VCAM_ROTATION=${config.rotationDegrees}")
            appendLine("VCAM_SPEED=${config.playbackSpeed.coerceIn(0.5f, 2.0f)}")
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
# JRS V CAM Direct Root Daemon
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
    echo "[$(date '+%H:%M:%S')] [JRS-VCAM] ${'$'}1" >> "${'$'}LOG_FILE"
    if [ -f "${'$'}LOG_FILE" ] && [ "$(wc -l < "${'$'}LOG_FILE" 2>/dev/null || echo 0)" -gt 350 ]; then
        tail -n 200 "${'$'}LOG_FILE" > "${'$'}LOG_FILE.tmp" && mv "${'$'}LOG_FILE.tmp" "${'$'}LOG_FILE"
    fi
}

find_ffmpeg() {
    for candidate in \
        "$(command -v ffmpeg 2>/dev/null)" \
        "/data/local/tmp/ffmpeg" \
        "/system/bin/ffmpeg" \
        "/system/xbin/ffmpeg" \
        "/data/adb/modules/ffmpeg/system/bin/ffmpeg" \
        "/data/data/com.termux/files/usr/bin/ffmpeg"; do
        if [ -n "${'$'}candidate" ] && [ -x "${'$'}candidate" ]; then
            echo "${'$'}candidate"
            return 0
        fi
    done
    found=$(find /data/adb/modules -maxdepth 4 -type f -name ffmpeg 2>/dev/null | head -n 1)
    if [ -n "${'$'}found" ] && [ -x "${'$'}found" ]; then
        echo "${'$'}found"
        return 0
    fi
    return 1
}

is_loopback_node() {
    node="${'$'}1"
    base="$(basename "${'$'}node")"
    name_file="/sys/class/video4linux/${'$'}base/name"
    if [ -f "${'$'}name_file" ]; then
        n="$(cat "${'$'}name_file" 2>/dev/null | tr 'A-Z' 'a-z')"
        case "${'$'}n" in
            *loopback*|*dummy*|*virtual*|*vcam*|*jrs*) return 0 ;;
            *) return 1 ;;
        esac
    fi
    return 1
}

stop_child() {
    pf="${'$'}1"
    if [ -f "${'$'}pf" ]; then
        cpid="$(cat "${'$'}pf" 2>/dev/null)"
        if [ -n "${'$'}cpid" ] && kill -0 "${'$'}cpid" 2>/dev/null; then
            kill "${'$'}cpid" 2>/dev/null
            sleep 0.15
            kill -9 "${'$'}cpid" 2>/dev/null
        fi
        rm -f "${'$'}pf"
    fi
}

cleanup() {
    stop_child "${'$'}FFMPEG_PID_FILE"
    stop_child "${'$'}AUDIO_PID_FILE"
    rm -f "${'$'}PID_FILE"
    log "Daemon stopped"
    exit 0
}

trap cleanup INT TERM HUP EXIT
echo $$ > "${'$'}PID_FILE"
log "Started JRS V CAM daemon pid=$$ (uid=$(id -u))"

LAST_SIG=""
LAST_TOP_PKG=""
FFMPEG_BIN="$(find_ffmpeg)"
[ -n "${'$'}FFMPEG_BIN" ] && log "Using ffmpeg: ${'$'}FFMPEG_BIN" || log "ffmpeg not found yet"

resolve_top_pkg() {
    dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity=|mResumedActivity:' | sed -n 's/.* \([a-zA-Z0-9._]*\)\/.*/\1/p'
}

pkg_is_targeted() {
    pkg="${'$'}1"
    if [ "${'$'}VCAM_ALLOW_ALL" = "1" ]; then
        return 0
    fi
    if [ -z "${'$'}pkg" ] || [ -z "${'$'}VCAM_TARGET_PKGS" ]; then
        return 1
    fi
    case ",${'$'}VCAM_TARGET_PKGS," in
        *",${'$'}pkg,"*) return 0 ;;
        *) return 1 ;;
    esac
}

build_vf_filter() {
    rot="${'$'}1"
    mir="${'$'}2"
    tw="${'$'}3"
    th="${'$'}4"
    spd="${'$'}5"
    vf="scale=${'$'}tw:${'$'}th:force_original_aspect_ratio=increase,crop=${'$'}tw:${'$'}th"
    case "${'$'}spd" in
        0.5*) vf="setpts=2.0*PTS,${'$'}vf" ;;
        1.5*) vf="setpts=0.667*PTS,${'$'}vf" ;;
        2*) vf="setpts=0.5*PTS,${'$'}vf" ;;
    esac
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
        log "Preset applied: ${'$'}pkg (vcam=${'$'}p_virt audio=${'$'}p_aud mic=${'$'}p_mic rot=${'$'}p_rot)"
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
        . "${'$'}CFG"
    else
        sleep 1
        continue
    fi

    [ -z "${'$'}FFMPEG_BIN" ] && FFMPEG_BIN="$(find_ffmpeg)"

    TOP_PKG="$(resolve_top_pkg)"
    if [ -n "${'$'}TOP_PKG" ] && [ "${'$'}TOP_PKG" != "${'$'}LAST_TOP_PKG" ]; then
        LAST_TOP_PKG="${'$'}TOP_PKG"
        apply_preset_for_pkg "${'$'}TOP_PKG"
    fi

    TARGET_ACTIVE=1
    if [ -n "${'$'}TOP_PKG" ] && [ "${'$'}TOP_PKG" != "${VirtualCamConstants.MODULE_PACKAGE}" ]; then
        if ! pkg_is_targeted "${'$'}TOP_PKG"; then
            TARGET_ACTIVE=0
        fi
    fi

    SIG="${'$'}VCAM_ENABLED|${'$'}VCAM_BYPASS|${'$'}TARGET_ACTIVE|${'$'}VCAM_METHOD|${'$'}VCAM_MEDIA_PATH|${'$'}VCAM_MEDIA_KIND|${'$'}VCAM_V4L2_NODE|${'$'}VCAM_ALSA_NODE|${'$'}VCAM_VIDEO_AUDIO|${'$'}VCAM_MAIN_MIC|${'$'}VCAM_LOOP|${'$'}VCAM_MIRROR|${'$'}VCAM_ROTATION|${'$'}VCAM_SPEED|${'$'}VCAM_TARGET_WIDTH|${'$'}VCAM_TARGET_HEIGHT|${'$'}VCAM_TARGET_FPS|${'$'}VCAM_UPDATED_AT"

    if [ "${'$'}SIG" != "${'$'}LAST_SIG" ]; then
        LAST_SIG="${'$'}SIG"
        stop_child "${'$'}FFMPEG_PID_FILE"
        stop_child "${'$'}AUDIO_PID_FILE"

        if [ "${'$'}VCAM_ENABLED" = "1" ] && [ "${'$'}VCAM_BYPASS" != "1" ] && [ "${'$'}TARGET_ACTIVE" = "1" ] && [ -n "${'$'}VCAM_MEDIA_PATH" ] && [ -f "${'$'}VCAM_MEDIA_PATH" ]; then
            chmod 644 "${'$'}VCAM_MEDIA_PATH" 2>/dev/null
            chcon u:object_r:shell_data_file:s0 "${'$'}VCAM_MEDIA_PATH" 2>/dev/null

            if [ "${'$'}VCAM_METHOD" = "v4l2_loopback" ] || [ "${'$'}VCAM_METHOD" = "alsa_audio" ]; then
                if [ -e "${'$'}VCAM_V4L2_NODE" ]; then
                    if is_loopback_node "${'$'}VCAM_V4L2_NODE"; then
                        chmod 666 "${'$'}VCAM_V4L2_NODE" 2>/dev/null
                        chcon u:object_r:video_device:s0 "${'$'}VCAM_V4L2_NODE" 2>/dev/null
                        if [ -n "${'$'}FFMPEG_BIN" ]; then
                            VF="$(build_vf_filter "${'$'}VCAM_ROTATION" "${'$'}VCAM_MIRROR" "${'$'}VCAM_TARGET_WIDTH" "${'$'}VCAM_TARGET_HEIGHT" "${'$'}VCAM_SPEED")"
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
                            log "Live stream -> ${'$'}VCAM_V4L2_NODE (${'$'}VCAM_TARGET_WIDTH x ${'$'}VCAM_TARGET_HEIGHT @ ${'$'}VCAM_TARGET_FPS fps, speed=${'$'}VCAM_SPEED, pid=$!)"
                        else
                            log "ERROR: ffmpeg binary missing — install ffmpeg to stream into ${'$'}VCAM_V4L2_NODE"
                        fi
                    else
                        log "SAFEGUARD: Refused writing to non-loopback node ${'$'}VCAM_V4L2_NODE"
                    fi
                else
                    log "No v4l2loopback node at ${'$'}VCAM_V4L2_NODE (media staged only)"
                fi
            else
                log "Stage mode ready: ${'$'}VCAM_MEDIA_PATH (${'$'}VCAM_TARGET_WIDTH x ${'$'}VCAM_TARGET_HEIGHT @ ${'$'}VCAM_TARGET_FPS fps)"
            fi

            if [ "${'$'}VCAM_METHOD" = "alsa_audio" ] && [ "${'$'}VCAM_VIDEO_AUDIO" = "1" ] && [ "${'$'}VCAM_MEDIA_HAS_AUDIO" = "1" ]; then
                if [ -n "${'$'}FFMPEG_BIN" ] && [ -e "${'$'}VCAM_ALSA_NODE" ]; then
                    "${'$'}FFMPEG_BIN" -loglevel error -re -stream_loop -1 -i "${'$'}VCAM_MEDIA_PATH" -vn -ac 1 -ar 48000 -f s16le "${'$'}VCAM_ALSA_NODE" >> "${'$'}LOG_FILE" 2>&1 &
                    echo $! > "${'$'}AUDIO_PID_FILE"
                    log "Audio stream -> ${'$'}VCAM_ALSA_NODE (pid=$!)"
                else
                    log "Audio waiting for snd-aloop node (${'$'}VCAM_ALSA_NODE) or ffmpeg"
                fi
            fi
        else
            log "Standby (enabled=${'$'}VCAM_ENABLED bypass=${'$'}VCAM_BYPASS target=${'$'}TARGET_ACTIVE)"
        fi
    fi

    sleep 0.7
done
"""
    }

    fun buildMagiskModuleProp(): String = """id=${VirtualCamConstants.MAGISK_MODULE_ID}
name=JRS V CAM Root Engine
version=v2.1
versionCode=3
author=JRS V CAM
description=Boot-persistent direct root virtual camera daemon with V4L2 loopback and SELinux rules.
"""

    fun buildMagiskSepolicyRule(): String = """# Allow cameraserver and apps to access V4L2 loopback video nodes and staged media
allow cameraserver video_device chr_file { read write open ioctl getattr }
allow cameraserver shell_data_file file { read open getattr }
allow untrusted_app video_device chr_file { read write open ioctl getattr }
allow untrusted_app_all video_device chr_file { read write open ioctl getattr }
"""

    fun buildMagiskPostFsDataSh(): String = """#!/system/bin/sh
MODDIR=${'$'}{0%/*}
for ko in "${'$'}MODDIR/v4l2loopback.ko" "/data/local/tmp/v4l2loopback.ko"; do
    if [ -f "${'$'}ko" ]; then
        insmod "${'$'}ko" video_nr=10 card_label="JRS V CAM" exclusive_caps=1 2>/dev/null || true
        break
    fi
done
"""

    fun buildMagiskServiceSh(): String = """#!/system/bin/sh
MODDIR=${'$'}{0%/*}
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done
modprobe v4l2loopback video_nr=10 card_label="JRS V CAM" exclusive_caps=1 2>/dev/null || true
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
