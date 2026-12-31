package com.example.xposed

import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.view.Surface
import android.view.SurfaceHolder
import com.example.model.MediaKind
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Legacy Camera1 API hooks for apps using android.hardware.Camera.
 */
@Suppress("DEPRECATION")
object Camera1Hooks {

    private const val TAG = "[JRS-VCAM-Cam1]"

    @Volatile
    private var activeSurface: Surface? = null

    fun install() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                Camera::class.java,
                "setPreviewTexture",
                SurfaceTexture::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = HookConfigBridge.readConfig()
                        if (!cfg.shouldInject) return
                        val targetSt = param.args[0] as? SurfaceTexture ?: return
                        val dummy = VirtualSurfaceRenderer.getOrCreateDummyTexture() ?: return
                        runCatching {
                            val surface = Surface(targetSt)
                            activeSurface?.let { VirtualSurfaceRenderer.stopSurface(it) }
                            activeSurface = surface
                            param.args[0] = dummy
                            VirtualSurfaceRenderer.startOnSurface(surface, cfg)
                        }
                    }
                }
            )
        }.onFailure { XposedBridge.log("$TAG setPreviewTexture hook skipped: ${it.message}") }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Camera::class.java,
                "setPreviewDisplay",
                SurfaceHolder::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = HookConfigBridge.readConfig()
                        if (!cfg.shouldInject) return
                        val holder = param.args[0] as? SurfaceHolder ?: return
                        val realSurface = holder.surface ?: return
                        val cam = param.thisObject as? Camera ?: return
                        val dummy = VirtualSurfaceRenderer.getOrCreateDummyTexture() ?: return
                        runCatching {
                            activeSurface?.let { VirtualSurfaceRenderer.stopSurface(it) }
                            activeSurface = realSurface
                            cam.setPreviewTexture(dummy)
                            VirtualSurfaceRenderer.startOnSurface(realSurface, cfg)
                            param.result = null
                        }
                    }
                }
            )
        }.onFailure { XposedBridge.log("$TAG setPreviewDisplay hook skipped: ${it.message}") }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Camera::class.java,
                "setPreviewCallback",
                Camera.PreviewCallback::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val original = param.args[0] as? Camera.PreviewCallback ?: return
                        param.args[0] = Camera.PreviewCallback { data, cam ->
                            val cfg = HookConfigBridge.readConfig()
                            if (cfg.shouldInject && cfg.mediaKind == MediaKind.IMAGE && cam != null) {
                                val size = runCatching { cam.parameters?.previewSize }.getOrNull()
                                if (size != null) {
                                    val nv21 = VirtualSurfaceRenderer.getNv21Frame(
                                        cfg.localCachedMediaPath,
                                        size.width,
                                        size.height
                                    )
                                    if (nv21 != null && nv21.size == data.size) {
                                        System.arraycopy(nv21, 0, data, 0, nv21.size)
                                    }
                                }
                            }
                            original.onPreviewFrame(data, cam)
                        }
                    }
                }
            )
        }.onFailure { XposedBridge.log("$TAG setPreviewCallback hook skipped: ${it.message}") }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Camera::class.java,
                "stopPreview",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        activeSurface?.let { VirtualSurfaceRenderer.stopSurface(it) }
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Camera::class.java,
                "release",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        activeSurface?.let { VirtualSurfaceRenderer.stopSurface(it) }
                        activeSurface = null
                    }
                }
            )
        }
    }
}
