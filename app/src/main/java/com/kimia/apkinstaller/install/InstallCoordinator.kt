package com.kimia.apkinstaller.install

import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.apk.ApkInspector
import com.kimia.apkinstaller.apk.longVersionCodeCompat
import com.kimia.apkinstaller.apk.VersionComparator
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.profiles.InstallMode
import java.io.File

/** Files prepared for one install job, plus optional cleanup (extraction dirs). */
class PreparedWork(
    val files: List<File>,
    val packageName: String?,
    val cleanup: (() -> Unit)? = null
)

/**
 * Installation orchestration:
 *  - engine selection (AUTO / ROOT / STANDARD),
 *  - pre-flight checks (downgrade & signature conflicts) with honest errors,
 *  - queue submission, progress, history recording.
 *
 * Downgrade policy: without root, Android can never downgrade silently;
 * the coordinator fails fast with guidance instead of letting the system
 * produce a cryptic error. With root, `pm install -d` is used when allowed.
 */
class InstallCoordinator(
    private val app: KimiaApp,
    private val inspector: ApkInspector
) {
    private val standardEngine = PackageInstallerEngine(app)
    private val rootEngine = RootInstaller()

    /**
     * Enqueues an install job. [prepare] runs on the queue worker (file
     * extraction for bundles happens there, with progress).
     * Returns the job id.
     */
    fun enqueue(
        title: String,
        options: InstallOptions,
        prepare: (QueueManager.JobControl) -> PreparedWork
    ): String {
        return app.queue.submit(QueueManager.JobType.INSTALL, title) { control ->
            var work: PreparedWork? = null
            try {
                control.reportProgress(0.03f, "Preparing package…")
                work = prepare(control)
                val w = work ?: return@submit QueueManager.Outcome.Failure("PREPARE_FAILED", "Package preparation failed")

                val engine = resolveEngine(options, w, control)
                    ?: return@submit lastPreflightFailure

                control.reportProgress(0.08f, "Installing…")
                val outcome = engine.installGroup(w.files, w.packageName, options, control)
                when (outcome) {
                    is InstallOutcome.Success -> {
                        recordHistory(title, w.packageName, "success", outcome.message, engine.id)
                        QueueManager.Outcome.Success(outcome.message)
                    }
                    is InstallOutcome.Failure -> {
                        recordHistory(title, w.packageName, "failed", "${outcome.code}: ${outcome.message}", engine.id)
                        if (outcome.code == "CANCELLED") {
                            QueueManager.Outcome.Failure("CANCELLED", outcome.message)
                        } else {
                            QueueManager.Outcome.Failure(outcome.code, outcome.message)
                        }
                    }
                }
            } catch (e: Exception) {
                recordHistory(title, null, "failed", e.message ?: e.javaClass.simpleName, null)
                QueueManager.Outcome.Failure("EXCEPTION", e.message ?: "Install failed unexpectedly")
            } finally {
                try { work?.cleanup?.invoke() } catch (_: Exception) { }
            }
        }
    }

    // Set by resolveEngine when pre-flight fails; read immediately after.
    @Volatile
    private var lastPreflightFailure: QueueManager.Outcome.Failure =
        QueueManager.Outcome.Failure("PREFLIGHT", "Pre-flight check failed")

    private fun resolveEngine(
        options: InstallOptions,
        work: PreparedWork,
        control: QueueManager.JobControl
    ): InstallEngine? {
        // --- Pre-flight: downgrade + signature conflict detection ---------
        val pkg = work.packageName
        var installedVersionCode: Long? = null
        var installedVersionName: String? = null
        var installedSigner: String? = null
        if (!pkg.isNullOrBlank()) {
            val installed = inspector.installedInfo(pkg)
            if (installed != null) {
                installedVersionCode = installed.longVersionCodeCompat()
                installedVersionName = installed.versionName
                val sig = inspector.readSignature(installed)
                installedSigner = sig?.certificates?.firstOrNull()?.sha256Fingerprint
            }
        }

        val baseFile = work.files.firstOrNull()?.takeIf { it.isFile }
        val candidate = baseFile?.let { runCatching { inspector.inspectFile(it, computeHash = false) }.getOrNull() }
        val candidateCode = candidate?.versionCode
        val candidateName = candidate?.versionName
        val candidateSigner = candidate?.primarySha256

        val isDowngrade = VersionComparator.isDowngrade(
            candidateCode, installedVersionCode, candidateName, installedVersionName
        )
        if (isDowngrade && !options.allowDowngrade) {
            lastPreflightFailure = QueueManager.Outcome.Failure(
                "VERSION_DOWNGRADE",
                "This package ($candidateName/$candidateCode) is older than the installed version " +
                    "($installedVersionName/$installedVersionCode). Enable \"Allow downgrade\" (root mode) " +
                    "or uninstall the current version first."
            )
            recordHistory("Install", pkg, "failed", lastPreflightFailure.message, null)
            return null
        }

        if (installedSigner != null && candidateSigner != null && installedSigner != candidateSigner) {
            lastPreflightFailure = QueueManager.Outcome.Failure(
                "SIGNATURE_CONFLICT",
                "Signer certificate does not match the installed app. Android forbids updating with a " +
                    "different signature. Uninstall the existing app first if this replacement is intentional."
            )
            recordHistory("Install", pkg, "failed", lastPreflightFailure.message, null)
            return null
        }

        // --- Engine selection ----------------------------------------------
        return when (options.mode) {
            InstallMode.ROOT -> {
                if (!app.rootManager.status(force = false).isGranted && !app.rootManager.probeRoot().isGranted) {
                    lastPreflightFailure = QueueManager.Outcome.Failure(
                        "ROOT_REQUIRED",
                        "Root mode requested but superuser access is not granted to KIMIA."
                    )
                    recordHistory("Install", pkg, "failed", lastPreflightFailure.message, "root")
                    null
                } else rootEngine
            }
            InstallMode.STANDARD -> {
                if (isDowngrade && options.allowDowngrade) {
                    lastPreflightFailure = QueueManager.Outcome.Failure(
                        "DOWNGRADE_REQUIRES_ROOT",
                        "Standard mode cannot downgrade an installed app. Use Root mode with \"Allow downgrade\", or uninstall the current version first."
                    )
                    recordHistory("Install", pkg, "failed", lastPreflightFailure.message, "standard")
                    null
                } else standardEngine
            }
            InstallMode.AUTO -> {
                val rootGranted = app.rootManager.status(force = false).isGranted
                when {
                    rootGranted -> rootEngine
                    isDowngrade && options.allowDowngrade -> {
                        lastPreflightFailure = QueueManager.Outcome.Failure(
                            "DOWNGRADE_REQUIRES_ROOT",
                            "Downgrade requires root. Grant KIMIA superuser access or uninstall the current version first."
                        )
                        recordHistory("Install", pkg, "failed", lastPreflightFailure.message, "auto")
                        null
                    }
                    else -> standardEngine
                }
            }
        }
    }

    private fun recordHistory(title: String, target: String?, status: String, detail: String?, engine: String?) {
        if (!app.prefs.get().keepHistory) return
        app.history.record(
            type = "install", title = title, target = target,
            status = status, detail = detail, engine = engine
        )
    }
}
