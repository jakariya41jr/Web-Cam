package com.example.model

enum class MediaKind(val wireValue: String) {
    NONE("none"),
    VIDEO("video"),
    IMAGE("image");

    companion object {
        fun fromWire(value: String?): MediaKind =
            entries.firstOrNull { it.wireValue == value } ?: NONE
    }
}

enum class RootInjectionMethod(
    val wireValue: String,
    val title: String,
    val shortLabel: String,
    val description: String
) {
    V4L2_LOOPBACK(
        wireValue = "v4l2_loopback",
        title = "V4L2 Loopback (/dev/video*)",
        shortLabel = "V4L2",
        description = "Feeds real video/photo frames via root ffmpeg into a kernel v4l2loopback camera node."
    ),
    CAMERA_HAL_STAGING(
        wireValue = "hal_staging",
        title = "Root HAL & Media Staging",
        shortLabel = "HAL Stage",
        description = "Stages active media & config.env to /data/local/tmp/virtualcam with root permissions & SELinux context."
    ),
    ALSA_AUDIO_LOOP(
        wireValue = "alsa_audio",
        title = "V4L2 + ALSA Audio Loopback",
        shortLabel = "V4L2+ALSA",
        description = "Drives both kernel camera node and snd-aloop PCM capture node when available."
    );

    companion object {
        fun fromWire(value: String?): RootInjectionMethod =
            entries.firstOrNull { it.wireValue == value } ?: CAMERA_HAL_STAGING
    }
}

data class RootEnvironmentInfo(
    val probed: Boolean = false,
    val rootGranted: Boolean = false,
    val rootManager: String = "Checking...",
    val rootVersion: String = "",
    val uidLine: String = "",
    val selinuxMode: String = "Unknown",
    val daemonRunning: Boolean = false,
    val daemonPid: Int? = null,
    val ffmpegAvailable: Boolean = false,
    val tinyplayAvailable: Boolean = false,
    val v4l2Nodes: List<String> = emptyList(),
    val alsaCaptureNodes: List<String> = emptyList(),
    val magiskModuleInstalled: Boolean = false,
    val activeStagedPath: String = "",
    val lastProbeAtMs: Long = 0L,
    val lastError: String? = null
) {
    val hasV4l2Loopback: Boolean get() = v4l2Nodes.isNotEmpty()
    val hasAlsaLoopback: Boolean get() = alsaCaptureNodes.isNotEmpty()
}

data class TargetAppScope(
    val packageName: String,
    val displayName: String,
    val category: String,
    val isEnabled: Boolean,
    val isBuiltIn: Boolean = true
)

data class AppPreset(
    val packageName: String,
    val virtualModeEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val micEnabled: Boolean = true,
    val loopVideo: Boolean = true,
    val mirrorHorizontal: Boolean = false,
    val rotationDegrees: Int = 0
)

data class VideoPreCheckWarning(
    val title: String,
    val detail: String,
    val isSevere: Boolean = false
)

