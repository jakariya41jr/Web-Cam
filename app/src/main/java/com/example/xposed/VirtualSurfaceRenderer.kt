package com.example.xposed

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.example.model.MediaKind
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Crash-proof video & photo surface renderer used inside hooked apps.
 * - Keeps real Camera2 hardware sessions alive on a hidden dummy Surface.
 * - Drives target app preview / encoder surfaces safely without crashing BufferQueue.
 */
object VirtualSurfaceRenderer {

    private const val TAG = "[JRS-VCAM-Render]"

    private val renderThread = HandlerThread("JrsVcamRender").apply { start() }
    private val renderHandler = Handler(renderThread.looper)

    @Volatile
    private var dummyTexture: SurfaceTexture? = null

    @Volatile
    private var dummySurface: Surface? = null

    private val videoPlayers = ConcurrentHashMap<Int, MediaPlayer>()
    private val photoRunnables = ConcurrentHashMap<Int, Runnable>()

    @Volatile
    private var cachedBitmapPath = ""

    @Volatile
    private var cachedBitmap: Bitmap? = null

    @Volatile
    private var lastNv21Path = ""

    @Volatile
    private var lastNv21Bytes: ByteArray? = null

    fun getOrCreateDummySurface(): Surface? {
        dummySurface?.let { if (it.isValid) return it }
        return runCatching {
            val st = SurfaceTexture(0).apply { setDefaultBufferSize(640, 480) }
            dummyTexture = st
            Surface(st).also { dummySurface = it }
        }.onFailure {
            XposedBridge.log("$TAG Dummy surface error: ${it.message}")
        }.getOrNull()
    }

    fun getOrCreateDummyTexture(): SurfaceTexture? {
        dummyTexture?.let { return it }
        getOrCreateDummySurface()
        return dummyTexture
    }

    fun isSafeRenderSurface(surface: Surface?): Boolean {
        if (surface == null || !surface.isValid) return false
        if (surface === dummySurface) return false
        return true
    }

    fun startOnSurface(surface: Surface, cfg: HookRuntimeConfig) {
        if (!isSafeRenderSurface(surface)) return
        val key = System.identityHashCode(surface)
        stopSurfaceByKey(key)

        if (!cfg.shouldInject) return
        val mediaFile = File(cfg.localCachedMediaPath)
        if (!mediaFile.exists() || mediaFile.length() == 0L) return

        renderHandler.post {
            if (!surface.isValid) return@post
            if (cfg.mediaKind == MediaKind.IMAGE) {
                startPhotoLoop(key, surface, mediaFile.absolutePath, cfg)
            } else {
                startVideoPlayer(key, surface, mediaFile.absolutePath, cfg)
            }
        }
    }

