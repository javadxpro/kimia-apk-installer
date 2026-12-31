package com.kimia.apkinstaller.puretests

import com.kimia.apkinstaller.apk.BundleKind
import com.kimia.apkinstaller.apk.BundleParser
import com.kimia.apkinstaller.apk.Certificates
import com.kimia.apkinstaller.apk.Hashing
import com.kimia.apkinstaller.apk.InspectionReport
import com.kimia.apkinstaller.apk.PermissionRisk
import com.kimia.apkinstaller.apk.SplitKind
import com.kimia.apkinstaller.apk.VersionComparator
import com.kimia.apkinstaller.apk.VersionDelta
import com.kimia.apkinstaller.backup.BackupFileEntry
import com.kimia.apkinstaller.backup.BackupManifest
import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JNum
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.JsonWriter
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.str
import com.kimia.apkinstaller.core.toJsonString
import com.kimia.apkinstaller.profiles.InstallMode
import com.kimia.apkinstaller.profiles.InstallProfile
import com.kimia.apkinstaller.tools.PackageComparator
import com.kimia.apkinstaller.tools.RepoEntry
import com.kimia.apkinstaller.tools.RepositoryIndex
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

private var passed = 0
private var failed = 0

private fun check(name: String, cond: Boolean, detail: String = "") {
    if (cond) {
        passed++
        println("  PASS $name")
    } else {
        failed++
        println("  FAIL $name ${if (detail.isNotEmpty()) "-> $detail" else ""}")
    }
}

private fun <T> checkEq(name: String, expected: T, actual: T) =
    check(name, expected == actual, "expected=$expected actual=$actual")

