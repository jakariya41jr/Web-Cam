package com.example.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.VirtualCamConstants
import java.io.File
import java.io.FileNotFoundException

/**
 * Exported read-only ContentProvider exposing active media & config for hooked
 * Camera1/Camera2 target apps (WhatsApp, imo, OmeTV, etc.) and receiving live
 * hook heartbeats so JRS V CAM reports real activation status.
 */
class VirtualCamMediaProvider : ContentProvider() {

    companion object {
        private const val CODE_ACTIVE_MEDIA = 1
        private const val CODE_CONFIG = 2

        @Volatile
        var lastHookPackage: String = ""
            private set

        @Volatile
        var lastHookHeartbeatMs: Long = 0L
            private set

        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(VirtualCamConstants.PROVIDER_AUTHORITY, "active_media", CODE_ACTIVE_MEDIA)
            addURI(VirtualCamConstants.PROVIDER_AUTHORITY, "config", CODE_CONFIG)
        }
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "heartbeat") {
            val pkg = extras?.getString("pkg") ?: arg.orEmpty()
            val ts = extras?.getLong("ts") ?: System.currentTimeMillis()
            if (pkg.isNotBlank()) {
                lastHookPackage = pkg
                lastHookHeartbeatMs = ts
                LogCollector.recordEvent("Hook", "Active in $pkg")
                context?.let { ctx ->
                    val repo = VirtualCamRepository(ctx)
                    val curr = repo.loadConfig()
                    if (!curr.lastHookReady) {
                        repo.saveConfig(curr.copy(lastHookReady = true))
                    }
                }
            }
            return Bundle().apply { putBoolean("ok", true) }
        }
        return super.call(method, arg, extras)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        if (uriMatcher.match(uri) != CODE_CONFIG) return null

        val config = VirtualCamRepository(ctx).loadConfig()
        val encodedPresets = VirtualCamRepository.encodeAppPresets(config.appPresets).joinToString(";;")
        val enabledPkgs = config.targetApps.filter { it.isEnabled }.joinToString(",") { it.packageName }
        val columns = arrayOf(
            VirtualCamConstants.KEY_ENABLED,
            VirtualCamConstants.KEY_FORCE_BYPASS,
            VirtualCamConstants.KEY_AUDIO_ENABLED,
            VirtualCamConstants.KEY_MIC_ENABLED,
            VirtualCamConstants.KEY_LOOP_VIDEO,
            VirtualCamConstants.KEY_MIRROR_HORIZONTAL,
            VirtualCamConstants.KEY_ROTATION_DEGREES,
            VirtualCamConstants.KEY_PLAYBACK_SPEED,
            VirtualCamConstants.KEY_ALLOW_ALL_TARGETS,
            VirtualCamConstants.KEY_AUTO_APPLY_PRESETS,
            VirtualCamConstants.KEY_ENABLED_PACKAGES,
            VirtualCamConstants.KEY_APP_PRESETS_SET,
            VirtualCamConstants.KEY_INJECTION_METHOD,
            VirtualCamConstants.KEY_V4L2_DEVICE_PATH,
            VirtualCamConstants.KEY_ALSA_DEVICE_PATH,
            VirtualCamConstants.KEY_MEDIA_KIND,
            VirtualCamConstants.KEY_MEDIA_MIME,
            VirtualCamConstants.KEY_MEDIA_WIDTH,
            VirtualCamConstants.KEY_MEDIA_HEIGHT,
            VirtualCamConstants.KEY_MEDIA_PATH,
            VirtualCamConstants.KEY_MEDIA_UPDATED_AT
        )

        return MatrixCursor(columns).apply {
            addRow(
                arrayOf<Any>(
                    if (config.enabled) 1 else 0,
                    if (config.forceBypass) 1 else 0,
                    if (config.audioEnabled) 1 else 0,
                    if (config.micEnabled) 1 else 0,
                    if (config.loopVideo) 1 else 0,
                    if (config.mirrorHorizontal) 1 else 0,
                    config.rotationDegrees,
                    config.playbackSpeed,
                    if (config.allowAllTargetApps) 1 else 0,
                    if (config.autoApplyPresets) 1 else 0,
                    enabledPkgs,
                    encodedPresets,
                    config.injectionMethod.wireValue,
                    config.v4l2DevicePath,
                    config.alsaDevicePath,
                    config.selectedMedia.kind.wireValue,
                    config.selectedMedia.mimeType,
                    config.selectedMedia.width,
                    config.selectedMedia.height,
                    config.selectedMedia.localFilePath,
                    config.selectedMedia.updatedAtMs
                )
            )
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (uriMatcher.match(uri) != CODE_ACTIVE_MEDIA) {
            throw FileNotFoundException("Unsupported URI: $uri")
        }
        if (mode != "r") {
            throw SecurityException("VirtualCamMediaProvider is strictly read-only")
        }

        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val config = VirtualCamRepository(ctx).loadConfig()
        val mediaFile = resolveSafeMediaFile(ctx.filesDir, config.selectedMedia.localFilePath)
            ?: throw FileNotFoundException("No active virtual camera media selected")

        return ParcelFileDescriptor.open(mediaFile, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun resolveSafeMediaFile(filesDir: File, configuredPath: String): File? {
        val mediaDir = File(filesDir, "virtual_cam_media").canonicalFile
        val candidate = if (configuredPath.isNotBlank()) {
            File(configuredPath).canonicalFile
        } else {
            mediaDir.listFiles()?.firstOrNull { it.name.startsWith("active_media.") }?.canonicalFile
        } ?: return null

        if (!candidate.path.startsWith(mediaDir.path + File.separator)) {
            return null
        }
        return candidate.takeIf { it.exists() && it.isFile }
    }

    override fun getType(uri: Uri): String? {
        val ctx = context ?: return null
        return when (uriMatcher.match(uri)) {
            CODE_ACTIVE_MEDIA -> VirtualCamRepository(ctx).loadConfig().selectedMedia.mimeType.ifBlank {
                "application/octet-stream"
            }
            CODE_CONFIG -> "vnd.android.cursor.item/vnd.${VirtualCamConstants.PROVIDER_AUTHORITY}.config"
            else -> null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
