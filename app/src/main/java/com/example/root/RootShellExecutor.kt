package com.example.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader

data class RootCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false
) {
    val isSuccess: Boolean get() = !timedOut && exitCode == 0
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trim())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(stderr.trim())
            }
        }
}

/**
 * Executes real shell commands through `su` (Magisk / KernelSU / APatch)
 * strictly off the UI thread with bounded timeouts and safe POSIX quoting.
 */
object RootShellExecutor {

    private const val DEFAULT_TIMEOUT_MS = 6_000L

    fun shellQuote(value: String): String {
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }

    suspend fun runSu(
        command: String,
        useMountMaster: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): RootCommandResult = withContext(Dispatchers.IO) {
        val argv = if (useMountMaster) {
            arrayOf("su", "-mm", "-c", command)
        } else {
            arrayOf("su", "-c", command)
        }
        val primary = execute(argv, timeoutMs)
        if (useMountMaster && !primary.isSuccess && primary.exitCode != 0 &&
            primary.stderr.contains("invalid option", ignoreCase = true)
        ) {
            // Fallback for su binaries that do not support -mm
            execute(arrayOf("su", "-c", command), timeoutMs)
        } else {
            primary
        }
    }

    suspend fun runPlain(
        argv: Array<String>,
        timeoutMs: Long = 3_500L
    ): RootCommandResult = withContext(Dispatchers.IO) {
        execute(argv, timeoutMs)
    }

    private suspend fun execute(
        argv: Array<String>,
        timeoutMs: Long
    ): RootCommandResult {
        var process: Process? = null
        val result = withTimeoutOrNull(timeoutMs) {
            try {
                process = ProcessBuilder(*argv).start()
                val proc = process!!

                val stdoutBuilder = StringBuilder()
                val stderrBuilder = StringBuilder()

                val errThread = Thread {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.errorStream)).use { reader ->
                            var line: String? = reader.readLine()
                            while (line != null && stderrBuilder.length < 32_000) {
                                stderrBuilder.append(line).append('\n')
                                line = reader.readLine()
                            }
                        }
                    }
                }.apply {
                    isDaemon = true
                    start()
                }

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null && stdoutBuilder.length < 64_000) {
                        stdoutBuilder.append(line).append('\n')
                        line = reader.readLine()
                    }
                }

                errThread.join(1_000L)
                val code = proc.waitFor()
                RootCommandResult(
                    exitCode = code,
                    stdout = stdoutBuilder.toString().trim(),
                    stderr = stderrBuilder.toString().trim(),
                    timedOut = false
                )
            } catch (t: Throwable) {
                RootCommandResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = t.message ?: t.javaClass.simpleName,
                    timedOut = false
                )
            } finally {
                runCatching { process?.destroy() }
            }
        }

        return result ?: run {
            runCatching { process?.destroyForcibly() }
            RootCommandResult(
                exitCode = -2,
                stdout = "",
                stderr = "Command timed out after ${timeoutMs}ms",
                timedOut = true
            )
        }
    }
}
