package com.kimia.apkinstaller.install

import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.root.RootShell
import java.io.File

/**
 * Root engine: silent installation through the platform `pm` command
 * (`pm install` for a single APK, `pm install-multiple` for base+splits).
 *
 * Runs only after the user explicitly granted root to KIMIA (Magisk /
 * KernelSU / APatch prompt). File paths are single-quote escaped before
 * being embedded in the `su -c` command string.
 */
class RootInstaller : InstallEngine {

    override val id: String = "root"

    override fun installGroup(
        files: List<File>,
        packageName: String?,
        options: InstallOptions,
        control: QueueManager.JobControl
    ): InstallOutcome {
        val app = KimiaApp.require()
        if (!app.rootManager.status(force = false).isGranted) {
            // One explicit probe attempt: the user chose Root mode, so asking
            // the manager now is expected behaviour (button labelled as such).
            if (!app.rootManager.probeRoot().isGranted) {
                return InstallOutcome.Failure(
                    "ROOT_REQUIRED",
                    "Root is not granted. Grant KIMIA superuser access in your root manager, or use Standard mode."
                )
            }
        }
        if (files.isEmpty()) return InstallOutcome.Failure("NO_FILES", "No APK files to install")
        val missing = files.firstOrNull { !it.isFile }
        if (missing != null) return InstallOutcome.Failure("FILE_MISSING", "Missing file: ${missing.name}")

        control.onCancel { RootShell.killForJob(control.jobId) }
        control.reportProgress(0.15f, "Root install via pm…")

        val userId = options.userId ?: app.rootManager.currentUserId()
        val args = mutableListOf<String>()
        val isMultiple = files.size > 1
        args.add(if (isMultiple) "pm install-multiple" else "pm install")
        args.add("-r")
        if (options.allowDowngrade) args.add("-d")
        if (options.allowTestOnly) args.add("-t")
        if (options.grantAllRuntimePermissions) args.add("-g")
        if (!options.installerPackageName.isNullOrBlank()) {
            args.add("-i"); args.add(options.installerPackageName)
        }
        // --user is supported by pm install; install-multiple accepts it on
        // modern Android. Only pass when targeting a non-current user to
        // maximise compatibility with older pm implementations.
        if (userId != app.rootManager.currentUserId()) {
            args.add("--user"); args.add(userId.toString())
        }
        for (f in files) args.add(shellQuote(f.absolutePath))

        val command = args.joinToString(" ")
        val result = RootShell.exec(command, timeoutMs = 10 * 60 * 1000L, jobId = control.jobId)
        if (control.isCancelled) {
            return InstallOutcome.Failure("CANCELLED", "Root install cancelled")
        }
        control.reportProgress(0.95f, "Verifying result…")

        val output = result.combinedOutput
        val successLine = output.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }
        if (result.isSuccess() && successLine) {
            return InstallOutcome.Success("Installed (root)")
        }
        if (result.isSuccess() && output.contains("Success")) {
            return InstallOutcome.Success("Installed (root)")
        }
        val failure = Regex("""Failure \[([^\]]+)\]:?\s*(.*)""").find(output)
        val code = failure?.groupValues?.getOrNull(1)?.trim()
        val msg = failure?.groupValues?.getOrNull(2)?.trim()
        return when {
            result.timedOut -> InstallOutcome.Failure("TIMEOUT", "pm timed out after 10 minutes")
            code != null -> InstallOutcome.Failure(code, humanizePmError(code, msg ?: output))
            output.isNotBlank() -> InstallOutcome.Failure("PM_FAILED", humanizePmError(null, output))
            else -> InstallOutcome.Failure("PM_FAILED", "pm exited with code ${result.exitCode}: ${result.stderr.ifBlank { "no output" }}")
        }
    }

    fun humanizePmError(code: String?, raw: String): String {
        val hint = when (code) {
            "INSTALL_FAILED_VERSION_DOWNGRADE" ->
                "Downgrade blocked. Enable \"Allow downgrade\" or uninstall the newer version first."
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE", "INSTALL_FAILED_INCONSISTENT_CERTIFICATES" ->
                "Signature mismatch with the installed app. Uninstall it first if replacing it is intentional."
            "INSTALL_FAILED_ALREADY_EXISTS" ->
                "Package already exists with a different signature."
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" ->
                "Not enough storage space."
            "INSTALL_FAILED_INVALID_APK" ->
                "Invalid or corrupted APK."
            "INSTALL_FAILED_NO_MATCHING_ABIS" ->
                "No native code matches this device's architectures."
            "INSTALL_FAILED_OLDER_SDK" ->
                "Package requires a newer Android version."
            "INSTALL_PARSE_FAILED_NOT_APK", "INSTALL_PARSE_FAILED_NO_CERTIFICATES" ->
                "File is not a valid APK (parse failure)."
            "INSTALL_FAILED_TEST_ONLY" ->
                "Package is test-only. Enable \"Allow test-only\" in Root mode."
            "INSTALL_FAILED_PERMISSION_MODEL_DOWNGRADE" ->
                "Permission model downgrade is blocked by the system."
            else -> null
        }
        val base = raw.ifBlank { code ?: "pm failed" }
        return if (hint != null) "$hint ($base)" else base
    }

    /** Single-quote a token for POSIX sh (the shell `su` spawns). */
    fun shellQuote(token: String): String =
        "'" + token.replace("'", "'\\''") + "'"
}
