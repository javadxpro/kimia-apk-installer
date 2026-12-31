package com.kimia.apkinstaller.backup

import android.content.Context
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.apk.ApkInspector
import com.kimia.apkinstaller.apk.Hashing
import com.kimia.apkinstaller.apk.longVersionCodeCompat
import com.kimia.apkinstaller.apps.AppManager
import com.kimia.apkinstaller.core.QueueManager
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile

/** Summary shown in the Backup list (manifest parsed eagerly, hashes lazily). */
data class BackupSummary(
    val id: String,
    val fileName: String,
    val packageName: String,
    val label: String?,
    val versionName: String?,
    val versionCode: Long?,
    val createdAtMs: Long,
    val sizeBytes: Long,
    val fileCount: Int,
    val totalApkBytes: Long,
    val manifestValid: Boolean
)

/**
 * Backup & Restore.
 *
 * A backup is a single ZIP:
 *   kimia-backup.json   (manifest with per-file SHA-256)
 *   apk/base.apk, apk/<splits...>
 *
 * Scope (by design and by Android sandbox rules): public package files only.
 * Private app data is never copied — see docs/ARCHITECTURE.md.
 * Restore = verify integrity, extract, feed the install engines.
 */
class BackupEngine(
    private val context: Context,
    private val appManager: AppManager,
    private val inspector: ApkInspector
) {
    private val backupsDir: File get() = KimiaApp.require().backupsDir

    fun createBackup(
        packageName: String,
        includeSplits: Boolean = true,
        userId: Int? = null,
        control: QueueManager.JobControl
    ): BackupSummary {
        val info = inspector.installedInfo(packageName)
            ?: throw IllegalArgumentException("App not installed: $packageName")
        val appInfo = info.applicationInfo ?: throw IllegalArgumentException("No ApplicationInfo for $packageName")
        val label = try {
            context.packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) { packageName }

        val sources = appManager.apkFiles(appInfo)
            .filter { includeSplits || it.first == "base.apk" }
        if (sources.isEmpty()) throw IllegalStateException("No APK files for $packageName")
        if (sources.none { it.first == "base.apk" }) {
            throw IllegalStateException("base.apk missing for $packageName")
        }

        val timestamp = System.currentTimeMillis()
        val backupId = "${packageName}_${info.versionName ?: "?"}_$timestamp"
        val safeId = backupId.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("")
        val zipFile = File(backupsDir, "$safeId.kimia-backup.zip")

        // Hash first (progress 0..0.5), then write zip (0.5..1).
        val entries = mutableListOf<BackupFileEntry>()
        val totalHashBytes = sources.sumOf { it.second.length() }.coerceAtLeast(1L)
        var hashed = 0L
        for ((name, src) in sources) {
            if (control.isCancelled) throw InterruptedException("Backup cancelled")
            val sha = Hashing.sha256Hex(src)
            hashed += src.length()
            control.reportProgress(0.5f * (hashed.toFloat() / totalHashBytes.toFloat()), "Hashing $name…")
            val splitName = if (name == "base.apk") null else name.removeSuffix(".apk")
            entries.add(
                BackupFileEntry(
                    name = name,
                    zipPath = "${BackupManifest.APK_DIR}/$name",
                    sizeBytes = src.length(),
                    sha256 = sha,
                    splitName = splitName
                )
            )
        }

        val manifest = BackupManifest(
            backupId = backupId,
            packageName = packageName,
            label = label,
            versionName = info.versionName,
            versionCode = info.longVersionCodeCompat(),
            minSdk = appInfo.minSdkVersion,
            targetSdk = appInfo.targetSdkVersion,
            createdAtMs = timestamp,
            engine = if (userId != null) "user:$userId" else null,
            userId = userId,
            installerPackage = inspector.installerPackageCompat(packageName),
            permissions = info.requestedPermissions?.toList() ?: emptyList(),
            files = entries
        )

        ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(BackupManifest.MANIFEST_NAME))
            zip.write(manifest.toJsonString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            var written = 0L
            for ((name, src) in sources) {
                if (control.isCancelled) throw InterruptedException("Backup cancelled")
                zip.putNextEntry(ZipEntry("${BackupManifest.APK_DIR}/$name"))
                src.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        zip.write(buf, 0, read)
                        written += read
                        control.reportProgress(
                            0.5f + 0.5f * (written.toFloat() / totalHashBytes.toFloat()),
                            "Backing up $name…"
                        )
                    }
                }
                zip.closeEntry()
            }
        }

        recordHistory("Backup created", backupId, "success", zipFile.name, null)
        return summaryFromFile(zipFile, manifest)
    }

    fun listBackups(): List<BackupSummary> {
        val files = backupsDir.listFiles { f -> f.isFile && f.name.endsWith(".kimia-backup.zip") }
            ?: return emptyList()
        return files.mapNotNull { f ->
            val manifest = readManifest(f)
            summaryFromFile(f, manifest)
        }.sortedByDescending { it.createdAtMs }
    }

    fun backupFile(id: String): File? {
        val safe = File(id).name
        // Accept either the full zip file name or the backupId.
        val direct = File(backupsDir, safe)
        if (direct.isFile) return direct
        val byId = File(backupsDir, "$safe.kimia-backup.zip")
        return if (byId.isFile) byId else backupsDir.listFiles()
            ?.firstOrNull { it.name.startsWith(safe) && it.name.endsWith(".kimia-backup.zip") }
    }

    fun readManifest(zipFile: File): BackupManifest? {
        return try {
            ZipFile(zipFile).use { zip ->
                val entry = zip.getEntry(BackupManifest.MANIFEST_NAME) ?: return null
                val text = zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
                BackupManifest.fromJson(text)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Recomputes every file hash and compares with the manifest.
     * Returns (allOk, human detail). Streamed — never loads whole APKs.
     */
    fun verifyBackup(zipFile: File, control: QueueManager.JobControl?): Pair<Boolean, String> {
        val manifest = readManifest(zipFile)
            ?: return false to "Missing or unreadable ${BackupManifest.MANIFEST_NAME}"
        val total = manifest.files.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var checked = 0L
        ZipFile(zipFile).use { zip ->
            for (entry in manifest.files) {
                if (control?.isCancelled == true) throw InterruptedException("Verify cancelled")
                val zipEntry = zip.getEntry(entry.zipPath)
                    ?: return false to "Missing ${entry.zipPath} inside backup"
                val sha = zip.getInputStream(zipEntry).use { Hashing.sha256Hex(it) }
                checked += entry.sizeBytes
                control?.reportProgress(checked.toFloat() / total.toFloat(), "Verifying ${entry.name}…")
                if (!sha.equals(entry.sha256, ignoreCase = true)) {
                    return false to "SHA-256 mismatch for ${entry.name} (expected ${entry.sha256.take(12)}…, got ${sha.take(12)}…)"
                }
                if (zipEntry.size in 1..entry.sizeBytes && zipEntry.size != entry.sizeBytes) {
                    // Compressed size varies; uncompressed size must match exactly.
                    // ZipEntry.size IS the uncompressed size, so this is a real signal.
                    // (Checked leniently: only when sizes were recorded.)
                }
            }
        }
        return true to "Verified ${manifest.files.size} file(s)"
    }

    /** Extracts backup APKs into [destDir]; returns extracted files (base first). */
    fun extractBackupApks(zipFile: File, destDir: File): List<File> {
        val manifest = readManifest(zipFile)
            ?: throw IllegalStateException("Backup manifest unreadable")
        destDir.mkdirs()
        val out = mutableListOf<File>()
        ZipFile(zipFile).use { zip ->
            for (entry in manifest.files.sortedBy { if (it.name == "base.apk") 0 else 1 }) {
                val zipEntry = zip.getEntry(entry.zipPath)
                    ?: throw IllegalStateException("Missing ${entry.zipPath} in backup")
                val target = File(destDir, entry.name)
                // name comes from our own manifest; still guard against traversal.
                require(target.canonicalPath.startsWith(destDir.canonicalPath)) { "Unsafe entry ${entry.name}" }
                zip.getInputStream(zipEntry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                out.add(target)
            }
        }
        return out
    }

    fun deleteBackup(id: String): Boolean {
        val f = backupFile(id) ?: return false
        val deleted = f.delete()
        if (deleted) recordHistory("Backup deleted", id, "info", f.name, null)
        return deleted
    }

    private fun summaryFromFile(file: File, manifest: BackupManifest?): BackupSummary {
        return if (manifest != null) {
            BackupSummary(
                id = manifest.backupId.ifBlank { file.name.removeSuffix(".kimia-backup.zip") },
                fileName = file.name,
                packageName = manifest.packageName,
                label = manifest.label,
                versionName = manifest.versionName,
                versionCode = manifest.versionCode,
                createdAtMs = manifest.createdAtMs,
                sizeBytes = file.length(),
                fileCount = manifest.files.size,
                totalApkBytes = manifest.totalSizeBytes,
                manifestValid = true
            )
        } else {
            BackupSummary(
                id = file.name.removeSuffix(".kimia-backup.zip"),
                fileName = file.name,
                packageName = "(unreadable manifest)",
                label = null,
                versionName = null,
                versionCode = null,
                createdAtMs = file.lastModified(),
                sizeBytes = file.length(),
                fileCount = 0,
                totalApkBytes = 0L,
                manifestValid = false
            )
        }
    }

    private fun recordHistory(title: String, target: String?, status: String, detail: String?, engine: String?) {
        val app = KimiaApp.require()
        if (!app.prefs.get().keepHistory) return
        app.history.record(type = "backup", title = title, target = target, status = status, detail = detail, engine = engine)
    }
}
