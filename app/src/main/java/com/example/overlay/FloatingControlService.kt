package com.example.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.VirtualCamRepository
import com.example.diagnostics.LogCollector
import com.example.model.VirtualCamConfig
import com.example.model.VirtualCamConstants
import com.example.root.RootHookController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating quick-switch pill styled for JRS V CAM.
 */
class FloatingControlService : Service() {

    companion object {
        private const val CHANNEL_ID = "jrs_vcam_overlay_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_STOP = "${VirtualCamConstants.MODULE_PACKAGE}.ACTION_STOP_OVERLAY"

        fun start(context: Context) {
            val intent = Intent(context, FloatingControlService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingControlService::class.java))
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var repository: VirtualCamRepository
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var expanded = false
    private lateinit var statusDot: View
    private lateinit var pillLabel: TextView
    private lateinit var expandToggle: TextView
    private lateinit var expandedPanel: LinearLayout
    private lateinit var btnCameraMode: TextView
    private lateinit var btnVideoAudio: TextView
    private lateinit var btnMainMic: TextView

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshOverlayUi()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = VirtualCamRepository(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        startOverlayForeground()

        if (!Settings.canDrawOverlays(this)) {
            markOverlayState(false)
            stopSelf()
            return
        }

        val filter = IntentFilter(VirtualCamConstants.ACTION_CONFIG_CHANGED)
        ContextCompat.registerReceiver(
            this,
            configReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        createOverlayView()
        markOverlayState(true)
        refreshOverlayUi()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            markOverlayState(false)
            stopSelf()
            return START_NOT_STICKY
        }
        refreshOverlayUi()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(configReceiver) }
        rootView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        rootView = null
        serviceScope.cancel()
        markOverlayState(false)
        super.onDestroy()
    }

    private fun startOverlayForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingControlService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_text))
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Close", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(140)
        }
        layoutParams = params

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB0D0B1A"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#99A855F7"))
            }
            elevation = dp(10).toFloat()
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logoView = ImageView(this).apply {
            setImageResource(R.drawable.jrs_vcam_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                marginEnd = dp(6)
            }
        }

        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(6)
            }
        }

        pillLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }

        expandToggle = TextView(this).apply {
            text = "▾"
            setTextColor(Color.parseColor("#22D3EE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener {
                expanded = !expanded
                expandedPanel.visibility = if (expanded) View.VISIBLE else View.GONE
                text = if (expanded) "▴" else "▾"
            }
        }

        headerRow.addView(logoView)
        headerRow.addView(statusDot)
        headerRow.addView(pillLabel)
        headerRow.addView(expandToggle)

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        headerRow.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleBypassLive()
                    true
                }
                else -> false
            }
        }

        expandedPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        btnCameraMode = createActionChip().apply {
            setOnClickListener { toggleBypassLive() }
        }
        btnVideoAudio = createActionChip().apply {
            setOnClickListener { toggleVideoAudioLive() }
        }
        btnMainMic = createActionChip().apply {
            setOnClickListener { toggleMainMicLive() }
        }

        val btnClose = TextView(this).apply {
            text = "Close"
            setTextColor(Color.parseColor("#F43F5E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(2))
            setOnClickListener {
                markOverlayState(false)
                stopSelf()
            }
        }

        expandedPanel.addView(btnCameraMode)
        expandedPanel.addView(btnVideoAudio)
        expandedPanel.addView(btnMainMic)
        expandedPanel.addView(btnClose)

        container.addView(headerRow)
        container.addView(expandedPanel)

        rootView = container
        runCatching { windowManager.addView(container, params) }.onFailure {
            stopSelf()
        }
    }

    private fun createActionChip(): TextView {
        return TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(5)
            }
        }
    }

    private fun toggleBypassLive() {
        val current = repository.loadConfig()
        val updated = if (!current.enabled) {
            current.copy(enabled = true, forceBypass = false)
        } else {
            current.copy(forceBypass = !current.forceBypass)
        }
        repository.saveConfig(updated)
        serviceScope.launch { RootHookController.syncConfigLive(updated) }
        LogCollector.recordEvent(
            "Overlay",
            when {
                updated.isActuallyLive -> "LIVE"
                updated.forceBypass -> "REAL"
                else -> "SETUP"
            }
        )
        refreshOverlayUi(updated)
    }

    private fun toggleVideoAudioLive() {
        val current = repository.loadConfig()
        val updated = current.copy(audioEnabled = !current.audioEnabled)
        repository.saveConfig(updated)
        serviceScope.launch { RootHookController.syncConfigLive(updated) }
        refreshOverlayUi(updated)
    }

    private fun toggleMainMicLive() {
        val current = repository.loadConfig()
        val updated = current.copy(micEnabled = !current.micEnabled)
        repository.saveConfig(updated)
        serviceScope.launch { RootHookController.syncConfigLive(updated) }
        refreshOverlayUi(updated)
    }

    private fun markOverlayState(running: Boolean) {
        runCatching {
            val current = repository.loadConfig()
            if (current.overlayRunning != running) {
                repository.saveConfig(current.copy(overlayRunning = running))
            }
        }
    }

    private fun refreshOverlayUi(config: VirtualCamConfig = repository.loadConfig()) {
        if (rootView == null) return
        val actuallyLive = config.isActuallyLive
        val bypassed = config.forceBypass
        val armedWaiting = config.enabled && config.selectedMedia.hasMedia && !config.lastHookReady && !bypassed

        val dotColor = when {
            actuallyLive -> Color.parseColor("#10B981")
            armedWaiting -> Color.parseColor("#22D3EE")
            bypassed -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#A855F7")
        }
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }

        pillLabel.text = when {
            actuallyLive -> "LIVE"
            armedWaiting -> "ARMED"
            bypassed -> "REAL"
            !config.selectedMedia.hasMedia -> "NO FILE"
            else -> "READY"
        }

        styleChip(
            btnCameraMode,
            label = when {
                actuallyLive -> "Cam: LIVE"
                armedWaiting -> "Cam: ARMED"
                else -> "Cam: REAL"
            },
            active = actuallyLive || armedWaiting,
            activeHex = if (actuallyLive) "#064E3B" else "#083344",
            inactiveHex = "#78350F"
        )
        styleChip(
            btnVideoAudio,
            label = if (config.audioEnabled) "Sound: ON" else "Sound: OFF",
            active = config.audioEnabled,
            activeHex = "#083344",
            inactiveHex = "#1E1B33"
        )
        styleChip(
            btnMainMic,
            label = if (config.micEnabled) "Mic: ON" else "Mic: MUTE",
            active = config.micEnabled,
            activeHex = "#3B0764",
            inactiveHex = "#881337"
        )
    }

    private fun styleChip(
        view: TextView,
        label: String,
        active: Boolean,
        activeHex: String,
        inactiveHex: String
    ) {
        view.text = label
        view.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (active) activeHex else inactiveHex))
            cornerRadius = dp(10).toFloat()
            setStroke(
                dp(1),
                Color.parseColor(if (active) "#6622D3EE" else "#3394A3B8")
            )
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
