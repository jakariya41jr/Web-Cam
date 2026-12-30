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
 * Lightweight, non-blocking diagnostics log collector for direct root VirtualCam.
 * Pulls internal app events, the root daemon log file, and optional root logcat lines.
 */
object LogCollector {
    private const val MAX_INTERNAL_LINES = 80
    private val internalEvents = ConcurrentLinkedDeque<String>()

    fun recordEvent(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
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
            collected += "=== VirtualCam App Events ==="
            val events = getInternalEvents()
            if (events.isEmpty()) {
                collected += "(No local app diagnostic events yet)"
            } else {
                collected += events
            }

            if (useRoot) {
                collected += ""
                collected += "=== Root Daemon Log (${VirtualCamConstants.ROOT_DAEMON_LOG_FILE}) ==="
                val daemonRes = RootShellExecutor.runSu(
                    "if [ -f ${VirtualCamConstants.ROOT_DAEMON_LOG_FILE} ]; then tail -n 80 ${VirtualCamConstants.ROOT_DAEMON_LOG_FILE}; else echo '(No root daemon log yet)'; fi",
                    timeoutMs = 3_500L
                )
                if (daemonRes.stdout.isNotBlank()) {
                    collected += daemonRes.stdout.lines()
                } else {
                    collected += "(Root daemon log unavailable: ${daemonRes.stderr.ifBlank { "root denied" }})"
                }

                collected += ""
                collected += "=== Root Logcat (Camera / Audio / V4L2 / VirtualCam) ==="
                val logRes = RootShellExecutor.runSu(
                    "logcat -d -t 220 -v time | grep -iE 'VirtualCam|RootDaemon|cameraserver|AudioFlinger|AudioRecord|v4l2|ffmpeg' | tail -n 100",
                    timeoutMs = 4_000L
                )
                if (logRes.stdout.isNotBlank()) {
                    collected += logRes.stdout.lines()
                } else {
                    collected += "(No matching root log lines or root access denied)"
                }
            } else {
                collected += ""
                collected += "=== App Logcat (Non-Root) ==="
                val plainRes = RootShellExecutor.runPlain(
                    arrayOf("logcat", "-d", "-t", "100", "-v", "time"),
                    timeoutMs = 3_000L
                )
                if (plainRes.stdout.isNotBlank()) {
                    collected += plainRes.stdout.lines()
                } else {
                    collected += "(No recent app log lines)"
                }
            }
            collected
        }
    }
}
