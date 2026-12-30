package com.example.diagnostics

import com.example.model.VirtualCamConstants
import com.example.root.RootShellExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Lightweight diagnostics log collector for JRS V CAM direct-root engine.
 */
object LogCollector {
    private const val MAX_INTERNAL_LINES = 80
    private val internalEvents = ConcurrentLinkedDeque<String>()

    fun recordEvent(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        internalEvents.addFirst("$ts [$tag] $message")
        while (internalEvents.size > MAX_INTERNAL_LINES) {
            internalEvents.pollLast()
        }
    }

    fun getInternalEvents(): List<String> = internalEvents.toList()

    fun clearInternalEvents() {
        internalEvents.clear()
    }

    suspend fun collectLogs(useRoot: Boolean): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val collected = mutableListOf<String>()
            collected += "=== JRS V CAM Events ==="
            val events = getInternalEvents()
            if (events.isEmpty()) {
                collected += "(No events yet)"
            } else {
                collected += events
            }

            if (useRoot) {
                collected += ""
                collected += "=== Root Daemon ==="
                val daemonRes = RootShellExecutor.runSu(
                    "if [ -f ${VirtualCamConstants.ROOT_DAEMON_LOG_FILE} ]; then tail -n 80 ${VirtualCamConstants.ROOT_DAEMON_LOG_FILE}; else echo '(No daemon log yet)'; fi",
                    timeoutMs = 3_500L
                )
                if (daemonRes.stdout.isNotBlank()) {
                    collected += daemonRes.stdout.lines()
                } else {
                    collected += "(Unavailable: ${daemonRes.stderr.ifBlank { "root denied" }})"
                }

                collected += ""
                collected += "=== System Camera / Audio ==="
                val logRes = RootShellExecutor.runSu(
                    "logcat -d -t 200 -v time | grep -iE 'JRS-VCAM|cameraserver|AudioFlinger|v4l2|ffmpeg' | tail -n 80",
                    timeoutMs = 4_000L
                )
                if (logRes.stdout.isNotBlank()) {
                    collected += logRes.stdout.lines()
                } else {
                    collected += "(No matching system lines)"
                }
            } else {
                collected += ""
                collected += "=== App Logcat ==="
                val plainRes = RootShellExecutor.runPlain(
                    arrayOf("logcat", "-d", "-t", "80", "-v", "time"),
                    timeoutMs = 3_000L
                )
                if (plainRes.stdout.isNotBlank()) {
                    collected += plainRes.stdout.lines()
                } else {
                    collected += "(No recent lines)"
                }
            }
            collected
        }
    }
}
