package com.kimia.apkinstaller.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.core.QueueManager
import java.io.File

/**
 * Standard (non-root) engine based on [PackageInstaller] sessions.
 *
 * - One session per package group; base + splits written into the session.
 * - The system may require user confirmation (unknown-sources grant /
 *   risk prompt): STATUS_PENDING_USER_ACTION launches the system dialog and
 *   the job waits for the user's decision.
 * - No root, no Shizuku, no accessibility tricks — exactly the platform API.
 */
class PackageInstallerEngine(private val context: Context) : InstallEngine {

    override val id: String = "standard"

    override fun installGroup(
        files: List<File>,
        packageName: String?,
        options: InstallOptions,
        control: QueueManager.JobControl
    ): InstallOutcome {
        if (files.isEmpty()) return InstallOutcome.Failure("NO_FILES", "No APK files to install")
        val missing = files.firstOrNull { !it.isFile }
        if (missing != null) return InstallOutcome.Failure("FILE_MISSING", "Missing file: ${missing.name}")

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (!packageName.isNullOrBlank()) {
            try { params.setAppPackageName(packageName) } catch (_: Exception) { }
        }
        val totalBytes = files.sumOf { it.length() }
        if (totalBytes > 0) {
            try { params.setSize(totalBytes) } catch (_: Exception) { }
        }

        var session: PackageInstaller.Session? = null
        val sessionId = try {
            val id = installer.createSession(params)
            session = installer.openSession(id)
            id
        } catch (e: Exception) {
            return InstallOutcome.Failure("SESSION_CREATE_FAILED", e.message ?: "createSession failed")
        }

        val openSession = session ?: return InstallOutcome.Failure(
            "SESSION_CREATE_FAILED", "Session could not be opened"
        )

        try {
            var writtenTotal = 0L
            for (file in files) {
                if (control.isCancelled) {
                    openSession.abandon()
                    return InstallOutcome.Failure("CANCELLED", "Install cancelled")
                }
                val size = file.length()
                openSession.openWrite(file.name, 0, size).use { out ->
                    file.inputStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            if (control.isCancelled) {
                                out.close()
                                openSession.abandon()
                                return InstallOutcome.Failure("CANCELLED", "Install cancelled")
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            writtenTotal += read
                            if (totalBytes > 0) {
                                control.reportProgress(
                                    (writtenTotal.toFloat() / totalBytes.toFloat()) * 0.85f,
                                    "Writing ${file.name}…"
                                )
                            }
                        }
                    }
                    openSession.fsync(out)
                }
            }
            control.reportProgress(0.9f, "Committing…")

            val latch = SessionResultLatch()
            InstallResultReceiver.register(sessionId) { status, extras ->
                latch.status = status
                latch.extras = extras
                latch.done = status != PackageInstaller.STATUS_PENDING_USER_ACTION
            }
            // Cancel hook: abandon the session if the user cancels the job.
            control.onCancel { runCatching { openSession.abandon() } }

            val callbackIntent = Intent(KimiaApp.require(), InstallResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                context, sessionId, callbackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            openSession.commit(pending.intentSender)

            // Wait for the system verdict (may be a user-confirmation dialog).
            val deadline = System.currentTimeMillis() + 30 * 60 * 1000L // 30 min safety bound
            var launchedUserAction = false
            while (!latch.done) {
                if (control.isCancelled) {
                    runCatching { openSession.abandon() }
                    InstallResultReceiver.unregister(sessionId)
                    return InstallOutcome.Failure("CANCELLED", "Install cancelled")
                }
                if (System.currentTimeMillis() > deadline) {
                    InstallResultReceiver.unregister(sessionId)
                    runCatching { openSession.abandon() }
                    return InstallOutcome.Failure("TIMEOUT", "Timed out waiting for the system installer")
                }
                val st = latch.status
                val ex = latch.extras
                if (!latch.done && st == PackageInstaller.STATUS_PENDING_USER_ACTION && ex != null && !launchedUserAction) {
                    launchedUserAction = true
                    launchUserAction(ex)
                }
                Thread.sleep(200)
            }

            return when (latch.status) {
                PackageInstaller.STATUS_SUCCESS -> InstallOutcome.Success("Installed")
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    // Receiver consumed the callback early; relaunch if needed
                    // (should not happen: pending action keeps session alive,
                    // and our receiver is called again with the final status).
                    InstallOutcome.Failure("USER_ACTION_REQUIRED", "Confirmation was not completed")
                }
                else -> mapFailure(latch.status ?: PackageInstaller.STATUS_FAILURE, latch.extras)
            }
        } catch (e: Exception) {
            return InstallOutcome.Failure("INSTALL_EXCEPTION", e.message ?: e.javaClass.simpleName)
        } finally {
            try { openSession.close() } catch (_: Exception) { }
            InstallResultReceiver.unregister(sessionId)
        }
    }

    private fun launchUserAction(extras: Intent) {
        try {
            @Suppress("DEPRECATION")
            val confirm = extras.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            KimiaApp.require().startActivity(confirm)
        } catch (_: Exception) {
            // If launching fails the latch loop will time out with a clear error.
        }
    }

    private fun mapFailure(status: Int, extras: Intent?): InstallOutcome.Failure {
        val systemMessage = extras?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        return when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                InstallOutcome.Failure("ABORTED", systemMessage ?: "Install aborted (user or system)")
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                InstallOutcome.Failure("BLOCKED", systemMessage ?: "Install blocked by device policy or unknown-sources setting. Enable \"Install unknown apps\" for KIMIA in system Settings.")
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                InstallOutcome.Failure("CONFLICT", systemMessage ?: "Package conflict (signature mismatch or incompatible package). Uninstall the existing app first if intentional.")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                InstallOutcome.Failure("INCOMPATIBLE", systemMessage ?: "Package is incompatible with this device (Android version or CPU architecture).")
            PackageInstaller.STATUS_FAILURE_INVALID ->
                InstallOutcome.Failure("INVALID_APK", systemMessage ?: "The package file is invalid or corrupted.")
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                InstallOutcome.Failure("STORAGE", systemMessage ?: "Not enough storage space.")
            else ->
                InstallOutcome.Failure("INSTALL_FAILED", systemMessage ?: "Installation failed with status $status")
        }
    }
}
