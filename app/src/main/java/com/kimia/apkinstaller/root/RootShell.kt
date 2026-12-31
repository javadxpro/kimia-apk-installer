package com.kimia.apkinstaller.root

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Root command execution.
 *
 * SECURITY MODEL: this class is the *only* place in the app that runs `su`.
 * It is never exposed to JavaScript: the bridge only calls typed, allow-listed
 * operations (pm install/uninstall/enable/disable, diagnostics probes). There
 * is deliberately no "run arbitrary shell command" bridge method.
 *
 * Commands are executed as `su -c <command>` with argv passed via
 * ProcessBuilder (no local shell interpolation). Callers must still quote
 * file paths embedded in the command string (see RootInstaller).
 */
object RootShell {

    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean = false,
        val durationMs: Long = 0L
    ) {
        val combinedOutput: String get() = (stdout + "\n" + stderr).trim()
        fun isSuccess(): Boolean = exitCode == 0 && !timedOut
    }

    /** Live handles so a queue cancellation can kill the running process. */
    private val running = mutableMapOf<String, Process>()

    fun register(jobId: String, process: Process) {
        synchronized(running) { running[jobId] = process }
    }

    fun unregister(jobId: String) {
        synchronized(running) { running.remove(jobId) }
    }

    fun killForJob(jobId: String) {
        val p = synchronized(running) { running.remove(jobId) } ?: return
        try {
            p.destroy()
            // Give it a moment, then force.
            Thread.sleep(150)
            if (p.isAlive) p.destroyForcibly()
        } catch (_: Exception) { }
    }

    fun exec(command: String, timeoutMs: Long = 15_000L, jobId: String? = null): Result {
        return execArgv(listOf("su", "-c", command), timeoutMs, jobId)
    }

    fun execArgv(argv: List<String>, timeoutMs: Long = 15_000L, jobId: String? = null): Result {
        val start = System.currentTimeMillis()
        var process: Process? = null
        return try {
            val pb = ProcessBuilder(argv)
            pb.redirectErrorStream(false)
            process = pb.start()
            val proc = process
            if (jobId != null) register(jobId, proc)

            val outBuf = StringBuffer()
            val errBuf = StringBuffer()
            val pool = Executors.newFixedThreadPool(2)
            pool.execute {
                BufferedReader(InputStreamReader(proc.inputStream)).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) {
                        synchronized(outBuf) { outBuf.appendLine(line) }
                    }
                }
            }
            pool.execute {
                BufferedReader(InputStreamReader(proc.errorStream)).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) {
                        synchronized(errBuf) { errBuf.appendLine(line) }
                    }
                }
            }
            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                try { proc.waitFor(500, TimeUnit.MILLISECONDS) } catch (_: Exception) { }
            }
            // Let reader threads drain briefly.
            pool.shutdown()
            pool.awaitTermination(400, TimeUnit.MILLISECONDS)
            pool.shutdownNow()
            Result(
                exitCode = if (finished) proc.exitValue() else -1,
                stdout = synchronized(outBuf) { outBuf.toString() },
                stderr = synchronized(errBuf) { errBuf.toString() },
                timedOut = !finished,
                durationMs = System.currentTimeMillis() - start
            )
        } catch (e: Exception) {
            Result(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: e.javaClass.simpleName,
                durationMs = System.currentTimeMillis() - start
            )
        } finally {
            if (jobId != null) unregister(jobId)
            process?.let { if (it.isAlive) it.destroy() }
        }
    }

    /** Runs a non-root device shell command (getprop, pm list users w/o root fails gracefully). */
    fun execLocal(command: String, timeoutMs: Long = 10_000L): Result =
        execArgv(listOf("sh", "-c", command), timeoutMs)
}
