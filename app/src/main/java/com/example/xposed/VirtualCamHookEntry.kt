package com.example.xposed

import com.example.model.VirtualCamConstants
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Vector / LSPosed module entry point for JRS V CAM.
 * Safely hooks Camera1 & Camera2 in scoped target apps (WhatsApp, imo, OmeTV, etc.)
 * and reports a live heartbeat back to the JRS V CAM app.
 */
class VirtualCamHookEntry : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[JRS-VCAM]"
        private val SKIP_PACKAGES = setOf(
            VirtualCamConstants.MODULE_PACKAGE,
            "android",
            "com.android.systemui"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return
        if (SKIP_PACKAGES.contains(pkg)) return

        runCatching {
            val cfg = HookConfigBridge.readConfig(forceRefresh = true)
            if (!HookConfigBridge.isPackageAllowed(pkg, cfg)) {
                XposedBridge.log("$TAG Skipping unscoped package: $pkg")
                return
            }

            HookConfigBridge.sendHeartbeat(pkg)
            Camera1Hooks.install()
            Camera2Hooks.install()
            XposedBridge.log("$TAG Installed Camera1+Camera2 hooks in $pkg")
        }.onFailure { err ->
            XposedBridge.log("$TAG Init error in $pkg: ${err.message}")
        }
    }
}
