package com.kimia.apkinstaller

import android.app.Application
import com.kimia.apkinstaller.core.HistoryStore
import com.kimia.apkinstaller.core.JobNotifier
import com.kimia.apkinstaller.core.JsonValue
import com.kimia.apkinstaller.core.Prefs
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.files.ImportManager
import com.kimia.apkinstaller.root.RootManager
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Application singleton: owns the shared stores (settings, history, queue,
 * file intake, root detection) and the app's on-device directories.
 *
 * Directory layout (internal files dir — private to the app):
 *   imports/    APK/XAPK/APKM files copied in for inspection/installation
 *   work/       temporary extraction of bundles while a job runs
 *   backups/    KIMIA backup ZIPs
 *   exports/    extracted APKs / exported JSON reports (shareable)
 */
class KimiaApp : Application() {

    lateinit var prefs: Prefs
        private set
    lateinit var history: HistoryStore
        private set
    lateinit var queue: QueueManager
        private set
    lateinit var imports: ImportManager
        private set
    lateinit var rootManager: RootManager
        private set
    lateinit var notifier: JobNotifier
        private set

    /** Bridge pool: short/medium native calls invoked from JavaScript. */
    val bridgePool: ExecutorService = Executors.newFixedThreadPool(4)

    /**
     * Event sink installed by MainActivity (the WebView bridge).
     * Name is an event type ("job", "imports", "rootStatus", ...).
     */
    @Volatile
    var eventSink: ((String, JsonValue) -> Unit)? = null

    val importsDir: File get() = File(filesDir, "imports").apply { mkdirs() }
    val workDir: File get() = File(filesDir, "work").apply { mkdirs() }
    val backupsDir: File get() = File(filesDir, "backups").apply { mkdirs() }
    val exportsDir: File get() = File(filesDir, "exports").apply { mkdirs() }
    val shareCacheDir: File get() = File(cacheDir, "share").apply { mkdirs() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        history = HistoryStore(File(filesDir, "history.jsonl"), maxEntries = 1000)
        notifier = JobNotifier(this)
        rootManager = RootManager(this)
        imports = ImportManager(importsDir, workDir)

        queue = QueueManager(object : QueueManager.Listener {
            override fun onChanged(job: QueueManager.Job) {
                val dto = com.kimia.apkinstaller.bridge.JobDtos.jobToJson(job)
                eventSink?.invoke("job", dto)
                notifier.onJobChanged(job)
            }
        })
        queue.start()

        // Warm *passive* root detection (manager packages / su paths) without
        // ever prompting for su at startup; probing requires explicit user action.
        bridgePool.execute {
            runCatching { rootManager.detectPassive() }
        }
    }

    fun emit(event: String, data: JsonValue) {
        eventSink?.invoke(event, data)
    }

    companion object {
        @Volatile
        var instance: KimiaApp? = null
            private set

        fun require(): KimiaApp =
            instance ?: error("KimiaApp not initialized")
    }
}
