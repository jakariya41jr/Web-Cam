package com.example.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.example.model.AppPreset
import com.example.model.MediaKind
import com.example.model.RootInjectionMethod
import com.example.model.SelectedMediaInfo
import com.example.model.TargetAppScope
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class VirtualCamRepository(private val context: Context) {

    private val mediaDirectory: File
        get() = File(context.filesDir, "virtual_cam_media").apply {
            if (!exists()) mkdirs()
        }

    private fun openPreferences(): SharedPreferences {
        return context.getSharedPreferences(VirtualCamConstants.PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun loadConfig(): VirtualCamConfig {
        val prefs = openPreferences()

        val mediaPath = prefs.getString(VirtualCamConstants.KEY_MEDIA_PATH, "").orEmpty()
        val rawKind = MediaKind.fromWire(prefs.getString(VirtualCamConstants.KEY_MEDIA_KIND, null))
        val validMediaExists = mediaPath.isNotBlank() && File(mediaPath).exists()

        val selectedMedia = if (validMediaExists && rawKind != MediaKind.NONE) {
            SelectedMediaInfo(
                kind = rawKind,
                displayName = prefs.getString(VirtualCamConstants.KEY_MEDIA_NAME, "Selected Media").orEmpty(),
                localFilePath = mediaPath,
                sourceUriString = prefs.getString(VirtualCamConstants.KEY_MEDIA_URI, "").orEmpty(),
                mimeType = prefs.getString(VirtualCamConstants.KEY_MEDIA_MIME, "").orEmpty(),
                width = prefs.getInt(VirtualCamConstants.KEY_MEDIA_WIDTH, 0),
                height = prefs.getInt(VirtualCamConstants.KEY_MEDIA_HEIGHT, 0),
                durationMs = prefs.getLong(VirtualCamConstants.KEY_MEDIA_DURATION, 0L),
                sizeBytes = prefs.getLong(VirtualCamConstants.KEY_MEDIA_SIZE, 0L),
                fps = prefs.getFloat(VirtualCamConstants.KEY_MEDIA_FPS, 0f),
                videoCodec = prefs.getString(VirtualCamConstants.KEY_MEDIA_VIDEO_CODEC, "").orEmpty(),
                audioCodec = prefs.getString(VirtualCamConstants.KEY_MEDIA_AUDIO_CODEC, "").orEmpty(),
                hasAudioTrack = prefs.getBoolean(VirtualCamConstants.KEY_MEDIA_HAS_AUDIO, false),
                audioSampleRate = prefs.getInt(VirtualCamConstants.KEY_MEDIA_AUDIO_RATE, 0),
                videoRotationDegrees = prefs.getInt(VirtualCamConstants.KEY_MEDIA_ROTATION, 0),
                updatedAtMs = prefs.getLong(VirtualCamConstants.KEY_MEDIA_UPDATED_AT, 0L)
            )
        } else {
            SelectedMediaInfo()
        }

        val defaultEnabledSet = VirtualCamConstants.defaultTargetApps
            .filter { it.isEnabled }
            .map { it.packageName }
            .toSet()

        val enabledPackages = prefs.getStringSet(
            VirtualCamConstants.KEY_ENABLED_PACKAGES,
            defaultEnabledSet
        ) ?: defaultEnabledSet

        val customPackages = prefs.getStringSet(
            VirtualCamConstants.KEY_CUSTOM_PACKAGES,
            emptySet()
        ) ?: emptySet()

        val builtInTargets = VirtualCamConstants.defaultTargetApps.map { scope ->
            scope.copy(isEnabled = enabledPackages.contains(scope.packageName))
        }
        val builtInPkgNames = builtInTargets.map { it.packageName }.toSet()
        val customTargets = customPackages
            .filter { it.isNotBlank() && !builtInPkgNames.contains(it) }
            .sorted()
            .map { pkg ->
                TargetAppScope(
                    packageName = pkg,
                    displayName = pkg.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() },
                    category = "Custom",
                    isEnabled = enabledPackages.contains(pkg),
                    isBuiltIn = false
                )
            }

        val presets = decodeAppPresets(
            prefs.getStringSet(VirtualCamConstants.KEY_APP_PRESETS_SET, emptySet()).orEmpty()
        )

        return VirtualCamConfig(
            enabled = prefs.getBoolean(VirtualCamConstants.KEY_ENABLED, false),
            forceBypass = prefs.getBoolean(VirtualCamConstants.KEY_FORCE_BYPASS, false),
            audioEnabled = prefs.getBoolean(VirtualCamConstants.KEY_AUDIO_ENABLED, true),
            micEnabled = prefs.getBoolean(VirtualCamConstants.KEY_MIC_ENABLED, true),
            loopVideo = prefs.getBoolean(VirtualCamConstants.KEY_LOOP_VIDEO, true),
            mirrorHorizontal = prefs.getBoolean(VirtualCamConstants.KEY_MIRROR_HORIZONTAL, false),
            rotationDegrees = prefs.getInt(VirtualCamConstants.KEY_ROTATION_DEGREES, 0),
            playbackSpeed = prefs.getFloat(VirtualCamConstants.KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
            allowAllTargetApps = prefs.getBoolean(VirtualCamConstants.KEY_ALLOW_ALL_TARGETS, true),
            autoApplyPresets = prefs.getBoolean(VirtualCamConstants.KEY_AUTO_APPLY_PRESETS, true),
            overlayRunning = prefs.getBoolean(VirtualCamConstants.KEY_OVERLAY_RUNNING, false),
            lastHookReady = prefs.getBoolean(VirtualCamConstants.KEY_LAST_HOOK_READY, false),
            injectionMethod = RootInjectionMethod.fromWire(
                prefs.getString(VirtualCamConstants.KEY_INJECTION_METHOD, null)
            ),
            v4l2DevicePath = prefs.getString(VirtualCamConstants.KEY_V4L2_DEVICE_PATH, "/dev/video10")
                .orEmpty()
                .ifBlank { "/dev/video10" },
            alsaDevicePath = prefs.getString(VirtualCamConstants.KEY_ALSA_DEVICE_PATH, "/dev/snd/pcmC0D0p")
                .orEmpty()
                .ifBlank { "/dev/snd/pcmC0D0p" },
            targetWidth = prefs.getInt(VirtualCamConstants.KEY_TARGET_WIDTH, 1280).coerceAtLeast(320),
            targetHeight = prefs.getInt(VirtualCamConstants.KEY_TARGET_HEIGHT, 720).coerceAtLeast(240),
            targetFps = prefs.getInt(VirtualCamConstants.KEY_TARGET_FPS, 30).coerceIn(15, 60),
            selectedMedia = selectedMedia,
            targetApps = builtInTargets + customTargets,
            appPresets = presets
        )
    }

    fun saveConfig(config: VirtualCamConfig): VirtualCamConfig {
        val prefs = openPreferences()
        val enabledSet = config.targetApps.filter { it.isEnabled }.map { it.packageName }.toSet()
        val customSet = config.targetApps.filter { !it.isBuiltIn }.map { it.packageName }.toSet()
        val presetSet = encodeAppPresets(config.appPresets)

        prefs.edit().apply {
            putBoolean(VirtualCamConstants.KEY_ENABLED, config.enabled)
            putBoolean(VirtualCamConstants.KEY_FORCE_BYPASS, config.forceBypass)
            putBoolean(VirtualCamConstants.KEY_AUDIO_ENABLED, config.audioEnabled)
            putBoolean(VirtualCamConstants.KEY_MIC_ENABLED, config.micEnabled)
            putBoolean(VirtualCamConstants.KEY_LOOP_VIDEO, config.loopVideo)
            putBoolean(VirtualCamConstants.KEY_MIRROR_HORIZONTAL, config.mirrorHorizontal)
            putInt(VirtualCamConstants.KEY_ROTATION_DEGREES, config.rotationDegrees)
            putFloat(VirtualCamConstants.KEY_PLAYBACK_SPEED, config.playbackSpeed)
            putBoolean(VirtualCamConstants.KEY_ALLOW_ALL_TARGETS, config.allowAllTargetApps)
            putBoolean(VirtualCamConstants.KEY_AUTO_APPLY_PRESETS, config.autoApplyPresets)
            putBoolean(VirtualCamConstants.KEY_OVERLAY_RUNNING, config.overlayRunning)
            putBoolean(VirtualCamConstants.KEY_LAST_HOOK_READY, config.lastHookReady)
            putString(VirtualCamConstants.KEY_INJECTION_METHOD, config.injectionMethod.wireValue)
            putString(VirtualCamConstants.KEY_V4L2_DEVICE_PATH, config.v4l2DevicePath)
            putString(VirtualCamConstants.KEY_ALSA_DEVICE_PATH, config.alsaDevicePath)
            putInt(VirtualCamConstants.KEY_TARGET_WIDTH, config.targetWidth)
            putInt(VirtualCamConstants.KEY_TARGET_HEIGHT, config.targetHeight)
            putInt(VirtualCamConstants.KEY_TARGET_FPS, config.targetFps)

            putString(VirtualCamConstants.KEY_MEDIA_KIND, config.selectedMedia.kind.wireValue)
            putString(VirtualCamConstants.KEY_MEDIA_NAME, config.selectedMedia.displayName)
            putString(VirtualCamConstants.KEY_MEDIA_PATH, config.selectedMedia.localFilePath)
            putString(VirtualCamConstants.KEY_MEDIA_URI, config.selectedMedia.sourceUriString)
            putString(VirtualCamConstants.KEY_MEDIA_MIME, config.selectedMedia.mimeType)
            putInt(VirtualCamConstants.KEY_MEDIA_WIDTH, config.selectedMedia.width)
            putInt(VirtualCamConstants.KEY_MEDIA_HEIGHT, config.selectedMedia.height)
            putLong(VirtualCamConstants.KEY_MEDIA_DURATION, config.selectedMedia.durationMs)
            putLong(VirtualCamConstants.KEY_MEDIA_SIZE, config.selectedMedia.sizeBytes)
            putFloat(VirtualCamConstants.KEY_MEDIA_FPS, config.selectedMedia.fps)
            putString(VirtualCamConstants.KEY_MEDIA_VIDEO_CODEC, config.selectedMedia.videoCodec)
            putString(VirtualCamConstants.KEY_MEDIA_AUDIO_CODEC, config.selectedMedia.audioCodec)
            putBoolean(VirtualCamConstants.KEY_MEDIA_HAS_AUDIO, config.selectedMedia.hasAudioTrack)
            putInt(VirtualCamConstants.KEY_MEDIA_AUDIO_RATE, config.selectedMedia.audioSampleRate)
            putInt(VirtualCamConstants.KEY_MEDIA_ROTATION, config.selectedMedia.videoRotationDegrees)
            putLong(VirtualCamConstants.KEY_MEDIA_UPDATED_AT, config.selectedMedia.updatedAtMs)

            putStringSet(VirtualCamConstants.KEY_ENABLED_PACKAGES, enabledSet)
            putStringSet(VirtualCamConstants.KEY_CUSTOM_PACKAGES, customSet)
            putStringSet(VirtualCamConstants.KEY_APP_PRESETS_SET, presetSet)
            commit()
        }

        runCatching {
            context.contentResolver.notifyChange(Uri.parse(VirtualCamConstants.ACTIVE_CONFIG_URI), null)
        }
        runCatching {
            val intent = Intent(VirtualCamConstants.ACTION_CONFIG_CHANGED).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
        }

        return config
    }

    suspend fun importMedia(uri: Uri, hintKind: MediaKind? = null): Result<SelectedMediaInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val mimeType = resolver.getType(uri).orEmpty()
                val detectedKind = when {
                    mimeType.startsWith("video/") -> MediaKind.VIDEO
                    mimeType.startsWith("image/") -> MediaKind.IMAGE
                    hintKind != null && hintKind != MediaKind.NONE -> hintKind
                    else -> {
                        val lower = uri.toString().lowercase()
                        if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") || lower.endsWith(".webm")) {
                            MediaKind.VIDEO
                        } else {
                            MediaKind.IMAGE
                        }
                    }
                }

                var displayName = if (detectedKind == MediaKind.VIDEO) "virtual_video.mp4" else "virtual_photo.jpg"
                var reportedSize = 0L

                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }

                val extension = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType)
                    ?.takeIf { it.isNotBlank() }
                    ?: displayName.substringAfterLast('.', if (detectedKind == MediaKind.VIDEO) "mp4" else "jpg")

                mediaDirectory.listFiles()?.forEach { oldFile ->
                    if (oldFile.name.startsWith("active_media.")) {
                        oldFile.delete()
                    }
                }

                val destFile = File(mediaDirectory, "active_media.$extension")
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                } ?: error("Unable to open selected media stream")

                destFile.setReadable(true, false)

                val actualSize = if (destFile.length() > 0L) destFile.length() else reportedSize
                var width = 0
                var height = 0
                var durationMs = 0L
                var fps = 0f
                var videoCodec = ""
                var audioCodec = ""
                var hasAudioTrack = false
                var audioSampleRate = 0
                var videoRotation = 0

                if (detectedKind == MediaKind.VIDEO) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(destFile.absolutePath)
                        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        videoRotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        hasAudioTrack = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)?.equals("yes", true) == true
                        fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
                        if (fps <= 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && durationMs > 0L) {
                            val frameCount = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0L
                            if (frameCount > 0L) {
                                fps = (frameCount * 1000f) / durationMs.toFloat()
                            }
                        }
                    } finally {
                        runCatching { retriever.release() }
                    }

                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(destFile.absolutePath)
                        for (i in 0 until extractor.trackCount) {
                            val fmt = extractor.getTrackFormat(i)
                            val trackMime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                            if (trackMime.startsWith("video/") && videoCodec.isBlank()) {
                                videoCodec = trackMime
                                if (fps <= 0f && fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                    fps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                                        .getOrElse {
                                            runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f)
                                        }
                                }
                            } else if (trackMime.startsWith("audio/") && (!hasAudioTrack || audioCodec.isBlank())) {
                                hasAudioTrack = true
                                audioCodec = trackMime
                                if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    audioSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                            }
                        }
                    } catch (_: Throwable) {
                        // Best-effort MediaExtractor inspection
                    } finally {
                        runCatching { extractor.release() }
                    }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(destFile.absolutePath, opts)
                    width = opts.outWidth.coerceAtLeast(0)
                    height = opts.outHeight.coerceAtLeast(0)
                }

                val effectiveMime = mimeType.ifBlank {
                    if (detectedKind == MediaKind.VIDEO) "video/mp4" else "image/jpeg"
                }

                SelectedMediaInfo(
                    kind = detectedKind,
                    displayName = displayName,
                    localFilePath = destFile.absolutePath,
                    sourceUriString = uri.toString(),
                    mimeType = effectiveMime,
                    width = width,
                    height = height,
                    durationMs = durationMs,
                    sizeBytes = actualSize,
                    fps = fps,
                    videoCodec = videoCodec,
                    audioCodec = audioCodec,
                    hasAudioTrack = hasAudioTrack,
                    audioSampleRate = audioSampleRate,
                    videoRotationDegrees = videoRotation,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }

    suspend fun clearPersistedMedia() = withContext(Dispatchers.IO) {
        mediaDirectory.listFiles()?.forEach { file ->
            if (file.name.startsWith("active_media.")) {
                file.delete()
            }
        }
    }

    companion object {
        fun encodeAppPresets(presets: Map<String, AppPreset>): Set<String> {
            return presets.values.map { p ->
                "${p.packageName}|${if (p.virtualModeEnabled) 1 else 0}|${if (p.audioEnabled) 1 else 0}|${if (p.micEnabled) 1 else 0}|${if (p.loopVideo) 1 else 0}|${if (p.mirrorHorizontal) 1 else 0}|${p.rotationDegrees}"
            }.toSet()
        }

        fun decodeAppPresets(entries: Set<String>): Map<String, AppPreset> {
            val map = linkedMapOf<String, AppPreset>()
            for (raw in entries) {
                val parts = raw.split('|')
                if (parts.size < 7) continue
                val pkg = parts[0].trim()
                if (pkg.isBlank()) continue
                map[pkg] = AppPreset(
                    packageName = pkg,
                    virtualModeEnabled = parts[1] == "1",
                    audioEnabled = parts[2] == "1",
                    micEnabled = parts[3] == "1",
                    loopVideo = parts[4] == "1",
                    mirrorHorizontal = parts[5] == "1",
                    rotationDegrees = parts[6].toIntOrNull() ?: 0
                )
            }
            return map
        }
    }
}
