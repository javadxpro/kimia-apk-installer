package com.kimia.apkinstaller.bridge

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.MainActivity
import com.kimia.apkinstaller.apk.ApkInspector
import com.kimia.apkinstaller.apk.BundleKind
import com.kimia.apkinstaller.apk.BundleParser
import com.kimia.apkinstaller.apk.Hashing
import com.kimia.apkinstaller.apk.PermissionRisk
import com.kimia.apkinstaller.apk.longVersionCodeCompat
import com.kimia.apkinstaller.apps.AppFilter
import com.kimia.apkinstaller.apps.AppManager
import com.kimia.apkinstaller.apps.AppSort
import com.kimia.apkinstaller.backup.BackupEngine
import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JBool
import com.kimia.apkinstaller.core.JNull
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.JsonValue
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.core.arr
import com.kimia.apkinstaller.core.asIntOrNull
import com.kimia.apkinstaller.core.bool
import com.kimia.apkinstaller.core.jArrOfStrings
import com.kimia.apkinstaller.core.jBool
import com.kimia.apkinstaller.core.jNum
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.jStr
import com.kimia.apkinstaller.core.long
import com.kimia.apkinstaller.core.strList
import com.kimia.apkinstaller.core.obj
import com.kimia.apkinstaller.core.str
import com.kimia.apkinstaller.core.toJsonString
import com.kimia.apkinstaller.files.DownloadsScanner
import com.kimia.apkinstaller.files.RepositoryScanner
import com.kimia.apkinstaller.files.ShareUtil
import com.kimia.apkinstaller.install.InstallCoordinator
import com.kimia.apkinstaller.install.InstallOptions
import com.kimia.apkinstaller.install.PreparedWork
import com.kimia.apkinstaller.profiles.InstallMode
import com.kimia.apkinstaller.profiles.InstallProfile
import com.kimia.apkinstaller.root.RootManager
import com.kimia.apkinstaller.security.SecurityAnalyzer
import com.kimia.apkinstaller.tools.Diagnostics
import com.kimia.apkinstaller.tools.PackageComparator
import com.kimia.apkinstaller.tools.ProfilesStore
import com.kimia.apkinstaller.tools.RepoEntry
import com.kimia.apkinstaller.tools.RepositoryIndex
import com.kimia.apkinstaller.tools.StorageAnalyzer
import java.io.File

/**
 * Bridge method allow-list. Every JS-callable operation lives here and is
 * dispatched by name — unknown methods are rejected. No method accepts a
 * shell command, an arbitrary filesystem path (outside the imports dir),
 * or class names: file access is by import id / SAF uri only.
 */