data class SelectedMediaInfo(
    val kind: MediaKind = MediaKind.NONE,
    val displayName: String = "",
    val localFilePath: String = "",
    val sourceUriString: String = "",
    val mimeType: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val fps: Float = 0f,
    val videoCodec: String = "",
    val audioCodec: String = "",
    val hasAudioTrack: Boolean = false,
    val audioSampleRate: Int = 0,
    val videoRotationDegrees: Int = 0,
    val updatedAtMs: Long = 0L
) {
    val hasMedia: Boolean
        get() = kind != MediaKind.NONE && localFilePath.isNotBlank()

    fun buildPreCheckWarnings(): List<VideoPreCheckWarning> {
        if (!hasMedia || kind != MediaKind.VIDEO) return emptyList()
        val warnings = mutableListOf<VideoPreCheckWarning>()

        if (!hasAudioTrack) {
            warnings += VideoPreCheckWarning(
                title = "No Audio Track Found",
                detail = "Selected video has no audio stream. Video Audio injection will remain silent.",
                isSevere = false
            )
        }
        val maxDim = maxOf(width, height)
        if (maxDim > 1920) {
            warnings += VideoPreCheckWarning(
                title = "High Resolution (${width}×${height})",
                detail = "Above 1080p can stall ffmpeg/V4L2 or WebRTC encoders. 720p or 1080p MP4 is recommended.",
                isSevere = true
            )
        } else if (width > 0 && height > 0 && (width % 2 != 0 || height % 2 != 0)) {
            warnings += VideoPreCheckWarning(
                title = "Odd Dimensions (${width}×${height})",
                detail = "YUV420 pipelines require even width/height; frames will be padded/scaled.",
                isSevere = false
            )
        }
        if (videoCodec.isNotBlank() &&
            !videoCodec.contains("avc", ignoreCase = true) &&
            !videoCodec.contains("h264", ignoreCase = true)
        ) {
            warnings += VideoPreCheckWarning(
                title = "Non-H.264 Codec ($videoCodec)",
                detail = "H.264/AVC (.mp4) gives lowest CPU overhead for root ffmpeg/V4L2 streaming.",
                isSevere = false
            )
        }
        if (fps > 0f && (fps < 12f || fps > 45f)) {
            warnings += VideoPreCheckWarning(
                title = "Unusual Frame Rate (${fps.toInt()} fps)",
                detail = "Target video call apps expect 24–30 fps for stable pacing.",
                isSevere = false
            )
        }
        if (videoRotationDegrees != 0) {
            warnings += VideoPreCheckWarning(
                title = "Embedded Video Rotation (${videoRotationDegrees}°)",
                detail = "If preview appears sideways in calls, adjust Sensor Orientation to compensate.",
                isSevere = false
            )
        }
        return warnings
    }
}

data class VirtualCamConfig(
    val enabled: Boolean = false,
    val forceBypass: Boolean = false,
    val audioEnabled: Boolean = true,
    val micEnabled: Boolean = true,
    val loopVideo: Boolean = true,
    val mirrorHorizontal: Boolean = false,
    val rotationDegrees: Int = 0,
    val allowAllTargetApps: Boolean = true,
    val autoApplyPresets: Boolean = true,
    val overlayRunning: Boolean = false,
    val injectionMethod: RootInjectionMethod = RootInjectionMethod.CAMERA_HAL_STAGING,
    val v4l2DevicePath: String = "/dev/video10",
    val alsaDevicePath: String = "/dev/snd/pcmC0D0p",
    val targetWidth: Int = 1280,
    val targetHeight: Int = 720,
    val targetFps: Int = 30,
    val selectedMedia: SelectedMediaInfo = SelectedMediaInfo(),
    val targetApps: List<TargetAppScope> = VirtualCamConstants.defaultTargetApps,
    val appPresets: Map<String, AppPreset> = emptyMap()
) {
    val isEffectivelyArmed: Boolean
        get() = enabled && !forceBypass && selectedMedia.hasMedia
}

object VirtualCamConstants {
    const val MODULE_PACKAGE = "com.aistudio.virtualcam.xkpzqm"
    const val PREFS_NAME = "virtualcam_root_prefs"
    const val PROVIDER_AUTHORITY = "$MODULE_PACKAGE.provider"
    const val ACTIVE_MEDIA_URI = "content://$PROVIDER_AUTHORITY/active_media"
    const val ACTIVE_CONFIG_URI = "content://$PROVIDER_AUTHORITY/config"
    const val ACTION_CONFIG_CHANGED = "$MODULE_PACKAGE.ACTION_CONFIG_CHANGED"

    // Direct Root Filesystem Staging Paths
    const val ROOT_WORK_DIR = "/data/local/tmp/virtualcam"
    const val ROOT_CONFIG_FILE = "$ROOT_WORK_DIR/config.env"
    const val ROOT_PRESETS_FILE = "$ROOT_WORK_DIR/presets.conf"
    const val ROOT_ACTIVE_PRESET_FILE = "$ROOT_WORK_DIR/active_preset.env"
    const val ROOT_DAEMON_SCRIPT = "$ROOT_WORK_DIR/vcam_root_daemon.sh"
    const val ROOT_DAEMON_PID_FILE = "$ROOT_WORK_DIR/vcam_root_daemon.pid"
    const val ROOT_FFMPEG_PID_FILE = "$ROOT_WORK_DIR/vcam_ffmpeg.pid"
    const val ROOT_AUDIO_PID_FILE = "$ROOT_WORK_DIR/vcam_audio.pid"
    const val ROOT_DAEMON_LOG_FILE = "$ROOT_WORK_DIR/vcam_root_daemon.log"
    const val ROOT_STAGED_MEDIA_PREFIX = "active_media."
    const val MAGISK_MODULE_ID = "virtualcam_root"
    const val MAGISK_MODULE_DIR = "/data/adb/modules/$MAGISK_MODULE_ID"

