package com.kimia.apkinstaller.tools

import android.content.Context
import android.os.StatFs
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.apps.AppManager
import com.kimia.apkinstaller.apps.AppSort
import java.io.File

/** Storage usage model for the Storage Analyzer tool. */
data class StorageStats(
    val internalTotalBytes: Long,
    val internalFreeBytes: Long,
    val internalAvailableBytes: Long,
    val appOwnBytes: Map<String, Long>,
    val topApps: List<TopApp>
) {
    data class TopApp(val packageName: String, val label: String, val sizeBytes: Long, val isSystem: Boolean)
}

/**
 * Sizes KIMIA can measure honestly without MANAGE_EXTERNAL_STORAGE:
 * filesystem totals (StatFs), its own directories, and installed apps'
 * public APK sizes. Private /data/data of other apps is off-limits on
 * modern Android and is reported as such.
 */
class StorageAnalyzer(
    private val context: Context,
    private val appManager: AppManager
) {
    fun analyze(topAppsLimit: Int = 15): StorageStats {
        val app = KimiaApp.require()
        val stat = StatFs(context.filesDir.absolutePath)
        val own = linkedMapOf<String, Long>()
        own["imports"] = dirSize(app.importsDir)
        own["backups"] = dirSize(app.backupsDir)
        own["exports"] = dirSize(app.exportsDir)
        own["work"] = dirSize(app.workDir)
        own["cache"] = dirSize(context.cacheDir)
        own["codeAndLib"] = dirSize(File(context.applicationInfo.sourceDir))

        val top = appManager.list(sort = AppSort.SIZE)
            .take(topAppsLimit.coerceIn(0, 100))
            .map { StorageStats.TopApp(it.packageName, it.label, it.sizeBytes, it.isSystem) }

        return StorageStats(
            internalTotalBytes = stat.totalBytes,
            internalFreeBytes = stat.freeBytes,
            internalAvailableBytes = stat.availableBytes,
            appOwnBytes = own,
            topApps = top
        )
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val f = stack.removeLast()
            if (f.isDirectory) {
                f.listFiles()?.forEach { stack.add(it) }
            } else {
                total += f.length()
            }
            if (total < 0) break // overflow guard (should not happen)
        }
        return total
    }
}