private fun zipFile(dest: File, entries: Map<String, ByteArray>): File {
    dest.parentFile.mkdirs()
    ZipOutputStream(dest.outputStream().buffered()).use { zip ->
        for ((name, data) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
    return dest
}

fun main() {
    val tmp = java.nio.file.Files.createTempDirectory("kimia-pure-tests").toFile()
    try {
        testJson()
        testVersionComparator()
        testHashing()
        testBundleParser(tmp)
        testPermissionRisk()
        testQueueManager()
        testBackupManifest()
        testComparator()
        testRepositoryIndex()
        testProfiles()
    } catch (t: Throwable) {
        failed++
        println("FATAL ${t.javaClass.simpleName}: ${t.message}")
        t.printStackTrace()
    } finally {
        tmp.deleteRecursively()
    }
    println("\nRESULT: passed=$passed failed=$failed")
    exitProcess(if (failed == 0) 0 else 1)
}

private fun testJson() {
    println("== Json ==")
    val obj = jObj(
        "name" to JStr("KIMIA \"installer\" \\ test"),
        "n" to JNum(42),
        "list" to JArr(listOf(JStr("a"), JNum(7))),
        "nested" to jObj("ok" to com.kimia.apkinstaller.core.JBool(true))
    )
    val text = obj.toJsonString()
    val parsed = JsonParser.parse(text) as JObj
    checkEq("roundtrip string escapes", "KIMIA \"installer\" \\ test", parsed.str("name"))
    checkEq("roundtrip number", 42L, parsed.fields["n"].let { (it as JNum).asLong() })
    checkEq("roundtrip array size", 2, (parsed.fields["list"] as JArr).items.size)

    val unicode = JsonParser.parse("{\"emoji\":\"\\uD83D\\uDE00\",\"fa\":\"\\u0633\\u0644\\u0627\\u0645\"}") as JObj
    checkEq("surrogate pair decode", "😀", unicode.str("emoji"))
    checkEq("unicode escapes decode", "سلام", unicode.str("fa"))

    val pretty = JsonWriter.write(obj, pretty = true)
    check("pretty contains newline", pretty.contains("\n"))

    var threw = false
    try { JsonParser.parse("{not json") } catch (_: Exception) { threw = true }
    check("malformed json throws", threw)

    checkEq("empty object", 0, (JsonParser.parse("{}") as JObj).fields.size)
    checkEq("null literal", com.kimia.apkinstaller.core.JNull, JsonParser.parse(" null "))
    checkEq("negative double", -2.5, (JsonParser.parse("-2.5") as JNum).asDouble())
}

private fun testVersionComparator() {
    println("== VersionComparator ==")
    check("equal", VersionComparator.compareVersionNames("1.2.3", "1.2.3") == 0)
    check("padded equal", VersionComparator.compareVersionNames("1.0", "1.0.0") == 0)
    check("newer patch", VersionComparator.compareVersionNames("1.0.1", "1.0") > 0)
    check("numeric not lexical", VersionComparator.compareVersionNames("1.10", "1.9") > 0)
    check("suffix older than release", VersionComparator.compareVersionNames("2.0-rc1", "2.0") < 0)
    check("null candidate older", VersionComparator.compareVersionNames(null, "1.0") < 0)
    checkEq(
        "delta downgrade by code", VersionDelta.DOWNGRADE,
        VersionComparator.delta(5L, 9L, "1.0", "2.0")
    )
    checkEq(
        "delta upgrade by code wins over name", VersionDelta.UPGRADE,
        VersionComparator.delta(10L, 9L, "0.1", "9.9")
    )
    checkEq(
        "delta same padding", VersionDelta.SAME,
        VersionComparator.delta(null, null, "3.1", "3.1.0")
    )
    check(
        "isDowngrade by name",
        VersionComparator.isDowngrade(null, null, "1.0", "1.1")
    )
}

private fun testHashing() {
    println("== Hashing ==")
    // Known SHA-256("abc") test vector.
    checkEq(
        "sha256(abc)",
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        Hashing.sha256Hex("abc".toByteArray())
    )
    checkEq("sha256 empty", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hashing.sha256Hex(ByteArray(0)))
    check("fingerprint colon format", Hashing.fingerprint("abc".toByteArray()).startsWith("BA:78:"))
}

private fun testBundleParser(tmp: File) {
    println("== BundleParser ==")
    val baseApk = zipFile(
        File(tmp, "base.apk"),
        mapOf("AndroidManifest.xml" to byteArrayOf(1, 2, 3), "lib/arm64-v8a/libx.so" to byteArrayOf(9))
    )
    val single = BundleParser.parse(baseApk)
    checkEq("single kind", BundleKind.SINGLE_APK, single.kind)
    check("single has base", single.hasBase)
    checkEq("single abi detected", setOf("arm64-v8a"), single.abis)

    val xapkManifest = """{"package_name":"com.example.app","name":"Example","version_name":"2.3.1","version_code":231,"split_apks":[{"file":"base.apk"},{"file":"split_config.arm64_v8a.apk","name":"config.arm64_v8a"}]}"""
    val xapk = zipFile(
        File(tmp, "app.xapk"),
        mapOf(
            "manifest.json" to xapkManifest.toByteArray(),
            "base.apk" to ByteArray(1024) { 1 },
            "split_config.arm64_v8a.apk" to ByteArray(512) { 2 },
            "icon.png" to ByteArray(10)
        )
    )
    val xPlan = BundleParser.parse(xapk)
    checkEq("xapk kind", BundleKind.XAPK, xPlan.kind)
    checkEq("xapk entries", 2, xPlan.entries.size)
    check("xapk base first", xPlan.entries.first().kind == SplitKind.BASE)
    check("xapk config split abi", xPlan.entries.any { it.abi == "arm64-v8a" })
    checkEq("xapk manifest pkg", "com.example.app", xPlan.manifest?.packageName)
    checkEq("xapk manifest version", "2.3.1", xPlan.manifest?.versionName)
    checkEq("xapk manifest code", 231L, xPlan.manifest?.versionCode)

    val extractDir = File(tmp, "extracted")
    val extracted = BundleParser.extract(xPlan, xPlan.entries, extractDir)
    checkEq("extract count", 2, extracted.size)
    check("extracted files exist", extracted.all { it.isFile && it.length() > 0 })

    val apkmManifest = """{"name":"Example","package_name":"com.example.app","version_name":"2.3.1","version_code":"231","splits":{"config.arm64_v8a":["config.arm64_v8a.apk"]}}"""
    val apkm = zipFile(
        File(tmp, "app.apkm"),
        mapOf(
            "manifest.json" to apkmManifest.toByteArray(),
            "base.apk" to ByteArray(64),
            "config.arm64_v8a.apk" to ByteArray(32)
        )
    )
    val aPlan = BundleParser.parse(apkm)
    checkEq("apkm kind", BundleKind.APKM, aPlan.kind)
    check("apkm config kind", aPlan.entries.any { it.kind == SplitKind.CONFIG_SPLIT })

    val junk = zipFile(File(tmp, "junk.zip"), mapOf("readme.txt" to "hi".toByteArray()))
    val jPlan = BundleParser.parse(junk)
    check("junk marked malformed", jPlan.isMalformed)

    val (kind1, _, abi1) = BundleParser.classifyApkFileName("split_config.x86_64.apk", null)
    check("classify x86_64 config", kind1 == SplitKind.CONFIG_SPLIT && abi1 == "x86_64")

    // Folder bundle
    val folder = File(tmp, "bundlefolder").apply { mkdirs() }
    File(folder, "base.apk").writeBytes(ByteArray(10))
    File(folder, "split_config.arm64_v8a.apk").writeBytes(ByteArray(10))
    val fPlan = BundleParser.parse(folder)
    checkEq("folder kind", BundleKind.MULTI_APK, fPlan.kind)
    checkEq("folder entries", 2, fPlan.entries.size)
    checkEq("folder filesFor", 2, BundleParser.filesFor(fPlan).size)

    // V1 cert reading on a plain apk (no META-INF signatures) -> null
    check("v1 signatures absent -> null", Certificates.readV1Signatures(baseApk) == null)
    check("pkcs7 garbage -> null", Certificates.parsePkcs7(byteArrayOf(1, 2, 3)) == null)
}

private fun testPermissionRisk() {
    println("== PermissionRisk ==")
    val none = PermissionRisk.assess(listOf("android.permission.INTERNET", "android.permission.VIBRATE"))
    checkEq("low grade", PermissionRisk.Grade.LOW, none.grade)
    val sms = PermissionRisk.assess(listOf(PERM_SMS, PERM_LOCATION))
    check("sms+location at least medium", sms.grade.ordinal >= PermissionRisk.Grade.MEDIUM.ordinal, "grade=${sms.grade} score=${sms.score}")
    checkEq("dangerous count", 2, sms.dangerous.size)
    val evil = PermissionRisk.assess(listOf(PERM_INSTALL, PERM_MANAGE_EXT, PERM_OVERLAY, PERM_SMS, PERM_LOCATION, PERM_CAMERA))
    checkEq("critical grade", PermissionRisk.Grade.CRITICAL, evil.grade)
    check("unknown permission normal", PermissionRisk.describe("com.example.CUSTOM").level == PermissionRisk.Level.NORMAL)
}

private const val PERM_SMS = "android.permission.SEND_SMS"
private const val PERM_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
private const val PERM_INSTALL = "android.permission.REQUEST_INSTALL_PACKAGES"
private const val PERM_MANAGE_EXT = "android.permission.MANAGE_EXTERNAL_STORAGE"
private const val PERM_OVERLAY = "android.permission.SYSTEM_ALERT_WINDOW"
private const val PERM_CAMERA = "android.permission.CAMERA"

private fun testQueueManager() {
    println("== QueueManager ==")
    val ran = AtomicInteger(0)
    val changed = AtomicInteger(0)
    val q = QueueManager(object : QueueManager.Listener {
        override fun onChanged(job: QueueManager.Job) { changed.incrementAndGet() }
    })
    q.start()
    val latch = CountDownLatch(3)
    val ids = (1..3).map { i ->
        q.submit(QueueManager.JobType.GENERIC, "job$i") { control ->
            control.reportProgress(0.5f)
            ran.incrementAndGet()
            latch.countDown()
            QueueManager.Outcome.Success("ok$i")
        }
    }
    check("tasks completed", latch.await(10, TimeUnit.SECONDS))
    // wait briefly for finish transitions
    val deadline = System.currentTimeMillis() + 5000
    while (System.currentTimeMillis() < deadline) {
        val snap = q.snapshot()
        if (snap.all { it.state == QueueManager.JobState.SUCCEEDED }) break
        Thread.sleep(20)
    }
    checkEq("all ran", 3, ran.get())
    check("all succeeded", q.snapshot().all { it.state == QueueManager.JobState.SUCCEEDED })
    check("listener fired", changed.get() >= 3)
    checkEq("snapshot size", 3, q.snapshot().size)
    check("ids unique", ids.toSet().size == 3)

    // Failure outcome
    val failLatch = CountDownLatch(1)
    q.submit(QueueManager.JobType.GENERIC, "boomer") {
        failLatch.countDown()
        QueueManager.Outcome.Failure("E_TEST", "boom")
    }
    check("failure task ran", failLatch.await(5, TimeUnit.SECONDS))
    val deadline2 = System.currentTimeMillis() + 5000
    while (System.currentTimeMillis() < deadline2) {
        if (q.snapshot().any { it.title == "boomer" && it.state == QueueManager.JobState.FAILED }) break
        Thread.sleep(20)
    }
    check("failure recorded", q.snapshot().any { it.title == "boomer" && it.errorCode == "E_TEST" })

    q.clearFinished()
    checkEq("cleared finished", 0, q.snapshot().size)
    q.shutdown()
}

private fun testBackupManifest() {
    println("== BackupManifest ==")
    val manifest = BackupManifest(
        backupId = "com.example_231_123",
        packageName = "com.example.app",
        label = "Example",
        versionName = "2.3.1",
        versionCode = 231L,
        createdAtMs = 1_700_000_000_000L,
        files = listOf(
            BackupFileEntry("base.apk", "apk/base.apk", 1024, "aa".repeat(32)),
            BackupFileEntry("config.arm64_v8a.apk", "apk/config.arm64_v8a.apk", 512, "bb".repeat(32), "config.arm64_v8a")
        )
    )
    val parsed = BackupManifest.fromJson(manifest.toJsonString())
    checkEq("pkg roundtrip", "com.example.app", parsed.packageName)
    checkEq("version roundtrip", 231L, parsed.versionCode)
    checkEq("files roundtrip", 2, parsed.files.size)
    checkEq("splitName roundtrip", "config.arm64_v8a", parsed.files[1].splitName)
    checkEq("total size", 1536L, parsed.totalSizeBytes)

    var threw = false
    try { BackupManifest.fromJson("""{"nope":1}""") } catch (_: Exception) { threw = true }
    check("missing package throws", threw)
}

private fun testComparator() {
    println("== PackageComparator ==")
    val a = InspectionReport(
        kind = BundleKind.SINGLE_APK, packageName = "com.example.app", versionName = "1.0",
        versionCode = 1L, permissions = listOf("android.permission.INTERNET"),
        abis = setOf("arm64-v8a"), fileSizeBytes = 1000
    )
    val b = InspectionReport(
        kind = BundleKind.SINGLE_APK, packageName = "com.example.app", versionName = "2.0",
        versionCode = 2L, permissions = listOf("android.permission.INTERNET", "android.permission.CAMERA"),
        abis = setOf("arm64-v8a", "x86_64"), fileSizeBytes = 2000
    )
    val c = PackageComparator.compare(a, b)
    check("same package", c.samePackage)
    checkEq("upgrade delta", VersionDelta.UPGRADE, c.versionDelta)
    checkEq("permission added", listOf("android.permission.CAMERA"), c.permissionsAdded)
    checkEq("abi added", listOf("x86_64"), c.abisAdded)
    val reversed = PackageComparator.compare(b, a)
    checkEq("downgrade delta", VersionDelta.DOWNGRADE, reversed.versionDelta)
}

private fun testRepositoryIndex() {
    println("== RepositoryIndex ==")
    val sha = "ab".repeat(32)
    val entries = listOf(
        RepoEntry("1", "a.apk", 1000, sha256 = sha, modifiedAtMs = 100),
        RepoEntry("2", "b.apk", 1000, sha256 = sha, modifiedAtMs = 200),
        RepoEntry("3", "c.apk", 500, sha256 = "cd".repeat(32), modifiedAtMs = 300),
        RepoEntry("4", "d.apk", 700, modifiedAtMs = 400) // no hash -> ignored
    )
    val groups = RepositoryIndex.findDuplicates(entries)
    checkEq("one dup group", 1, groups.size)
    checkEq("wasted bytes keep newest", 1000L, groups.firstOrNull()?.wastedBytes)
}

private fun testProfiles() {
    println("== InstallProfile ==")
    val profile = InstallProfile(
        name = "Root silent",
        mode = InstallMode.ROOT,
        grantAllRuntimePermissions = true,
        userId = 10
    )
    val restored = InstallProfile.listFromJsonString(InstallProfile.listToJsonString(listOf(profile)))
    checkEq("profile roundtrip count", 1, restored.size)
    checkEq("profile mode", InstallMode.ROOT, restored.firstOrNull()?.mode)
    checkEq("profile user", 10, restored.firstOrNull()?.userId)
    check("defaults present", InstallProfile.defaultProfiles().isNotEmpty())
    checkEq("garbage json -> empty", 0, InstallProfile.listFromJsonString("not json").size)
}