class BridgeRouter(
    private val context: Context,
    private val app: KimiaApp
) {
    // Set by MainActivity once the Activity exists (for pickers/permissions).
    var activityProvider: () -> MainActivity? = { null }

    val inspector = ApkInspector(context)
    val appManager = AppManager(context, inspector)
    val backupEngine = BackupEngine(context, appManager, inspector)
    val coordinator = InstallCoordinator(app, inspector)
    val profilesStore = ProfilesStore()
    val storageAnalyzer = StorageAnalyzer(context, appManager)
    val diagnostics = Diagnostics(context)

    @Volatile
    private var repositoryCache: List<RepoEntry> = emptyList()

    /** Called by MainActivity after the SAF directory picker completes. */
    fun replaceRepositoryCache(entries: List<RepoEntry>) {
        repositoryCache = entries
    }

    /** PublicRepository listing used by MainActivity events. */
    fun listRepository(): JObj = listRepositoryJson()

    fun dispatch(method: String, params: JObj): JsonValue = when (method) {
        // --- system / settings ---
        "getBootstrap" -> getBootstrap()
        "getSettings" -> app.prefs.get().toJson()
        "setSettings" -> app.prefs.patch(params).toJson()

        // --- root ---
        "getRootStatus" -> rootStatusJson(force = params.bool("force"), probe = params.bool("probe", true))
        "requestRoot" -> rootStatusJson(force = true, probe = true)
        "getRootDiagnostics" -> rootDiagnosticsJson()
        "listUsers" -> listUsersJson()

        // --- pickers (async, results via events) ---
        "pickFiles" -> { activityProvider()?.launchFilePicker(); jObj("started" to JBool(true)) }
        "pickDirectory" -> { activityProvider()?.launchDirectoryPicker(); jObj("started" to JBool(true)) }
        "requestNotificationPermission" -> {
            activityProvider()?.requestNotificationPermission()
            jObj("requested" to JBool(true))
        }
        "requestLegacyStoragePermission" -> {
            activityProvider()?.requestLegacyStoragePermission()
            jObj("requested" to JBool(true))
        }

        // --- imports ---
        "listImports" -> JArr(app.imports.list().map { BridgeDtos.importedToJson(it) })
        "inspectImport" -> inspectImportJson(params)
        "deleteImport" -> {
            val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
            jObj("deleted" to (if (app.imports.delete(id)) JBool(true) else JBool(false)))
        }
        "shareImport" -> {
            val item = app.imports.byId(params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id"))
                ?: throw BridgeException("NOT_FOUND", "Import not found")
            ShareUtil.shareFile(app, item.file, "Share ${item.name}")
            jObj("shared" to JBool(true))
        }
        "saveImportToDownloads" -> {
            val item = app.imports.byId(params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id"))
                ?: throw BridgeException("NOT_FOUND", "Import not found")
            val saved = ShareUtil.saveToDownloads(context, item.file)
            jObj("savedTo" to saved.jStr())
        }
        "importChunkStart" -> {
            val name = params.str("name") ?: throw BridgeException("BAD_PARAMS", "Missing name")
            val size = params.long("size") ?: 0L
            val sessionId = try {
                app.imports.chunkStart(name, size)
            } catch (e: IllegalArgumentException) {
                throw BridgeException("TOO_LARGE", e.message)
            }
            jObj("sessionId" to sessionId.jStr())
        }
        "importChunk" -> {
            val sessionId = params.str("sessionId") ?: throw BridgeException("BAD_PARAMS", "Missing sessionId")
            val data = params.str("data") ?: throw BridgeException("BAD_PARAMS", "Missing data")
            app.imports.chunkAppend(sessionId, data)
            JNull
        }
        "importChunkFinish" -> {
            val sessionId = params.str("sessionId") ?: throw BridgeException("BAD_PARAMS", "Missing sessionId")
            val item = app.imports.chunkFinish(sessionId)
            app.emit("imports", JArr(app.imports.list().map { BridgeDtos.importedToJson(it) }))
            BridgeDtos.importedToJson(item)
        }
        "importChunkAbort" -> {
            params.str("sessionId")?.let { app.imports.chunkAbort(it) }
            JNull
        }

        // --- downloads / repository ---
        "listDownloads" -> listDownloadsJson()
        "inspectDownload" -> inspectDownloadJson(params)
        "listRepository" -> listRepositoryJson()
        "scanRepository" -> scanRepositoryJson()
        "inspectRepo" -> inspectRepoJson(params)

        // --- install queue ---
        "enqueueInstall" -> enqueueInstallJson(params)
        "getQueue" -> JArr(app.queue.snapshot().map { JobDtos.jobToJson(it) })
        "cancelJob" -> jObj("cancelled" to (if (app.queue.cancel(params.str("id") ?: "")) JBool(true) else JBool(false)))
        "retryJob" -> {
            val newId = app.queue.retry(params.str("id") ?: "")
                ?: throw BridgeException("NOT_RETRYABLE", "Job cannot be retried")
            jObj("jobId" to newId.jStr())
        }
        "moveJob" -> {
            val dir = params.fields["dir"].asIntOrNull() ?: 0
            val ok = if (dir < 0) app.queue.moveUp(params.str("id") ?: "") else app.queue.moveDown(params.str("id") ?: "")
            jObj("moved" to ok.jBool())
        }
        "clearFinishedJobs" -> { app.queue.clearFinished(); JNull }

        // --- app manager ---
        "listApps" -> listAppsJson(params)
        "getAppDetail" -> appDetailJson(params)
        "extractApp" -> extractAppJson(params)
        "shareExport" -> shareExportJson(params)
        "setAppEnabled" -> setAppEnabledJson(params)
        "uninstallApp" -> uninstallAppJson(params)
        "batchAppOp" -> batchAppOpJson(params)
        "openAppSettings" -> {
            val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
            appManager.openAppSettings(pkg)
            JNull
        }
        "openApp" -> {
            val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
            jObj("opened" to appManager.openApp(pkg).jBool())
        }

        // --- backup & restore ---
        "createBackup" -> createBackupJson(params)
        "listBackups" -> JArr(backupEngine.listBackups().map { BridgeDtos.backupToJson(it) })
        "verifyBackup" -> verifyBackupJson(params)
        "restoreBackup" -> restoreBackupJson(params)
        "deleteBackup" -> {
            val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
            jObj("deleted" to backupEngine.deleteBackup(id).jBool())
        }
        "shareBackup" -> {
            val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
            val file = backupEngine.backupFile(id) ?: throw BridgeException("NOT_FOUND", "Backup not found")
            ShareUtil.shareFile(app, file, "Share backup")
            jObj("shared" to JBool(true))
        }
        "batchBackup" -> batchBackupJson(params)

        // --- security / compare ---
        "analyzeImport" -> analyzeImportJson(params)
        "analyzePackage" -> analyzePackageJson(params)
        "comparePackages" -> compareJson(params)

        // --- tools ---
        "getStorageStats" -> BridgeDtos.storageToJson(storageAnalyzer.analyze())
        "findDuplicates" -> findDuplicatesJson(params)
        "listProfiles" -> JArr(profilesStore.list().map { it.toJson() })
        "saveProfile" -> {
            val profileObj = params.obj("profile") ?: throw BridgeException("BAD_PARAMS", "Missing profile")
            val profile = InstallProfile.fromJson(profileObj) ?: throw BridgeException("BAD_PARAMS", "Invalid profile")
            jObj("saved" to JBool(true), "profiles" to JArr(profilesStore.save(profile).map { it.toJson() }))
        }
        "deleteProfile" -> {
            val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
            jObj("profiles" to JArr(profilesStore.delete(id).map { it.toJson() }))
        }
        "getHistory" -> historyJson(params)
        "clearHistory" -> { app.history.clear(); JNull }
        "exportHistory" -> exportHistoryJson()
        "getDiagnostics" -> diagnostics.collect()
        "exportDiagnostics" -> exportDiagnosticsJson()

        else -> throw BridgeException("UNKNOWN_METHOD", "Unknown method: $method")
    }

    // ------------------------------------------------------------------
    // System
    // ------------------------------------------------------------------

    private fun getBootstrap(): JObj {
        val rootPassive = app.rootManager.detectPassive()
        val settings = app.prefs.get()
        val pm = context.packageManager
        val versionName = try { pm.getPackageInfo(context.packageName, 0).versionName } catch (_: Exception) { null }
        val versionCode = try {
            val info = pm.getPackageInfo(context.packageName, 0)
            info.longVersionCodeCompat()
        } catch (_: Exception) { 0L }
        return jObj(
            "app" to jObj(
                "packageName" to context.packageName.jStr(),
                "versionName" to versionName.jStr(),
                "versionCode" to versionCode.jNum(),
                "minSdk" to com.kimia.apkinstaller.core.JNum(26),
                "targetSdk" to com.kimia.apkinstaller.core.JNum(35)
            ),
            "device" to jObj(
                "manufacturer" to Build.MANUFACTURER.jStr(),
                "brand" to Build.BRAND.jStr(),
                "model" to Build.MODEL.jStr(),
                "device" to Build.DEVICE.jStr(),
                "androidRelease" to Build.VERSION.RELEASE.jStr(),
                "sdkInt" to Build.VERSION.SDK_INT.jNum(),
                "supportedAbis" to jArrOfStrings(Build.SUPPORTED_ABIS.toList()),
                "currentUserId" to app.rootManager.currentUserId().jNum()
            ),
            "webViewVersion" to diagnostics.webViewVersion().jStr(),
            "root" to BridgeDtos.rootStatusToJson(rootPassive),
            "settings" to settings.toJson(),
            "features" to jObj(
                "multiPackageSessions" to true.jBool(),
                "chunkedImport" to true.jBool(),
                "rootEngine" to true.jBool()
            )
        )
    }

    // ------------------------------------------------------------------
    // Root
    // ------------------------------------------------------------------

    private fun rootStatusJson(force: Boolean, probe: Boolean): JObj {
        val status = app.rootManager.status(force = force, probe = probe)
        val base = BridgeDtos.rootStatusToJson(status).fields.toMutableMap()
        if (status.isGranted) {
            base["users"] = JArr(app.rootManager.listUsers().map { u ->
                jObj("id" to u.id.jNum(), "name" to u.name.jStr())
            })
        }
        return JObj(LinkedHashMap(base))
    }

    private fun rootDiagnosticsJson(): JObj {
        val diag = app.rootManager.diagnostics()
        return jObj(*diag.map { (k, v) ->
            k to when (v) {
                null -> JNull
                is Boolean -> v.jBool()
                is Int -> com.kimia.apkinstaller.core.JNum(v)
                is Long -> com.kimia.apkinstaller.core.JNum(v)
                is List<*> -> jArrOfStrings(v.map { it.toString() })
                else -> v.toString().jStr()
            }
        }.toTypedArray())
    }

    private fun listUsersJson(): JObj {
        val users = app.rootManager.listUsers()
        val current = app.rootManager.currentUserId()
        return jObj(
            "currentUserId" to current.jNum(),
            "users" to JArr(users.map { u -> jObj("id" to u.id.jNum(), "name" to u.name.jStr()) })
        )
    }

    // ------------------------------------------------------------------
    // Imports / downloads / repository
    // ------------------------------------------------------------------

    private fun inspectImportJson(params: JObj): JObj {
        val item = app.imports.byId(params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id"))
            ?: throw BridgeException("NOT_FOUND", "Import not found")
        val useHash = params.fields["hash"]?.let { it !is JNull }?.let { params.bool("hash", true) } ?: true
        val report = inspector.inspectFile(item.file, computeHash = useHash)
        val base = BridgeDtos.inspectionToJson(report).fields.toMutableMap()
        base["importId"] = item.id.jStr()
        base["importName"] = item.name.jStr()
        return JObj(LinkedHashMap(base))
    }

    private fun listDownloadsJson(): JObj {
        val needsLegacy = DownloadsScanner.legacyPermissionRequired() &&
            context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        val entries = if (needsLegacy) emptyList() else DownloadsScanner.list(context)
        return jObj(
            "needsLegacyPermission" to needsLegacy.jBool(),
            "entries" to JArr(entries.map { BridgeDtos.downloadToJson(it) })
        )
    }

    private fun inspectDownloadJson(params: JObj): JObj {
        val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
        val uri = DownloadsScanner.uriFor(context, id)
            ?: throw BridgeException("NOT_FOUND", "Download entry not found")
        val item = app.imports.importUri(context, uri)
        app.emit("imports", JArr(app.imports.list().map { BridgeDtos.importedToJson(it) }))
        val report = inspector.inspectFile(item.file, computeHash = params.bool("hash", true))
        val base = BridgeDtos.inspectionToJson(report).fields.toMutableMap()
        base["importId"] = item.id.jStr()
        base["importName"] = item.name.jStr()
        return JObj(LinkedHashMap(base))
    }

    private fun listRepositoryJson(): JObj {
        val fromImports = RepositoryScanner.scanImports(app.imports)
        val merged = fromImports + repositoryCache
        return jObj(
            "hasDirectory" to (app.prefs.get().repositoryTreeUri != null).jBool(),
            "entries" to JArr(merged.map { BridgeDtos.repoToJson(it) })
        )
    }

    private fun scanRepositoryJson(): JObj {
        val tree = app.prefs.get().repositoryTreeUri
        if (tree == null) {
            return jObj(
                "hasDirectory" to JBool(false),
                "count" to 0.jNum(),
                "truncated" to JBool(false)
            )
        }
        val result = RepositoryScanner.scanTree(context, tree)
        repositoryCache = result.entries
        app.emit("repository", listRepositoryJson())
        return jObj(
            "hasDirectory" to JBool(true),
            "count" to result.entries.size.jNum(),
            "truncated" to result.truncated.jBool()
        )
    }

    private fun inspectRepoJson(params: JObj): JObj {
        val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
        if (id.startsWith("import://")) {
            val importId = id.removePrefix("import://")
            return inspectImportJson(jObj("id" to importId.jStr(), "hash" to params.fields["hash"]))
        }
        val uri = try { Uri.parse(id) } catch (_: Exception) { throw BridgeException("BAD_PARAMS", "Invalid repository id") }
        val item = app.imports.importUri(context, uri)
        app.emit("imports", JArr(app.imports.list().map { BridgeDtos.importedToJson(it) }))
        val report = inspector.inspectFile(item.file, computeHash = params.bool("hash", true))
        val base = BridgeDtos.inspectionToJson(report).fields.toMutableMap()
        base["importId"] = item.id.jStr()
        base["importName"] = item.name.jStr()
        return JObj(LinkedHashMap(base))
    }

    // ------------------------------------------------------------------
    // Install
    // ------------------------------------------------------------------

    private fun resolveInstallOptions(params: JObj): InstallOptions {
        var mode = InstallMode.AUTO
        var allowDowngrade = app.prefs.get().allowDowngradeDefault
        var grantAll = app.prefs.get().grantAllDefault
        var allowTest = false
        var userId: Int? = null

        params.str("profileId")?.let { pid ->
            profilesStore.list().firstOrNull { it.id == pid }?.let { profile ->
                mode = profile.mode
                allowDowngrade = profile.allowDowngrade
                grantAll = profile.grantAllRuntimePermissions
                allowTest = profile.allowTestOnly
                userId = profile.userId
            }
        }
        val opts = params.obj("options")
        if (opts != null) {
            opts.str("mode")?.let { m ->
                mode = runCatching { InstallMode.valueOf(m.uppercase()) }.getOrDefault(InstallMode.AUTO)
            }
            if ("allowDowngrade" in opts.fields) allowDowngrade = opts.bool("allowDowngrade")
            if ("grantAll" in opts.fields) grantAll = opts.bool("grantAll")
            if ("grantAllRuntimePermissions" in opts.fields) grantAll = opts.bool("grantAllRuntimePermissions")
            if ("allowTestOnly" in opts.fields) allowTest = opts.bool("allowTestOnly")
            if ("userId" in opts.fields) userId = opts.fields["userId"].asIntOrNull()
        }
        return InstallOptions(
            mode = mode,
            allowDowngrade = allowDowngrade,
            grantAllRuntimePermissions = grantAll,
            allowTestOnly = allowTest,
            userId = userId
        )
    }

    private fun enqueueInstallJson(params: JObj): JObj {
        val importIds = params.strList("importIds")
        if (importIds.isEmpty()) throw BridgeException("BAD_PARAMS", "No importIds given")
        val options = resolveInstallOptions(params)
        val sources = importIds.map { id ->
            app.imports.byId(id) ?: throw BridgeException("NOT_FOUND", "Import not found: $id")
        }

        // Peek at the first file for a friendly title / package detection.
        val firstReport = runCatching { inspector.inspectFile(sources.first().file, computeHash = false) }.getOrNull()
        val title = firstReport?.label ?: firstReport?.packageName ?: sources.first().name

        val jobId = coordinator.enqueue(title = "Install $title", options = options) { control ->
            control.reportProgress(0.05f, "Preparing files…")
            val files: List<File>
            var cleanupDir: File? = null
            var packageName: String? = firstReport?.packageName
            if (sources.size == 1) {
                val src = sources.first().file
                val lower = src.name.lowercase()
                if (lower.endsWith(".xapk") || lower.endsWith(".apkm") || lower.endsWith(".zip")) {
                    val plan = BundleParser.parse(src)
                    if (plan.isMalformed) {
                        throw IllegalStateException("Malformed bundle: ${plan.warnings.joinToString("; ")}")
                    }
                    val dir = app.imports.workSubdir("bundle")
                    cleanupDir = dir
                    files = BundleParser.extract(plan, plan.entries, dir)
                    if (packageName == null) packageName = plan.manifest?.packageName
                    // Enrich from the extracted base.apk when possible.
                    files.firstOrNull { it.name.equals("base.apk", true) }?.let { base ->
                        val r = runCatching { inspector.inspectFile(base, computeHash = false) }.getOrNull()
                        if (r?.packageName != null) packageName = r.packageName
                    }
                } else {
                    files = listOf(src)
                }
            } else {
                files = sources.map { it.file }
            }
            if (packageName == null) {
                val sample = files.firstOrNull()
                packageName = sample?.let {
                    runCatching { inspector.inspectFile(it, computeHash = false).packageName }.getOrNull()
                }
            }
            PreparedWork(
                files = files,
                packageName = packageName,
                cleanup = { cleanupDir?.let { app.imports.cleanupWorkDir(it) } }
            )
        }
        activityProvider()?.maybeRequestNotificationPermission()
        return jObj("jobId" to jobId.jStr())
    }

    // ------------------------------------------------------------------
    // App Manager
    // ------------------------------------------------------------------

    private fun parseAppFilter(s: String?): AppFilter = when (s?.lowercase()) {
        "user" -> AppFilter.USER
        "system" -> AppFilter.SYSTEM
        else -> AppFilter.ALL
    }

    private fun parseAppSort(s: String?): AppSort = when (s?.lowercase()) {
        "size" -> AppSort.SIZE
        "updated" -> AppSort.UPDATED
        "installed" -> AppSort.INSTALLED
        else -> AppSort.NAME
    }

    private fun listAppsJson(params: JObj): JObj {
        val apps = appManager.list(
            filter = parseAppFilter(params.str("filter")),
            query = params.str("query") ?: "",
            sort = parseAppSort(params.str("sort"))
        )
        return jObj("apps" to JArr(apps.map { BridgeDtos.appToJson(it) }))
    }

    private fun appDetailJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val info = inspector.installedInfo(pkg) ?: throw BridgeException("NOT_FOUND", "App not installed: $pkg")
        val appInfo = info.applicationInfo
        val label = try {
            appInfo?.let { context.packageManager.getApplicationLabel(it).toString() }
        } catch (_: Exception) { null }
        val files = appInfo?.let { appManager.apkFiles(it) } ?: emptyList()
        return jObj(
            "packageName" to pkg.jStr(),
            "label" to (label ?: pkg).jStr(),
            "versionName" to info.versionName.jStr(),
            "versionCode" to info.longVersionCodeCompat().jNum(),
            "minSdk" to (appInfo?.minSdkVersion ?: 0).jNum(),
            "targetSdk" to (appInfo?.targetSdkVersion ?: 0).jNum(),
            "isSystem" to ((appInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0).jBool(),
            "enabled" to (appInfo?.enabled ?: false).jBool(),
            "debuggable" to (((appInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE) != 0).jBool(),
            "allowBackup" to (appInfo?.let { inspector.isAllowBackup(it) }).jBool(),
            "installerPackage" to inspector.installerPackageCompat(pkg).jStr(),
            "firstInstallTimeMs" to info.firstInstallTime.jNum(),
            "lastUpdateTimeMs" to info.lastUpdateTime.jNum(),
            "permissions" to jArrOfStrings(info.requestedPermissions?.toList() ?: emptyList()),
            "signature" to BridgeDtos.signatureToJson(inspector.readSignature(info)),
            "splits" to JArr(files.map { (name, f) ->
                jObj("fileName" to name.jStr(), "sizeBytes" to f.length().jNum())
            }),
            "totalSizeBytes" to files.sumOf { it.second.length() }.jNum()
        )
    }

    private fun extractAppJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val includeSplits = params.bool("includeSplits", true)
        val dir = appManager.extractApp(pkg, includeSplits)
        recordHistory("extract", "Extract $pkg", pkg, "success", dir.name, null)
        val result = jObj(
            "dirName" to dir.name.jStr(),
            "files" to jArrOfStrings(dir.listFiles()?.map { it.name } ?: emptyList())
        ).fields.toMutableMap()
        if (params.bool("saveToDownloads")) {
            val zip = appManager.zipExportDir(dir)
            val saved = ShareUtil.saveToDownloads(context, zip, "application/zip")
            result["savedTo"] = saved.jStr()
            result["zipName"] = zip.name.jStr()
        }
        return JObj(LinkedHashMap(result))
    }

    private fun shareExportJson(params: JObj): JObj {
        val dirName = File(params.str("dirName") ?: throw BridgeException("BAD_PARAMS", "Missing dirName")).name
        val dir = File(app.exportsDir, dirName)
        if (!dir.isDirectory) throw BridgeException("NOT_FOUND", "Export not found")
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) throw BridgeException("NOT_FOUND", "Export is empty")
        if (files.size == 1) {
            ShareUtil.shareFile(app, files.first(), "Share ${files.first().name}")
        } else {
            ShareUtil.shareFiles(app, files, "Share ${dir.name}")
        }
        return jObj("shared" to JBool(true))
    }

    private fun setAppEnabledJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val enabled = params.bool("enabled")
        val userId = params.fields["userId"].asIntOrNull()
        val r = appManager.setEnabled(pkg, enabled, userId)
        if (r.success) {
            recordHistory("enable" , "${if (enabled) "Enable" else "Disable"} $pkg", pkg, "success", r.message, "root")
        }
        return jObj(
            "success" to r.success.jBool(),
            "message" to r.message.jStr(),
            "launchedSystemUi" to r.launchedSystemUi.jBool()
        )
    }

    private fun uninstallAppJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val keepData = params.bool("keepData")
        val userId = params.fields["userId"].asIntOrNull()
        val jobId = app.queue.submit(QueueManager.JobType.UNINSTALL, "Uninstall $pkg") { control ->
            try {
                val (ok, msg) = appManager.uninstall(pkg, keepData, userId, control)
                recordHistory("uninstall", "Uninstall $pkg", pkg, if (ok) "success" else "failed", msg, if (app.rootManager.isGranted()) "root" else "standard")
                if (ok) QueueManager.Outcome.Success(msg)
                else QueueManager.Outcome.Failure("UNINSTALL_FAILED", msg)
            } catch (e: Exception) {
                QueueManager.Outcome.Failure("EXCEPTION", e.message ?: "Uninstall failed")
            }
        }
        return jObj("jobId" to jobId.jStr())
    }

    private fun batchAppOpJson(params: JObj): JObj {
        val op = params.str("op") ?: throw BridgeException("BAD_PARAMS", "Missing op")
        val pkgs = params.strList("packageNames")
        if (pkgs.isEmpty()) throw BridgeException("BAD_PARAMS", "No packages given")
        val keepData = params.bool("keepData")
        val includeSplits = params.bool("includeSplits", true)
        val userId = params.fields["userId"].asIntOrNull()
        val jobId = app.queue.submit(QueueManager.JobType.APP_BATCH, "Batch $op (${pkgs.size})") { control ->
            val results = mutableListOf<JObj>()
            var failures = 0
            pkgs.forEachIndexed { idx, pkg ->
                if (control.isCancelled) throw InterruptedException("Batch cancelled")
                control.reportProgress(idx.toFloat() / pkgs.size.toFloat(), "$pkg (${idx + 1}/${pkgs.size})")
                try {
                    val (ok, msg) = when (op) {
                        "uninstall" -> appManager.uninstall(pkg, keepData, userId, control)
                        "enable" -> appManager.setEnabled(pkg, true, userId).let { it.success to it.message }
                        "disable" -> appManager.setEnabled(pkg, false, userId).let { it.success to it.message }
                        "extract" -> appManager.extractApp(pkg, includeSplits).let { true to "Extracted to ${it.name}" }
                        "backup" -> {
                            val s = backupEngine.createBackup(pkg, includeSplits, userId, control)
                            true to "Backup ${s.fileName}"
                        }
                        else -> false to "Unknown op: $op"
                    }
                    if (!ok) failures++
                    results.add(jObj("packageName" to pkg.jStr(), "ok" to ok.jBool(), "message" to msg.jStr()))
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    results.add(jObj("packageName" to pkg.jStr(), "ok" to JBool(false), "message" to (e.message ?: "Failed").jStr()))
                }
            }
            val detail = jObj(
                "op" to op.jStr(),
                "total" to pkgs.size.jNum(),
                "failures" to failures.jNum(),
                "results" to JArr(results)
            ).toJsonString()
            recordHistory(op, "Batch $op (${pkgs.size})", null, if (failures == 0) "success" else "failed", detail.take(240), "root")
            if (failures == pkgs.size) QueueManager.Outcome.Failure("BATCH_FAILED", detail)
            else QueueManager.Outcome.Success(detail)
        }
        return jObj("jobId" to jobId.jStr())
    }

    // ------------------------------------------------------------------
    // Backup & restore
    // ------------------------------------------------------------------

    private fun createBackupJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val includeSplits = params.bool("includeSplits", true)
        val userId = params.fields["userId"].asIntOrNull()
        val jobId = app.queue.submit(QueueManager.JobType.BACKUP, "Backup $pkg") { control ->
            try {
                val summary = backupEngine.createBackup(pkg, includeSplits, userId, control)
                val detail = jObj(
                    "backupId" to summary.id.jStr(),
                    "fileName" to summary.fileName.jStr(),
                    "sizeBytes" to summary.sizeBytes.jNum()
                ).toJsonString()
                QueueManager.Outcome.Success(detail)
            } catch (e: InterruptedException) {
                QueueManager.Outcome.Failure("CANCELLED", "Backup cancelled")
            } catch (e: Exception) {
                QueueManager.Outcome.Failure("BACKUP_FAILED", e.message ?: "Backup failed")
            }
        }
        return jObj("jobId" to jobId.jStr())
    }

    private fun batchBackupJson(params: JObj): JObj {
        val pkgs = params.strList("packageNames")
        if (pkgs.isEmpty()) throw BridgeException("BAD_PARAMS", "No packages given")
        val includeSplits = params.bool("includeSplits", true)
        return batchAppOpJson(
            jObj(
                "op" to "backup".jStr(),
                "packageNames" to JArr(pkgs.map { it.jStr() }),
                "includeSplits" to includeSplits.jBool()
            )
        )
    }

    private fun verifyBackupJson(params: JObj): JObj {
        val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
        val file = backupEngine.backupFile(id) ?: throw BridgeException("NOT_FOUND", "Backup not found")
        val jobId = app.queue.submit(QueueManager.JobType.VERIFY, "Verify backup") { control ->
            try {
                val (ok, detail) = backupEngine.verifyBackup(file, control)
                recordHistory("verify", "Verify ${file.name}", id, if (ok) "success" else "failed", detail, null)
                val payload = jObj("verified" to ok.jBool(), "detail" to detail.jStr()).toJsonString()
                if (ok) QueueManager.Outcome.Success(payload)
                else QueueManager.Outcome.Failure("VERIFY_FAILED", payload)
            } catch (e: InterruptedException) {
                QueueManager.Outcome.Failure("CANCELLED", "Verify cancelled")
            }
        }
        return jObj("jobId" to jobId.jStr())
    }

    private fun restoreBackupJson(params: JObj): JObj {
        val id = params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id")
        val file = backupEngine.backupFile(id) ?: throw BridgeException("NOT_FOUND", "Backup not found")
        val manifest = backupEngine.readManifest(file)
            ?: throw BridgeException("INVALID_BACKUP", "Backup manifest unreadable")
        val options = resolveInstallOptions(params)
        val title = manifest.label ?: manifest.packageName
        val jobId = coordinator.enqueue(title = "Restore $title", options = options) { control ->
            control.reportProgress(0.05f, "Extracting backup…")
            val dir = app.imports.workSubdir("restore")
            val files = backupEngine.extractBackupApks(file, dir)
            PreparedWork(
                files = files,
                packageName = manifest.packageName,
                cleanup = { app.imports.cleanupWorkDir(dir) }
            )
        }
        activityProvider()?.maybeRequestNotificationPermission()
        return jObj("jobId" to jobId.jStr())
    }

    // ------------------------------------------------------------------
    // Security / compare
    // ------------------------------------------------------------------

    private fun installedReport(pkg: String): com.kimia.apkinstaller.apk.InspectionReport? {
        val info = inspector.installedInfo(pkg) ?: return null
        val appInfo = info.applicationInfo ?: return null
        val src = appInfo.sourceDir?.let { File(it) } ?: return null
        // Merge archive info ensures signature certs via PackageManager.
        return runCatching { inspector.inspectFile(src, computeHash = false) }.getOrNull()
    }

    private fun analyzeImportJson(params: JObj): JObj {
        val item = app.imports.byId(params.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing id"))
            ?: throw BridgeException("NOT_FOUND", "Import not found")
        val report = inspector.inspectFile(item.file, computeHash = true)
        val installed = report.packageName?.let { installedReport(it) }
        val security = SecurityAnalyzer.analyze(
            inspection = report,
            installed = installed,
            deviceSdk = Build.VERSION.SDK_INT,
            deviceAbis = Build.SUPPORTED_ABIS.toList()
        )
        return BridgeDtos.securityToJson(security)
    }

    private fun analyzePackageJson(params: JObj): JObj {
        val pkg = params.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
        val report = installedReport(pkg) ?: throw BridgeException("NOT_FOUND", "App not installed: $pkg")
        val security = SecurityAnalyzer.analyze(
            inspection = report,
            installed = report,
            deviceSdk = Build.VERSION.SDK_INT,
            deviceAbis = Build.SUPPORTED_ABIS.toList()
        )
        return BridgeDtos.securityToJson(security)
    }

    private fun resolveCompareSide(side: JObj?): com.kimia.apkinstaller.apk.InspectionReport {
        val s = side ?: throw BridgeException("BAD_PARAMS", "Missing comparison side")
        return when (s.str("kind")) {
            "import" -> {
                val item = app.imports.byId(s.str("id") ?: throw BridgeException("BAD_PARAMS", "Missing import id"))
                    ?: throw BridgeException("NOT_FOUND", "Import not found")
                inspector.inspectFile(item.file, computeHash = false)
            }
            "package" -> {
                val pkg = s.str("packageName") ?: throw BridgeException("BAD_PARAMS", "Missing packageName")
                installedReport(pkg) ?: throw BridgeException("NOT_FOUND", "App not installed: $pkg")
            }
            else -> throw BridgeException("BAD_PARAMS", "Side kind must be import|package")
        }
    }

    private fun compareJson(params: JObj): JObj {
        val a = resolveCompareSide(params.obj("a"))
        val b = resolveCompareSide(params.obj("b"))
        val cmp = PackageComparator.compare(a, b)
        return BridgeDtos.comparisonToJson(cmp, a.label ?: a.packageName, b.label ?: b.packageName)
    }

    // ------------------------------------------------------------------
    // Tools
    // ------------------------------------------------------------------

    private fun findDuplicatesJson(params: JObj): JObj {
        val scope = (params.str("scope") ?: "imports").lowercase()
        val jobId = app.queue.submit(QueueManager.JobType.SCAN, "Duplicate scan") { control ->
            val entries = mutableListOf<RepoEntry>()
            try {
                if (scope == "repository") {
                    val tree = app.prefs.get().repositoryTreeUri
                    val repoEntries = if (tree != null) RepositoryScanner.scanTree(context, tree).entries else repositoryCache
                    val total = repoEntries.size.coerceAtLeast(1)
                    repoEntries.forEachIndexed { idx, e ->
                        if (control.isCancelled) throw InterruptedException("Scan cancelled")
                        control.reportProgress(idx.toFloat() / total.toFloat(), "Hashing ${e.name}…")
                        val sha = runCatching {
                            context.contentResolver.openInputStream(Uri.parse(e.id))?.use { Hashing.sha256Hex(it) }
                        }.getOrNull()
                        entries.add(e.copy(sha256 = sha))
                    }
                } else {
                    val items = app.imports.list()
                    val total = items.size.coerceAtLeast(1)
                    items.forEachIndexed { idx, item ->
                        if (control.isCancelled) throw InterruptedException("Scan cancelled")
                        control.reportProgress(idx.toFloat() / total.toFloat(), "Hashing ${item.name}…")
                        entries.add(
                            RepoEntry(
                                id = "import://" + item.id, name = item.name,
                                sizeBytes = item.sizeBytes,
                                sha256 = runCatching { Hashing.sha256Hex(item.file) }.getOrNull(),
                                source = "IMPORTS", modifiedAtMs = item.modifiedAtMs
                            )
                        )
                    }
                }
            } catch (e: InterruptedException) {
                return@submit QueueManager.Outcome.Failure("CANCELLED", "Scan cancelled")
            }
            val groups = RepositoryIndex.findDuplicates(entries)
            val payload = jObj(
                "scope" to scope.jStr(),
                "scanned" to entries.size.jNum(),
                "totalWastedBytes" to RepositoryIndex.totalWastedBytes(groups).jNum(),
                "groups" to JArr(groups.map { g ->
                    jObj(
                        "sha256" to g.sha256.jStr(),
                        "wastedBytes" to g.wastedBytes.jNum(),
                        "files" to JArr(g.entries.map { e ->
                            jObj(
                                "id" to e.id.jStr(),
                                "name" to e.name.jStr(),
                                "sizeBytes" to e.sizeBytes.jNum(),
                                "source" to e.source.jStr()
                            )
                        })
                    )
                })
            ).toJsonString()
            recordHistory("scan", "Duplicate scan ($scope)", null, "success", "${groups.size} group(s)", null)
            QueueManager.Outcome.Success(payload)
        }
        return jObj("jobId" to jobId.jStr())
    }

    private fun historyJson(params: JObj): JObj {
        val limit = params.fields["limit"].asIntOrNull()?.coerceIn(1, 500) ?: 200
        val type = params.str("type")?.takeIf { it.isNotBlank() && it != "all" }
        val entries = app.history.read(limit = limit, typeFilter = type)
        return jObj(
            "entries" to JArr(entries.map { e ->
                jObj(
                    "id" to e.id.jStr(),
                    "timestampMs" to e.timestampMs.jNum(),
                    "type" to e.type.jStr(),
                    "title" to e.title.jStr(),
                    "target" to e.target.jStr(),
                    "status" to e.status.jStr(),
                    "detail" to e.detail.jStr(),
                    "engine" to e.engine.jStr()
                )
            })
        )
    }

    private fun exportHistoryJson(): JObj {
        val name = "kimia-history-" + System.currentTimeMillis() + ".json"
        val file = File(app.exportsDir, name)
        file.writeText(app.history.exportJson())
        ShareUtil.shareFile(app, file, "Share history")
        return jObj("fileName" to name.jStr(), "shared" to JBool(true))
    }

    private fun exportDiagnosticsJson(): JObj {
        val name = "kimia-diagnostics-" + System.currentTimeMillis() + ".json"
        val file = File(app.exportsDir, name)
        file.writeText(diagnostics.collect().toJsonString(pretty = true))
        ShareUtil.shareFile(app, file, "Share diagnostics")
        return jObj("fileName" to name.jStr(), "shared" to JBool(true))
    }

    private fun recordHistory(type: String, title: String, target: String?, status: String, detail: String?, engine: String?) {
        if (!app.prefs.get().keepHistory) return
        app.history.record(type = type, title = title, target = target, status = status, detail = detail, engine = engine)
    }
}
