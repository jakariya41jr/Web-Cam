package com.example.xposed

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.example.model.MediaKind
import com.example.model.VirtualCamConstants
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.io.FileOutputStream

data class HookRuntimeConfig(
    val enabled: Boolean = false,
    val forceBypass: Boolean = false,
    val audioEnabled: Boolean = true,
    val micEnabled: Boolean = true,
    val loopVideo: Boolean = true,
    val mirrorHorizontal: Boolean = false,
    val rotationDegrees: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val allowAllTargetApps: Boolean = true,
    val enabledPackages: Set<String> = emptySet(),
    val mediaKind: MediaKind = MediaKind.NONE,
    val localCachedMediaPath: String = "",
    val updatedAtMs: Long = 0L,
    val hasMedia: Boolean = false
) {
    val shouldInject: Boolean
        get() = enabled && !forceBypass && hasMedia && localCachedMediaPath.isNotBlank()
}

/**
 * Dual-path config & media bridge inside hooked target processes:
 * 1. ContentProvider (content://com.jrs.vcam.provider) — works across UIDs on Android 11-15+
 * 2. XSharedPreferences fallback
 * 3. Root-staged /data/local/tmp/jrs_vcam/config.env fallback
 */
object HookConfigBridge {

    private const val TAG = "[JRS-VCAM]"
    private const val CACHE_TTL_MS = 1_200L

    @Volatile
    private var lastFetchMs = 0L

    @Volatile
    private var cachedConfig = HookRuntimeConfig()

    @Volatile
    private var cachedMediaUpdatedAt = -1L

    @Volatile
    private var cachedLocalPath = ""

    @Volatile
    private var appContextRef: Context? = null