    private fun startVideoPlayer(key: Int, surface: Surface, path: String, cfg: HookRuntimeConfig) {
        runCatching {
            val player = MediaPlayer()
            player.setDataSource(path)
            player.setSurface(surface)
            player.isLooping = cfg.loopVideo
            val vol = if (cfg.audioEnabled) 1f else 0f
            player.setVolume(vol, vol)
            player.setOnErrorListener { mp, what, extra ->
                XposedBridge.log("$TAG MediaPlayer err ($what/$extra) -> fallback photo frame")
                runCatching { mp.release() }
                videoPlayers.remove(key)
                true
            }
            player.setOnPreparedListener { mp ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cfg.playbackSpeed != 1.0f) {
                        val params = PlaybackParams().setSpeed(cfg.playbackSpeed.coerceIn(0.5f, 2.0f))
                        mp.playbackParams = params
                    }
                    mp.start()
                }
            }
            videoPlayers[key] = player
            player.prepareAsync()
        }.onFailure { err ->
            XposedBridge.log("$TAG Video start fallback: ${err.message}")
            videoPlayers.remove(key)
        }
    }

    private fun startPhotoLoop(key: Int, surface: Surface, path: String, cfg: HookRuntimeConfig) {
        val bmp = loadScaledBitmap(path) ?: return
        val drawTask = object : Runnable {
            override fun run() {
                if (!surface.isValid) {
                    photoRunnables.remove(key)
                    return
                }
                val latest = HookConfigBridge.readConfig()
                if (!latest.shouldInject || latest.mediaKind != MediaKind.IMAGE) {
                    photoRunnables.remove(key)
                    return
                }
                runCatching {
                    val canvas: Canvas = surface.lockCanvas(null)
                    try {
                        drawBitmapFitted(canvas, bmp, latest.mirrorHorizontal, latest.rotationDegrees)
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                }.onFailure {
                    photoRunnables.remove(key)
                    return
                }
                renderHandler.postDelayed(this, 100L)
            }
        }
        photoRunnables[key] = drawTask
        renderHandler.post(drawTask)
    }

    fun stopSurface(surface: Surface?) {
        if (surface == null) return
        stopSurfaceByKey(System.identityHashCode(surface))
    }

    private fun stopSurfaceByKey(key: Int) {
        photoRunnables.remove(key)?.let { renderHandler.removeCallbacks(it) }
        videoPlayers.remove(key)?.let { mp ->
            renderHandler.post {
                runCatching {
                    if (mp.isPlaying) mp.stop()
                }
                runCatching { mp.release() }
            }
        }
    }

    fun stopAll() {
        val keys = (videoPlayers.keys + photoRunnables.keys).toSet()
        keys.forEach { stopSurfaceByKey(it) }
    }

    fun updateLiveAudioAndSpeed(cfg: HookRuntimeConfig) {
        val vol = if (cfg.audioEnabled && cfg.shouldInject) 1f else 0f
        videoPlayers.values.forEach { mp ->
            runCatching {
                mp.setVolume(vol, vol)
                mp.isLooping = cfg.loopVideo
            }
        }
    }

    fun getNv21Frame(path: String, width: Int, height: Int): ByteArray? {
        if (width <= 0 || height <= 0) return null
        if (lastNv21Path == path && lastNv21Bytes?.size == width * height * 3 / 2) {
            return lastNv21Bytes
        }
        val bmp = loadScaledBitmap(path) ?: return null
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(bmp, width, height, true)
            val argb = IntArray(width * height)
            scaled.getPixels(argb, 0, width, 0, 0, width, height)
            val nv21 = encodeNv21(argb, width, height)
            lastNv21Path = path
            lastNv21Bytes = nv21
            nv21
        }.getOrNull()
    }

    private fun loadScaledBitmap(path: String): Bitmap? {
        if (cachedBitmapPath == path && cachedBitmap != null && !cachedBitmap!!.isRecycled) {
            return cachedBitmap
        }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            var sample = 1
            val maxSide = maxOf(opts.outWidth, opts.outHeight)
            while (maxSide / sample > 1280) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(path, decodeOpts)?.also {
                cachedBitmapPath = path
                cachedBitmap = it
            }
        }.getOrNull()
    }

    private fun drawBitmapFitted(canvas: Canvas, bmp: Bitmap, mirror: Boolean, rotationDeg: Int) {
        val cw = canvas.width.toFloat()
        val ch = canvas.height.toFloat()
        if (cw <= 0f || ch <= 0f) return
        canvas.drawColor(Color.BLACK)

        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val scale = maxOf(cw / bw, ch / bh)
        val matrix = Matrix().apply {
            postTranslate(-bw / 2f, -bh / 2f)
            postScale(if (mirror) -scale else scale, scale)
            if (rotationDeg != 0) postRotate(rotationDeg.toFloat())
            postTranslate(cw / 2f, ch / 2f)
        }
        canvas.drawBitmap(bmp, matrix, null)
    }

    private fun encodeNv21(argb: IntArray, width: Int, height: Int): ByteArray {
        val frameSize = width * height
        val yuv = ByteArray(frameSize * 3 / 2)
        var yIndex = 0
        var uvIndex = frameSize
        var index = 0
        for (j in 0 until height) {
            for (i in 0 until width) {
                val c = argb[index++]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0 && uvIndex + 1 < yuv.size) {
                    yuv[uvIndex++] = v.coerceIn(0, 255).toByte()
                    yuv[uvIndex++] = u.coerceIn(0, 255).toByte()
                }
            }
        }
        return yuv
    }
}
