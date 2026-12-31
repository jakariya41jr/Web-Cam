package com.example.xposed

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.view.Surface
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.Collections
import java.util.WeakHashMap

/**
 * Crash-proof Camera2 hooks tuned for OmeTV, WhatsApp, imo, and MediaTek MTK devices.
 * Keeps the hardware camera session healthy on a hidden dummy Surface while streaming
 * virtual video/photo frames directly into the app's preview & encoder surfaces.
 */
object Camera2Hooks {

    private const val TAG = "[JRS-VCAM-Cam2]"

    private val redirectedSurfaces: MutableSet<Surface> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    fun install() {
        runCatching {
            val deviceImplClass = XposedHelpers.findClass(
                "android.hardware.camera2.impl.CameraDeviceImpl",
                null
            )

            // 1. Legacy createCaptureSession(List<Surface>, StateCallback, Handler)
            XposedHelpers.findAndHookMethod(
                deviceImplClass,
                "createCaptureSession",
                List::class.java,
                CameraCaptureSession.StateCallback::class.java,
                Handler::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = HookConfigBridge.readConfig()
                        if (!cfg.shouldInject) return
                        @Suppress("UNCHECKED_CAST")
                        val outputs = param.args[0] as? List<Surface> ?: return
                        if (outputs.isEmpty()) return
                        val dummy = VirtualSurfaceRenderer.getOrCreateDummySurface() ?: return

                        outputs.forEach { surface ->
                            if (VirtualSurfaceRenderer.isSafeRenderSurface(surface)) {
                                redirectedSurfaces.add(surface)
                                VirtualSurfaceRenderer.startOnSurface(surface, cfg)
                            }
                        }
                        param.args[0] = listOf(dummy)
                        XposedBridge.log("$TAG Redirected ${outputs.size} Camera2 surface(s) -> dummy sink")
                    }
                }
            )

            // 2. Android 9+ createCaptureSession(SessionConfiguration)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                XposedHelpers.findAndHookMethod(
                    deviceImplClass,
                    "createCaptureSession",
                    SessionConfiguration::class.java,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val cfg = HookConfigBridge.readConfig()
                            if (!cfg.shouldInject) return
                            val sessionCfg = param.args[0] as? SessionConfiguration ?: return
                            val dummy = VirtualSurfaceRenderer.getOrCreateDummySurface() ?: return

                            val origConfigs = sessionCfg.outputConfigurations
                            if (origConfigs.isEmpty()) return

                            origConfigs.forEach { oc ->
                                extractSurfaces(oc).forEach { s ->
                                    if (VirtualSurfaceRenderer.isSafeRenderSurface(s)) {
                                        redirectedSurfaces.add(s)
                                        VirtualSurfaceRenderer.startOnSurface(s, cfg)
                                    }
                                }
                            }

                            val dummyConfig = OutputConfiguration(dummy)
                            param.args[0] = SessionConfiguration(
                                sessionCfg.sessionType,
                                listOf(dummyConfig),
                                sessionCfg.executor,
                                sessionCfg.stateCallback
                            )
                            XposedBridge.log("$TAG Redirected SessionConfiguration (${origConfigs.size} outputs)")
                        }
                    }
                )
            }

            // 3. createCaptureSessionByOutputConfigurations
            runCatching {
                XposedHelpers.findAndHookMethod(
                    deviceImplClass,
                    "createCaptureSessionByOutputConfigurations",
                    List::class.java,
                    CameraCaptureSession.StateCallback::class.java,
                    Handler::class.java,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val cfg = HookConfigBridge.readConfig()
                            if (!cfg.shouldInject) return
                            @Suppress("UNCHECKED_CAST")
                            val origConfigs = param.args[0] as? List<OutputConfiguration> ?: return
                            val dummy = VirtualSurfaceRenderer.getOrCreateDummySurface() ?: return

                            origConfigs.forEach { oc ->
                                extractSurfaces(oc).forEach { s ->
                                    if (VirtualSurfaceRenderer.isSafeRenderSurface(s)) {
                                        redirectedSurfaces.add(s)
                                        VirtualSurfaceRenderer.startOnSurface(s, cfg)
                                    }
                                }
                            }
                            param.args[0] = listOf(OutputConfiguration(dummy))
                        }
                    }
                )
            }

            // 4. Intercept CaptureRequest.Builder.addTarget so redirected surfaces stay routed to dummy
            XposedHelpers.findAndHookMethod(
                CaptureRequest.Builder::class.java,
                "addTarget",
                Surface::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val surface = param.args[0] as? Surface ?: return
                        if (redirectedSurfaces.contains(surface)) {
                            val dummy = VirtualSurfaceRenderer.getOrCreateDummySurface() ?: return
                            param.args[0] = dummy
                            val cfg = HookConfigBridge.readConfig()
                            VirtualSurfaceRenderer.updateLiveAudioAndSpeed(cfg)
                        }
                    }
                }
            )

            // 5. Release cleanly on device close
            XposedHelpers.findAndHookMethod(
                deviceImplClass,
                "close",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        VirtualSurfaceRenderer.stopAll()
                        redirectedSurfaces.clear()
                    }
                }
            )
        }.onFailure { err ->
            XposedBridge.log("$TAG Camera2 hook error: ${err.message}")
        }
    }

    private fun extractSurfaces(oc: OutputConfiguration): List<Surface> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            oc.surfaces
        } else {
            listOfNotNull(oc.surface)
        }
}