    fun resolveAppContext(): Context? {
        appContextRef?.let { return it }
        return runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val currentApp = activityThreadClass.getMethod("currentApplication").invoke(null) as? Application
            currentApp?.applicationContext?.also { appContextRef = it }
        }.getOrNull()
    }

    fun sendHeartbeat(packageName: String) {
        val ctx = resolveAppContext() ?: return
        runCatching {
            val extras = Bundle().apply {
                putString("pkg", packageName)
                putLong("ts", System.currentTimeMillis())
            }
            ctx.contentResolver.call(
                Uri.parse(VirtualCamConstants.ACTIVE_CONFIG_URI),
                "heartbeat",
                packageName,
                extras
            )
        }
    }

    fun isPackageAllowed(packageName: String, cfg: HookRuntimeConfig): Boolean {
        if (cfg.allowAllTargetApps) return true
        return cfg.enabledPackages.contains(packageName)
    }

    fun readConfig(forceRefresh: Boolean = false): HookRuntimeConfig {
        val now = System.currentTimeMillis()
        if (!forceRefresh && now - lastFetchMs < CACHE_TTL_MS) {
            return cachedConfig
        }
        lastFetchMs = now

        val ctx = resolveAppContext()
        val parsed = tryReadFromProvider(ctx)
            ?: tryReadFromXPrefs(ctx)
            ?: tryReadFromRootConfigFile(ctx)
            ?: cachedConfig

        cachedConfig = parsed
        return parsed
    }

    private fun tryReadFromProvider(ctx: Context?): HookRuntimeConfig? {
        if (ctx == null) return null
        return runCatching {
            ctx.contentResolver.query(
                Uri.parse(VirtualCamConstants.ACTIVE_CONFIG_URI),
                null,
                null,
                null,
                null
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                fun boolCol(name: String, def: Boolean): Boolean {
                    val idx = c.getColumnIndex(name)
                    return if (idx >= 0) c.getInt(idx) == 1 else def
                }
                fun intCol(name: String, def: Int): Int {
                    val idx = c.getColumnIndex(name)
                    return if (idx >= 0) c.getInt(idx) else def
                }
                fun floatCol(name: String, def: Float): Float {
                    val idx = c.getColumnIndex(name)
                    return if (idx >= 0) c.getFloat(idx) else def
                }
                fun longCol(name: String, def: Long): Long {
                    val idx = c.getColumnIndex(name)
                    return if (idx >= 0) c.getLong(idx) else def
                }
                fun strCol(name: String): String {
                    val idx = c.getColumnIndex(name)
                    return if (idx >= 0) c.getString(idx).orEmpty() else ""
                }

                val kind = MediaKind.fromWire(strCol(VirtualCamConstants.KEY_MEDIA_KIND))
                val updatedAt = longCol(VirtualCamConstants.KEY_MEDIA_UPDATED_AT, 0L)
                val enabledPkgs = strCol(VirtualCamConstants.KEY_ENABLED_PACKAGES)
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toSet()

                val localPath = if (kind != MediaKind.NONE) {
                    ensureCachedMediaFromProvider(ctx, kind, updatedAt)
                } else {
                    ""
                }

                HookRuntimeConfig(
                    enabled = boolCol(VirtualCamConstants.KEY_ENABLED, false),
                    forceBypass = boolCol(VirtualCamConstants.KEY_FORCE_BYPASS, false),
                    audioEnabled = boolCol(VirtualCamConstants.KEY_AUDIO_ENABLED, true),
                    micEnabled = boolCol(VirtualCamConstants.KEY_MIC_ENABLED, true),
                    loopVideo = boolCol(VirtualCamConstants.KEY_LOOP_VIDEO, true),
                    mirrorHorizontal = boolCol(VirtualCamConstants.KEY_MIRROR_HORIZONTAL, false),
                    rotationDegrees = intCol(VirtualCamConstants.KEY_ROTATION_DEGREES, 0),
                    playbackSpeed = floatCol(VirtualCamConstants.KEY_PLAYBACK_SPEED, 1.0f),
                    allowAllTargetApps = boolCol(VirtualCamConstants.KEY_ALLOW_ALL_TARGETS, true),
                    enabledPackages = enabledPkgs,
                    mediaKind = kind,
                    localCachedMediaPath = localPath,
                    updatedAtMs = updatedAt,
                    hasMedia = localPath.isNotBlank()
                )
            }
        }.getOrNull()
    }

    private fun ensureCachedMediaFromProvider(ctx: Context, kind: MediaKind, updatedAt: Long): String {
        val ext = if (kind == MediaKind.VIDEO) "mp4" else "jpg"
        val cacheFile = File(ctx.cacheDir, "jrs_vcam_media.$ext")
        if (cachedMediaUpdatedAt == updatedAt && cachedLocalPath == cacheFile.absolutePath && cacheFile.exists() && cacheFile.length() > 0L) {
            return cacheFile.absolutePath
        }
        return runCatching {
            val tmpFile = File(ctx.cacheDir, "jrs_vcam_media.$ext.tmp")
            ctx.contentResolver.openInputStream(Uri.parse(VirtualCamConstants.ACTIVE_MEDIA_URI))?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: return@runCatching cachedLocalPath
            if (tmpFile.length() > 0L) {
                tmpFile.renameTo(cacheFile)
                cachedMediaUpdatedAt = updatedAt
                cachedLocalPath = cacheFile.absolutePath
                cacheFile.absolutePath
            } else {
                tmpFile.delete()
                cachedLocalPath
            }
        }.getOrElse {
            cachedLocalPath
        }
    }

    private fun tryReadFromXPrefs(ctx: Context?): HookRuntimeConfig? {
        return runCatching {
            val prefs = XSharedPreferences(VirtualCamConstants.MODULE_PACKAGE, VirtualCamConstants.PREFS_NAME)
            if (!prefs.file.canRead()) return@runCatching null
            prefs.reload()
            val kind = MediaKind.fromWire(prefs.getString(VirtualCamConstants.KEY_MEDIA_KIND, null))
            val path = prefs.getString(VirtualCamConstants.KEY_MEDIA_PATH, "").orEmpty()
            val updatedAt = prefs.getLong(VirtualCamConstants.KEY_MEDIA_UPDATED_AT, 0L)
            val usablePath = if (path.isNotBlank() && File(path).canRead()) path else cachedLocalPath
            HookRuntimeConfig(
                enabled = prefs.getBoolean(VirtualCamConstants.KEY_ENABLED, false),
                forceBypass = prefs.getBoolean(VirtualCamConstants.KEY_FORCE_BYPASS, false),
                audioEnabled = prefs.getBoolean(VirtualCamConstants.KEY_AUDIO_ENABLED, true),
                micEnabled = prefs.getBoolean(VirtualCamConstants.KEY_MIC_ENABLED, true),
                loopVideo = prefs.getBoolean(VirtualCamConstants.KEY_LOOP_VIDEO, true),
                mirrorHorizontal = prefs.getBoolean(VirtualCamConstants.KEY_MIRROR_HORIZONTAL, false),
                rotationDegrees = prefs.getInt(VirtualCamConstants.KEY_ROTATION_DEGREES, 0),
                playbackSpeed = prefs.getFloat(VirtualCamConstants.KEY_PLAYBACK_SPEED, 1.0f),
                allowAllTargetApps = prefs.getBoolean(VirtualCamConstants.KEY_ALLOW_ALL_TARGETS, true),
                enabledPackages = prefs.getStringSet(VirtualCamConstants.KEY_ENABLED_PACKAGES, emptySet()).orEmpty(),
                mediaKind = kind,
                localCachedMediaPath = usablePath,
                updatedAtMs = updatedAt,
                hasMedia = usablePath.isNotBlank() && kind != MediaKind.NONE
            )
        }.getOrNull()
    }

    private fun tryReadFromRootConfigFile(ctx: Context?): HookRuntimeConfig? {
        val file = File(VirtualCamConstants.ROOT_CONFIG_FILE)
        if (!file.canRead()) return null
        return runCatching {
            val map = mutableMapOf<String, String>()
            file.readLines().forEach { raw ->
                val line = raw.trim()
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val idx = line.indexOf('=')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim().trim('\'', '"')
                    map[k] = v
                }
            }
            val kind = MediaKind.fromWire(map["VCAM_MEDIA_KIND"])
            val path = map["VCAM_MEDIA_PATH"].orEmpty()
            val readable = if (path.isNotBlank() && File(path).canRead()) path else ""
            val pkgs = map["VCAM_TARGET_PKGS"].orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()

            HookRuntimeConfig(
                enabled = map["VCAM_ENABLED"] == "1",
                forceBypass = map["VCAM_BYPASS"] == "1",
                audioEnabled = map["VCAM_VIDEO_AUDIO"] != "0",
                micEnabled = map["VCAM_MAIN_MIC"] != "0",
                loopVideo = map["VCAM_LOOP"] != "0",
                mirrorHorizontal = map["VCAM_MIRROR"] == "1",
                rotationDegrees = map["VCAM_ROTATION"]?.toIntOrNull() ?: 0,
                playbackSpeed = map["VCAM_SPEED"]?.toFloatOrNull() ?: 1.0f,
                allowAllTargetApps = map["VCAM_ALLOW_ALL"] != "0",
                enabledPackages = pkgs,
                mediaKind = kind,
                localCachedMediaPath = readable,
                updatedAtMs = map["VCAM_UPDATED_AT"]?.toLongOrNull() ?: 0L,
                hasMedia = readable.isNotBlank() && kind != MediaKind.NONE
            )
        }.onFailure {
            XposedBridge.log("$TAG Root config fallback failed: ${it.message}")
        }.getOrNull()
    }
}
