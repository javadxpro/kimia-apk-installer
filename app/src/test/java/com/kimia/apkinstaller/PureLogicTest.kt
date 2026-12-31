package com.kimia.apkinstaller

import com.kimia.apkinstaller.apk.BundleKind
import com.kimia.apkinstaller.apk.BundleParser
import com.kimia.apkinstaller.apk.Hashing
import com.kimia.apkinstaller.apk.PermissionRisk
import com.kimia.apkinstaller.apk.VersionComparator
import com.kimia.apkinstaller.apk.VersionDelta
import com.kimia.apkinstaller.backup.BackupFileEntry
import com.kimia.apkinstaller.backup.BackupManifest
import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.core.asLongOrNull
import com.kimia.apkinstaller.core.str
import com.kimia.apkinstaller.profiles.InstallProfile
import com.kimia.apkinstaller.tools.RepoEntry
import com.kimia.apkinstaller.tools.RepositoryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Local JVM unit tests for the pure modules (no Android APIs).
 * The same logic is exercised without Gradle by pure-tests/TestMain.kt via
 * scripts/run-pure-tests.sh; these tests run in CI with testDebugUnitTest.
 */
class PureLogicTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun jsonRoundTripAndUnicode() {
        val parsed = JsonParser.parse("""{"emoji":"\uD83D\uDE00","n":42}""") as JObj
        assertEquals("😀", parsed.str("emoji"))
        assertEquals(42L, parsed.fields["n"].asLongOrNull())
    }

    @Test
    fun sha256KnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Hashing.sha256Hex("abc".toByteArray())
        )
    }

    @Test
    fun versionComparatorRules() {
        assertTrue(VersionComparator.compareVersionNames("1.10", "1.9") > 0)
        assertEquals(0, VersionComparator.compareVersionNames("1.0", "1.0.0"))
        assertEquals(VersionDelta.DOWNGRADE, VersionComparator.delta(5L, 9L, "1.0", "2.0"))
        assertEquals(VersionDelta.UPGRADE, VersionComparator.delta(10L, 9L, "0.1", "9.9"))
    }

    @Test
    fun xapkBundleParsing() {
        val xapk = zip(tmp.newFile("app.xapk"), mapOf(
            "manifest.json" to """{"package_name":"com.example.app","version_name":"2.3.1","version_code":231,"split_apks":[{"file":"base.apk"},{"file":"split_config.arm64_v8a.apk","name":"config.arm64_v8a"}]}""".toByteArray(),
            "base.apk" to ByteArray(1024),
            "split_config.arm64_v8a.apk" to ByteArray(512)
        ))
        val plan = BundleParser.parse(xapk)
        assertEquals(BundleKind.XAPK, plan.kind)
        assertEquals(2, plan.entries.size)
        assertEquals("com.example.app", plan.manifest?.packageName)
        assertEquals(231L, plan.manifest?.versionCode)
        assertTrue(plan.entries.any { it.abi == "arm64-v8a" })

        val outDir = tmp.newFolder("extracted")
        val files = BundleParser.extract(plan, plan.entries, outDir)
        assertEquals(2, files.size)
        assertTrue(files.all { it.isFile })
    }

    @Test
    fun malformedBundleIsFlagged() {
        val junk = zip(tmp.newFile("junk.zip"), mapOf("readme.txt" to "hi".toByteArray()))
        assertTrue(BundleParser.parse(junk).isMalformed)
    }

    @Test
    fun permissionRiskGrades() {
        assertEquals(
            PermissionRisk.Grade.CRITICAL,
            PermissionRisk.assess(listOf(
                "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.SEND_SMS",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.CAMERA"
            )).grade
        )
        assertEquals(PermissionRisk.Grade.LOW, PermissionRisk.assess(listOf("android.permission.INTERNET")).grade)
    }

    @Test
    fun queueRunsSequentiallyAndRecordsFailures() {
        val latch = CountDownLatch(2)
        val queue = QueueManager()
        queue.start()
        try {
            queue.submit(QueueManager.JobType.GENERIC, "ok") {
                latch.countDown()
                QueueManager.Outcome.Success("done")
            }
            queue.submit(QueueManager.JobType.GENERIC, "bad") {
                latch.countDown()
                QueueManager.Outcome.Failure("E_TEST", "boom")
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                val snap = queue.snapshot()
                if (snap.size == 2 && snap.all { it.state != QueueManager.JobState.RUNNING && it.state != QueueManager.JobState.QUEUED }) break
                Thread.sleep(20)
            }
            val snap = queue.snapshot()
            assertEquals(2, snap.size)
            assertTrue(snap.any { it.title == "bad" && it.errorCode == "E_TEST" })
        } finally {
            queue.shutdown()
        }
    }

    @Test
    fun backupManifestRoundTrip() {
        val manifest = BackupManifest(
            backupId = "com.example_231_1",
            packageName = "com.example.app",
            versionName = "2.3.1",
            versionCode = 231L,
            createdAtMs = 1700000000000L,
            files = listOf(BackupFileEntry("base.apk", "apk/base.apk", 1024, "aa".repeat(32)))
        )
        val parsed = BackupManifest.fromJson(manifest.toJsonString())
        assertEquals("com.example.app", parsed.packageName)
        assertEquals(231L, parsed.versionCode)
        assertEquals(1024L, parsed.totalSizeBytes)
        assertTrue(runCatching { BackupManifest.fromJson("""{"x":1}""") }.isFailure)
    }

    @Test
    fun duplicatesKeepNewestAndCountWasted() {
        val sha = "ab".repeat(32)
        val groups = RepositoryIndex.findDuplicates(listOf(
            RepoEntry("1", "a.apk", 1000, sha256 = sha, modifiedAtMs = 100),
            RepoEntry("2", "b.apk", 1000, sha256 = sha, modifiedAtMs = 200)
        ))
        assertEquals(1, groups.size)
        assertEquals(1000L, groups[0].wastedBytes)
    }

    @Test
    fun installProfileJsonRoundTrip() {
        val profile = InstallProfile(name = "Root silent", allowDowngrade = true)
        val restored = InstallProfile.listFromJsonString(InstallProfile.listToJsonString(listOf(profile)))
        assertEquals(1, restored.size)
        assertEquals("Root silent", restored[0].name)
        assertTrue(restored[0].allowDowngrade)
    }

    private fun zip(dest: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return dest
    }
}
