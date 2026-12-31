package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.AppPreset
import com.example.model.HealthStatus
import com.example.model.MediaKind
import com.example.model.RootEnvironmentInfo
import com.example.model.RootInjectionMethod
import com.example.model.SelectedMediaInfo
import com.example.model.V4l2NodeInfo
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import com.example.provider.VirtualCamMediaProvider
import com.example.root.RootDaemonScriptBuilder
import com.example.root.RootHookController
import com.example.root.RootShellExecutor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @Test
    fun `app name and package match JRS V CAM`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("JRS V CAM", context.getString(R.string.app_name))
        assertEquals("com.jrs.vcam", VirtualCamConstants.MODULE_PACKAGE)
    }

    @Test
    fun `repository persists root method, node, presets, audio, mic, and media metadata`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = VirtualCamRepository(context)

        val mediaDir = File(context.filesDir, "virtual_cam_media").apply { mkdirs() }
        val dummyFile = File(mediaDir, "active_media.mp4").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        val imoPreset = AppPreset(
            packageName = "com.imo.android.imoim",
            virtualModeEnabled = true,
            audioEnabled = true,
            micEnabled = false,
            loopVideo = true,
            mirrorHorizontal = true,
            rotationDegrees = 270
        )

        val saved = repo.saveConfig(
            repo.loadConfig().copy(
                enabled = true,
                forceBypass = false,
                audioEnabled = true,
                micEnabled = false,
                loopVideo = true,
                mirrorHorizontal = true,
                rotationDegrees = 90,
                injectionMethod = RootInjectionMethod.V4L2_LOOPBACK,
                v4l2DevicePath = "/dev/video10",
                targetWidth = 1920,
                targetHeight = 1080,
                targetFps = 60,
                autoApplyPresets = true,
                appPresets = mapOf(imoPreset.packageName to imoPreset),
                selectedMedia = SelectedMediaInfo(
                    kind = MediaKind.VIDEO,
                    displayName = "sample_clip.mp4",
                    localFilePath = dummyFile.absolutePath,
                    mimeType = "video/mp4",
                    width = 1280,
                    height = 720,
                    durationMs = 5000L,
                    sizeBytes = 4L,
                    fps = 30f,
                    videoCodec = "video/avc",
                    audioCodec = "audio/mp4a-latm",
                    hasAudioTrack = true,
                    audioSampleRate = 48000
                )
            )
        )

        assertTrue(saved.isEffectivelyArmed)
        val reloaded = repo.loadConfig()
        assertTrue(reloaded.enabled)
        assertTrue(reloaded.audioEnabled)
        assertFalse(reloaded.micEnabled)
        assertTrue(reloaded.mirrorHorizontal)
        assertEquals(90, reloaded.rotationDegrees)
        assertEquals(1920, reloaded.targetWidth)
        assertEquals(1080, reloaded.targetHeight)
        assertEquals(60, reloaded.targetFps)
        assertEquals("/dev/video10", reloaded.v4l2DevicePath)
        assertEquals("sample_clip.mp4", reloaded.selectedMedia.displayName)
        assertNotNull(reloaded.appPresets["com.imo.android.imoim"])
    }

    @Test
    fun `root daemon script includes loopback safeguard, target gating, and sepolicy module`() {
        val config = VirtualCamConfig(
            enabled = true,
            forceBypass = false,
            audioEnabled = true,
            micEnabled = false,
            injectionMethod = RootInjectionMethod.ALSA_AUDIO_LOOP,
            v4l2DevicePath = "/dev/video10",
            alsaDevicePath = "/dev/snd/pcmC1D0p",
            selectedMedia = SelectedMediaInfo(
                kind = MediaKind.VIDEO,
                localFilePath = "/data/user/0/app/active_media.mp4",
                hasAudioTrack = true
            )
        )

        val env = RootDaemonScriptBuilder.buildConfigEnv(config, "/data/local/tmp/jrs_vcam/active_media.mp4")
        assertTrue(env.contains("VCAM_ENABLED=1"))
        assertTrue(env.contains("VCAM_ARMED=1"))
        assertTrue(env.contains("VCAM_METHOD=alsa_audio"))
        assertTrue(env.contains("VCAM_V4L2_NODE='/dev/video10'"))

        val script = RootDaemonScriptBuilder.buildDaemonScript()
        assertTrue(script.startsWith("#!/system/bin/sh"))
        assertTrue(script.contains("is_loopback_node"))
        assertTrue(script.contains("pkg_is_targeted"))
        assertTrue(script.contains("SAFEGUARD"))
        assertTrue(script.contains("find_ffmpeg"))

        val sepolicy = RootDaemonScriptBuilder.buildMagiskSepolicyRule()
        assertTrue(sepolicy.contains("cameraserver video_device"))
        assertTrue(RootDaemonScriptBuilder.buildMagiskModuleProp().contains("jrs_vcam_root"))
        assertTrue(RootDaemonScriptBuilder.buildMagiskPostFsDataSh().contains("v4l2loopback.ko"))
    }

    @Test
    fun `health checks report ready when root, loopback, ffmpeg, media, and daemon exist`() {
        val env = RootEnvironmentInfo(
            probed = true,
            rootGranted = true,
            rootManager = "Magisk",
            selinuxMode = "Permissive",
            daemonRunning = true,
            daemonPid = 4242,
            ffmpegAvailable = true,
            ffmpegPath = "/data/local/tmp/ffmpeg",
            v4l2Nodes = listOf("/dev/video0", "/dev/video10"),
            v4l2NodeDetails = listOf(
                V4l2NodeInfo("/dev/video10", "JRS V CAM Loopback", isLoopback = true),
                V4l2NodeInfo("/dev/video0", "msm_sensor", isLoopback = false)
            )
        )
        val cfg = VirtualCamConfig(
            enabled = true,
            selectedMedia = SelectedMediaInfo(kind = MediaKind.VIDEO, localFilePath = "/tmp/clip.mp4", displayName = "clip.mp4")
        )
        assertTrue(env.isCameraHookReady)
        assertEquals("/dev/video10", env.preferredLoopbackNode)
        val checks = RootHookController.buildHealthChecks(env, cfg)
        assertEquals(6, checks.size)
        assertTrue(checks.all { it.status == HealthStatus.PASS })
        assertEquals(
            com.example.model.CamEngineState.LIVE_STREAMING,
            cfg.resolveEngineState(hookReady = true, daemonRunning = true)
        )
        assertEquals(
            com.example.model.CamEngineState.NEEDS_SETUP,
            cfg.resolveEngineState(hookReady = false, daemonRunning = true)
        )

        val mtkOnly = RootEnvironmentInfo(
            probed = true,
            rootGranted = true,
            v4l2NodeDetails = listOf(
                V4l2NodeInfo("/dev/video0", "mtk-jpeg-enc", isLoopback = false),
                V4l2NodeInfo("/dev/video1", "mtk-vcodec-dec", isLoopback = false)
            )
        )
        assertTrue(mtkOnly.onlyCodecNodesDetected)
        assertFalse(mtkOnly.isCameraHookReady)
    }

    @Test
    fun `shellQuote safely escapes single quotes`() {
        assertEquals("'simple'", RootShellExecutor.shellQuote("simple"))
        assertEquals("'it'\"'\"'s safe'", RootShellExecutor.shellQuote("it's safe"))
    }

    @Test
    fun `video precheck flags high resolution, missing audio, codec, fps, and rotation`() {
        val optimal = SelectedMediaInfo(
            kind = MediaKind.VIDEO,
            localFilePath = "/tmp/ok.mp4",
            width = 1080,
            height = 1920,
            fps = 30f,
            videoCodec = "video/avc",
            hasAudioTrack = true
        )
        assertTrue(optimal.buildPreCheckWarnings().isEmpty())

        val risky = SelectedMediaInfo(
            kind = MediaKind.VIDEO,
            localFilePath = "/tmp/4k.mkv",
            width = 3840,
            height = 2160,
            fps = 60f,
            videoCodec = "video/hevc",
            hasAudioTrack = false,
            videoRotationDegrees = 90
        )
        val warnings = risky.buildPreCheckWarnings()
        assertTrue(warnings.any { it.isSevere && it.title.contains("High Res") })
        assertTrue(warnings.any { it.title.contains("No Audio Track") })
        assertTrue(warnings.any { it.title.contains("Codec:") })
        assertTrue(warnings.any { it.title.contains("FPS") })
        assertTrue(warnings.any { it.title.contains("Rotated") })
    }

    @Test
    fun `log collector records and clears events`() {
        LogCollector.clearInternalEvents()
        LogCollector.recordEvent("Test", "First")
        LogCollector.recordEvent("Test", "Second")
        assertEquals(2, LogCollector.getInternalEvents().size)
        assertTrue(LogCollector.getInternalEvents()[0].contains("Second"))
        LogCollector.clearInternalEvents()
        assertTrue(LogCollector.getInternalEvents().isEmpty())
    }

    @Test
    fun `media provider exposes config columns under com jrs vcam authority`() {
        val controller = Robolectric.buildContentProvider(VirtualCamMediaProvider::class.java)
            .create(VirtualCamConstants.PROVIDER_AUTHORITY)
        val provider = controller.get()
        val cursor = provider.query(
            Uri.parse(VirtualCamConstants.ACTIVE_CONFIG_URI),
            null,
            null,
            null,
            null
        )
        assertNotNull(cursor)
        cursor!!.use {
            assertTrue(it.moveToFirst())
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_V4L2_DEVICE_PATH) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_INJECTION_METHOD) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_PLAYBACK_SPEED) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_ENABLED_PACKAGES) >= 0)
        }
    }

    @Test
    fun `media provider heartbeat records active package and marks hook ready`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = VirtualCamRepository(context)
        repo.saveConfig(repo.loadConfig().copy(lastHookReady = false))

        val controller = Robolectric.buildContentProvider(VirtualCamMediaProvider::class.java)
            .create(VirtualCamConstants.PROVIDER_AUTHORITY)
        val provider = controller.get()
        val now = 1_735_600_000_000L
        val extras = android.os.Bundle().apply {
            putString("pkg", "omegle.tv")
            putLong("ts", now)
        }

        val reply = provider.call("heartbeat", "omegle.tv", extras)
        assertNotNull(reply)
        assertTrue(reply!!.getBoolean("ok"))
        assertEquals("omegle.tv", VirtualCamMediaProvider.lastHookPackage)
        assertEquals(now, VirtualCamMediaProvider.lastHookHeartbeatMs)
        assertTrue(repo.loadConfig().lastHookReady)
    }

    @Test
    fun `hookModuleActive makes environment camera ready without v4l2loopback or ffmpeg`() {
        val env = RootEnvironmentInfo(
            probed = true,
            rootGranted = false,
            hookModuleActive = true,
            lastHookPackage = "com.whatsapp"
        )
        assertTrue(env.isCameraHookReady)

        val cfg = VirtualCamConfig(
            enabled = true,
            selectedMedia = SelectedMediaInfo(
                kind = MediaKind.VIDEO,
                localFilePath = "/tmp/clip.mp4",
                displayName = "clip.mp4"
            )
        )
        val checks = RootHookController.buildHealthChecks(env, cfg)
        assertTrue(checks.any { it.status == HealthStatus.PASS && it.detail.contains("com.whatsapp") })
        assertEquals(
            com.example.model.CamEngineState.LIVE_STREAMING,
            cfg.resolveEngineState(hookReady = env.isCameraHookReady, daemonRunning = true)
        )
    }

    @Test
    fun `xposed init asset points to VirtualCamHookEntry and xposed_scope array exists`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val initEntry = context.assets.open("xposed_init").bufferedReader().use { it.readText().trim() }
        assertEquals("com.example.xposed.VirtualCamHookEntry", initEntry)

        val scopeId = context.resources.getIdentifier("xposed_scope", "array", context.packageName)
        assertTrue(scopeId != 0)
        val scopes = context.resources.getStringArray(scopeId)
        assertTrue(scopes.contains("omegle.tv"))
        assertTrue(scopes.contains("com.whatsapp"))
        assertTrue(scopes.contains("com.imo.android.imoim"))
    }
}