    // Preference Keys
    const val KEY_ENABLED = "enabled"
    const val KEY_FORCE_BYPASS = "force_bypass"
    const val KEY_AUDIO_ENABLED = "audio_enabled"
    const val KEY_MIC_ENABLED = "mic_enabled"
    const val KEY_LOOP_VIDEO = "loop_video"
    const val KEY_MIRROR_HORIZONTAL = "mirror_horizontal"
    const val KEY_ROTATION_DEGREES = "rotation_degrees"
    const val KEY_ALLOW_ALL_TARGETS = "allow_all_target_apps"
    const val KEY_AUTO_APPLY_PRESETS = "auto_apply_presets"
    const val KEY_OVERLAY_RUNNING = "overlay_running"
    const val KEY_INJECTION_METHOD = "injection_method"
    const val KEY_V4L2_DEVICE_PATH = "v4l2_device_path"
    const val KEY_ALSA_DEVICE_PATH = "alsa_device_path"
    const val KEY_TARGET_WIDTH = "target_width"
    const val KEY_TARGET_HEIGHT = "target_height"
    const val KEY_TARGET_FPS = "target_fps"
    const val KEY_MEDIA_KIND = "media_kind"
    const val KEY_MEDIA_NAME = "media_name"
    const val KEY_MEDIA_PATH = "media_path"
    const val KEY_MEDIA_URI = "media_uri"
    const val KEY_MEDIA_MIME = "media_mime"
    const val KEY_MEDIA_WIDTH = "media_width"
    const val KEY_MEDIA_HEIGHT = "media_height"
    const val KEY_MEDIA_DURATION = "media_duration_ms"
    const val KEY_MEDIA_SIZE = "media_size_bytes"
    const val KEY_MEDIA_FPS = "media_fps"
    const val KEY_MEDIA_VIDEO_CODEC = "media_video_codec"
    const val KEY_MEDIA_AUDIO_CODEC = "media_audio_codec"
    const val KEY_MEDIA_HAS_AUDIO = "media_has_audio"
    const val KEY_MEDIA_AUDIO_RATE = "media_audio_rate"
    const val KEY_MEDIA_ROTATION = "media_video_rotation"
    const val KEY_MEDIA_UPDATED_AT = "media_updated_at_ms"
    const val KEY_ENABLED_PACKAGES = "enabled_target_packages"
    const val KEY_CUSTOM_PACKAGES = "custom_target_packages"
    const val KEY_APP_PRESETS_SET = "app_presets_entries"

    val defaultTargetApps = listOf(
        TargetAppScope("com.whatsapp", "WhatsApp", "Messaging", isEnabled = true),
        TargetAppScope("com.imo.android.imoim", "imo", "Video Call", isEnabled = true),
        TargetAppScope("omegle.tv", "OmeTV", "Video Chat", isEnabled = true),
        TargetAppScope("com.facebook.orca", "Messenger", "Messaging", isEnabled = true),
        TargetAppScope("com.instagram.android", "Instagram", "Social", isEnabled = true),
        TargetAppScope("org.telegram.messenger", "Telegram", "Messaging", isEnabled = true),
        TargetAppScope("com.snapchat.android", "Snapchat", "Social", isEnabled = false),
        TargetAppScope("com.discord", "Discord", "Voice & Video", isEnabled = false),
        TargetAppScope("com.google.android.apps.tachyon", "Google Meet", "Conferencing", isEnabled = false),
        TargetAppScope("com.android.camera", "AOSP Camera", "System", isEnabled = true),
        TargetAppScope("com.google.android.GoogleCamera", "Pixel Camera", "System", isEnabled = true)
    )
}
