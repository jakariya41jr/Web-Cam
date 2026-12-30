package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.AppPreset
import com.example.model.MediaKind
import com.example.model.RootInjectionMethod
import com.example.model.SelectedMediaInfo
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import com.example.provider.VirtualCamMediaProvider
import com.example.root.RootDaemonScriptBuilder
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
    fun `app name matches VirtualCam`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("VirtualCam", appName)
    }

    @Test
    fun `repository persists root injection method, node, presets, audio, mic, and media metadata`() {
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
                v4l2DevicePath = "/dev/video12",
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
        assertEquals(RootInjectionMethod.V4L2_LOOPBACK, reloaded.injectionMethod)
        assertEquals("/dev/video12", reloaded.v4l2DevicePath)
        assertEquals(MediaKind.VIDEO, reloaded.selectedMedia.kind)
        assertEquals("sample_clip.mp4", reloaded.selectedMedia.displayName)
        assertEquals(30f, reloaded.selectedMedia.fps, 0.01f)
        assertTrue(reloaded.selectedMedia.hasAudioTrack)
        assertEquals(48000, reloaded.selectedMedia.audioSampleRate)

        val reloadedPreset = reloaded.appPresets["com.imo.android.imoim"]
        assertNotNull(reloadedPreset)
        assertFalse(reloadedPreset!!.micEnabled)
        assertEquals(270, reloadedPreset.rotationDegrees)
    }

    @Test
    fun `root daemon script builder generates valid config env, presets, daemon, and magisk module`() {
        val config = VirtualCamConfig(
            enabled = true,
            forceBypass = false,
            audioEnabled = true,
            micEnabled = false,
            loopVideo = true,
            mirrorHorizontal = true,
            rotationDegrees = 90,
            injectionMethod = RootInjectionMethod.ALSA_AUDIO_LOOP,
            v4l2DevicePath = "/dev/video10",
            alsaDevicePath = "/dev/snd/pcmC1D0p",
            selectedMedia = SelectedMediaInfo(
                kind = MediaKind.VIDEO,
                localFilePath = "/data/user/0/app/active_media.mp4",
                hasAudioTrack = true
            ),
            appPresets = mapOf(
                "com.imo.android.imoim" to AppPreset(
                    packageName = "com.imo.android.imoim",
                    virtualModeEnabled = true,
                    audioEnabled = true,
                    micEnabled = false,
                    loopVideo = true,
                    mirrorHorizontal = false,
                    rotationDegrees = 180
                )
            )
        )

        val env = RootDaemonScriptBuilder.buildConfigEnv(config, "/data/local/tmp/virtualcam/active_media.mp4")
        assertTrue(env.contains("VCAM_ENABLED=1"))
        assertTrue(env.contains("VCAM_ARMED=1"))
        assertTrue(env.contains("VCAM_METHOD=alsa_audio"))
        assertTrue(env.contains("VCAM_V4L2_NODE='/dev/video10'"))
        assertTrue(env.contains("VCAM_MAIN_MIC=0"))
        assertTrue(env.contains("VCAM_VIDEO_AUDIO=1"))

        val presets = RootDaemonScriptBuilder.buildPresetsConf(config)
        assertTrue(presets.contains("com.imo.android.imoim|1|1|0|1|0|180"))

        val script = RootDaemonScriptBuilder.buildDaemonScript()
        assertTrue(script.startsWith("#!/system/bin/sh"))
        assertTrue(script.contains("ffmpeg"))
        assertTrue(script.contains("v4l2"))
        assertTrue(script.contains("apply_preset_for_pkg"))

        val prop = RootDaemonScriptBuilder.buildMagiskModuleProp()
        assertTrue(prop.contains("id=${VirtualCamConstants.MAGISK_MODULE_ID}"))
        assertTrue(RootDaemonScriptBuilder.buildMagiskServiceSh().contains(VirtualCamConstants.ROOT_DAEMON_SCRIPT))
        assertTrue(RootDaemonScriptBuilder.buildMagiskUninstallSh().contains(VirtualCamConstants.ROOT_WORK_DIR))
    }

    @Test
    fun `shellQuote safely escapes single quotes`() {
        assertEquals("'simple'", RootShellExecutor.shellQuote("simple"))
        assertEquals("'it'\"'\"'s safe'", RootShellExecutor.shellQuote("it's safe"))
    }

    @Test
    fun `video precheck flags high resolution, missing audio, and non-h264 codec`() {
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
        assertTrue(warnings.any { it.isSevere && it.title.contains("High Resolution") })
        assertTrue(warnings.any { it.title.contains("No Audio Track") })
        assertTrue(warnings.any { it.title.contains("Non-H.264") })
        assertTrue(warnings.any { it.title.contains("Unusual Frame Rate") })
        assertTrue(warnings.any { it.title.contains("Embedded Video Rotation") })
    }

    @Test
    fun `log collector records and clears internal diagnostic events`() {
        LogCollector.clearInternalEvents()
        LogCollector.recordEvent("Test", "First event")
        LogCollector.recordEvent("Test", "Second event")

        val events = LogCollector.getInternalEvents()
        assertEquals(2, events.size)
        assertTrue(events[0].contains("Second event"))
        assertTrue(events[1].contains("First event"))

        LogCollector.clearInternalEvents()
        assertTrue(LogCollector.getInternalEvents().isEmpty())
    }

    @Test
    fun `media provider exposes root config, audio, mic, and preset columns`() {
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
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_AUDIO_ENABLED) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_MIC_ENABLED) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_MEDIA_KIND) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_AUTO_APPLY_PRESETS) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_APP_PRESETS_SET) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_INJECTION_METHOD) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_V4L2_DEVICE_PATH) >= 0)
            assertTrue(it.getColumnIndex(VirtualCamConstants.KEY_ALSA_DEVICE_PATH) >= 0)
        }
    }
}
