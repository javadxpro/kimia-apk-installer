package com.kimia.apkinstaller.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.apk.ApkInspector
import com.kimia.apkinstaller.apk.longVersionCodeCompat
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.root.RootShell
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Installed-app summary for the Application Manager list. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int?,
    val targetSdk: Int?,
    val isSystem: Boolean,
    val enabled: Boolean,
    val installerPackage: String?,
    /** base.apk (+ splits) on-disk size. */
    val sizeBytes: Long,
    val firstInstallTimeMs: Long,
    val lastUpdateTimeMs: Long,
    val splitCount: Int
)

enum class AppFilter { ALL, USER, SYSTEM }
enum class AppSort { NAME, SIZE, UPDATED, INSTALLED }

/**
 * Application Manager operations.
 *
 * - Listing/detail rely on PackageManager (+ QUERY_ALL_PACKAGES).
 * - Extraction copies public APK files only (sourceDir + splitSourceDirs) to
 *   the exports directory — private /data/data content is never touched.
 * - Enable/disable and quiet uninstall require root (`pm ... --user N`);
 *   without root the standard system UI is launched instead (honest fallback).
 */
class AppManager(
    private val context: Context,
    private val inspector: ApkInspector
) {
    private val pm: PackageManager get() = context.packageManager

    fun list(filter: AppFilter = AppFilter.ALL, query: String = "", sort: AppSort = AppSort.NAME): List<InstalledApp> {
        val flags = PackageManager.GET_META_DATA
        val packages = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
            }
        } catch (_: Exception) {
            emptyList()
        }
        val q = query.trim().lowercase()
        val apps = packages.mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            val label = try { pm.getApplicationLabel(appInfo).toString() } catch (_: Exception) { info.packageName }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (filter == AppFilter.USER && isSystem) return@mapNotNull null
            if (filter == AppFilter.SYSTEM && !isSystem) return@mapNotNull null
            if (q.isNotEmpty() && !label.lowercase().contains(q) && !info.packageName.lowercase().contains(q)) return@mapNotNull null
            val size = apkFilesSize(appInfo)
            InstalledApp(
                packageName = info.packageName,
                label = label,
                versionName = info.versionName,
                versionCode = info.longVersionCodeCompat(),
                minSdk = appInfo.minSdkVersion,
                targetSdk = appInfo.targetSdkVersion,
                isSystem = isSystem,
                enabled = appInfo.enabled,
                installerPackage = inspector.installerPackageCompat(info.packageName),
                sizeBytes = size,
                firstInstallTimeMs = info.firstInstallTime,
                lastUpdateTimeMs = info.lastUpdateTime,
                splitCount = appInfo.splitSourceDirs?.size ?: 0
            )
        }
        return when (sort) {
            AppSort.NAME -> apps.sortedBy { it.label.lowercase() }
            AppSort.SIZE -> apps.sortedByDescending { it.sizeBytes }
            AppSort.UPDATED -> apps.sortedByDescending { it.lastUpdateTimeMs }
            AppSort.INSTALLED -> apps.sortedByDescending { it.firstInstallTimeMs }
        }
    }

    fun detail(packageName: String) = inspector.installedInfo(packageName)

    fun appInfo(packageName: String): ApplicationInfo? = try {
        @Suppress("DEPRECATION")
        pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
    } catch (_: Exception) { null }

    fun apkFiles(appInfo: ApplicationInfo): List<Pair<String, File>> {
        val out = mutableListOf<Pair<String, File>>()
        appInfo.sourceDir?.let { src ->
            val f = File(src)
            if (f.isFile) out.add("base.apk" to f)
        }
        appInfo.splitSourceDirs?.forEachIndexed { idx, path ->
            val f = File(path)
            if (f.isFile) {
                val splitName = appInfo.splitNames?.getOrNull(idx) ?: "split_$idx"
                out.add("$splitName.apk" to f)
            }
        }
        return out
    }

    fun apkFilesSize(appInfo: ApplicationInfo): Long =
        apkFiles(appInfo).sumOf { it.second.length() }

    /** Directory name used for extracted apps / backups. */
    fun exportDirName(label: String, versionName: String?, packageName: String): String {
        val safeLabel = label.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == ' ') it else '_' }
            .joinToString("").trim().trim('.').take(40).ifEmpty { "app" }
        val ver = versionName?.map { if (it.isLetterOrDigit() || it == '.' || it == '-') it else '_' }?.joinToString("") ?: "?"
        return "${safeLabel}_v$ver"
    }

    /**
     * Extracts base (+ optional splits) into exports/<name>/. Returns dir.
     * Progress reported through [control] when running as a job.
     */
    fun extractApp(
        packageName: String,
        includeSplits: Boolean = true,
        control: QueueManager.JobControl? = null
    ): File {
        val info = inspector.installedInfo(packageName)
            ?: throw IllegalArgumentException("App not installed: $packageName")
        val appInfo = info.applicationInfo ?: throw IllegalArgumentException("No ApplicationInfo for $packageName")
        val label = try { pm.getApplicationLabel(appInfo).toString() } catch (_: Exception) { packageName }
        val app = KimiaApp.require()
        val dir = File(app.exportsDir, exportDirName(label, info.versionName, packageName)).apply { mkdirs() }
        val files = apkFiles(appInfo).filter { includeSplits || it.first == "base.apk" }
        if (files.isEmpty()) throw IllegalStateException("No APK files found for $packageName")
        val total = files.sumOf { it.second.length() }.coerceAtLeast(1L)
        var done = 0L
        for ((name, src) in files) {
            if (control?.isCancelled == true) throw InterruptedException("Extract cancelled")
            val dest = File(dir, name)
            src.inputStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                        done += read
                        control?.reportProgress(done.toFloat() / total.toFloat(), "Extracting $name…")
                    }
                }
            }
        }
        return dir
    }

    /** Zips an extracted export directory into a single shareable file in cache/share. */
    fun zipExportDir(dir: File): File {
        val app = KimiaApp.require()
        val zip = File(app.shareCacheDir, dir.name + ".zip")
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach { f ->
                out.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        return zip
    }

    /**
     * Enable/disable. With root: `pm enable/disable --user N`.
     * Without root: opens the system App info screen (state unchanged) and
     * reports launchedSystemUi=true so the UI can explain honestly.
     */
    fun setEnabled(packageName: String, enabled: Boolean, userId: Int?): SetEnabledResult {
        val app = KimiaApp.require()
        if (app.rootManager.status(force = false).isGranted) {
            val uid = userId ?: app.rootManager.currentUserId()
            val verb = if (enabled) "enable" else "disable-user"
            val r = RootShell.exec("pm $verb --user $uid ${shellQuoteArg(packageName)}", timeoutMs = 30_000L)
            val ok = r.exitCode == 0
            return SetEnabledResult(
                success = ok,
                message = if (ok) (if (enabled) "Enabled" else "Disabled (user $uid)") else r.combinedOutput.ifBlank { "pm failed" },
                launchedSystemUi = false
            )
        }
        openAppSettings(packageName)
        return SetEnabledResult(
            success = false,
            message = "Requires root. System App info opened instead — use \"Disable\" there if available.",
            launchedSystemUi = true
        )
    }

    data class SetEnabledResult(val success: Boolean, val message: String, val launchedSystemUi: Boolean)

    /**
     * Uninstall. With root: `pm uninstall --user N [-k] pkg` (silent).
     * Without root: standard ACTION_DELETE confirmation UI.
     */
    fun uninstall(packageName: String, keepData: Boolean, userId: Int?, control: QueueManager.JobControl): Pair<Boolean, String> {
        val app = KimiaApp.require()
        if (app.rootManager.status(force = false).isGranted) {
            control.onCancel { RootShell.killForJob(control.jobId) }
            val uid = userId ?: app.rootManager.currentUserId()
            val keepFlag = if (keepData) "-k " else ""
            val r = RootShell.exec(
                "pm uninstall ${keepFlag}--user $uid ${shellQuoteArg(packageName)}",
                timeoutMs = 120_000L, jobId = control.jobId
            )
            val ok = r.combinedOutput.contains("Success", ignoreCase = true)
            return ok to if (ok) "Uninstalled" else r.combinedOutput.ifBlank { "pm uninstall failed (exit ${r.exitCode})" }
        }
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
        return true to "System uninstall dialog shown"
    }

    fun openAppSettings(packageName: String) {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            KimiaApp.require().startActivity(intent)
        } catch (_: Exception) { }
    }

    fun openApp(packageName: String): Boolean {
        val launch = pm.getLaunchIntentForPackage(packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun shellQuoteArg(token: String): String =
        "'" + token.replace("'", "'\\''") + "'"
}
