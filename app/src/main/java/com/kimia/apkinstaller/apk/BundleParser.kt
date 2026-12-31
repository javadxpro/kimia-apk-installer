package com.kimia.apkinstaller.apk

import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.asLongOrNull
import com.kimia.apkinstaller.core.asString
import com.kimia.apkinstaller.core.obj
import com.kimia.apkinstaller.core.str
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Parsed XAPK/APKM container manifest (manifest.json) — fields are best-effort. */
data class BundleManifestInfo(
    val packageName: String? = null,
    val name: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    /** Map of split file name -> split name, when the container provides it. */
    val splitNameByFile: Map<String, String> = emptyMap()
)

/** Result of structurally analysing a candidate package file (ZIP level only). */
data class BundlePlan(
    val kind: BundleKind,
    val sourceFile: File,
    val entries: List<SplitEntry> = emptyList(),
    val manifest: BundleManifestInfo? = null,
    val abis: Set<String> = emptySet(),
    val warnings: List<String> = emptyList(),
    val isMalformed: Boolean = false
) {
    val totalSizeBytes: Long get() = entries.sumOf { it.sizeBytes }
    val hasBase: Boolean get() = entries.any { it.kind == SplitKind.BASE }
    val hasSplits: Boolean get() = entries.any { it.kind != SplitKind.BASE }
}

class BundleParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Structural (ZIP-level) analysis of .apk / .xapk / .apkm / .zip bundles.
 *
 * Responsibilities:
 *  - detect the container kind,
 *  - list base + split APK entries with sizes (central directory only — fast),
 *  - parse manifest.json of XAPK/APKM containers (APKPure / APKMirror formats),
 *  - infer native ABIs from `lib/<abi>/` folders and config split names,
 *  - extract entries safely (Zip-Slip protected).
 *
 * Package identity for plain .apk files comes from the Android layer
 * (PackageManager); this parser never parses the binary AndroidManifest.
 */
object BundleParser {

    // Ordered longest-first so "x86_64" wins over its prefix "x86" (same for armeabi variants).
    private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "armeabi", "x86")

    fun parse(file: File): BundlePlan {
        if (!file.exists()) throw BundleParseException("File not found: ${file.name}")
        val lower = file.name.lowercase()
        val warnings = mutableListOf<String>()

        if (lower.endsWith(".apk")) {
            val abis = scanAbiFolders(file)
            return BundlePlan(
                kind = BundleKind.SINGLE_APK,
                sourceFile = file,
                entries = listOf(
                    SplitEntry(
                        fileName = file.name,
                        entryPath = file.name,
                        sizeBytes = file.length(),
                        kind = SplitKind.BASE,
                        abi = abis.firstOrNull()
                    )
                ),
                abis = abis,
                warnings = warnings
            )
        }

        if (file.isDirectory) {
            val apks = file.walkTopDown().maxDepth(2)
                .filter { it.isFile && it.name.lowercase().endsWith(".apk") }
                .sortedBy { it.name }
                .toList()
            if (apks.isEmpty()) throw BundleParseException("No APK files in folder: ${file.name}")
            val entries = apks.map { apkFile ->
                val (kind, splitName, abi) = classifyApkFileName(apkFile.name, null)
                SplitEntry(apkFile.name, apkFile.name, apkFile.length(), kind, splitName, abi)
            }
            return BundlePlan(
                kind = BundleKind.MULTI_APK,
                sourceFile = file,
                entries = entries,
                abis = entries.mapNotNull { it.abi }.toSet(),
                warnings = warnings
            )
        }

        if (!lower.endsWith(".xapk") && !lower.endsWith(".apkm") && !lower.endsWith(".zip")) {
            throw BundleParseException("Unsupported file type: ${file.name}")
        }

        return parseZipBundle(file, lower)
    }

    private fun parseZipBundle(file: File, lower: String): BundlePlan {
        val warnings = mutableListOf<String>()
        val apkEntries = mutableListOf<SplitEntry>()
        val abiSet = mutableSetOf<String>()
        var manifest: BundleManifestInfo? = null
        var sawManifestJson = false
        var malformed = false

        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                val allNames = mutableListOf<String>()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory) continue
                    allNames.add(e.name)
                }

                // manifest.json (at root preferred; tolerate one nested level)
                val manifestEntryName = allNames.firstOrNull { it.equals("manifest.json", true) }
                    ?: allNames.firstOrNull { it.endsWith("/manifest.json", true) && it.count { c -> c == '/' } <= 1 }
                if (manifestEntryName != null) {
                    sawManifestJson = true
                    try {
                        val bytes = zip.getInputStream(zip.getEntry(manifestEntryName)).use { it.readBytes() }
                        manifest = parseBundleManifest(String(bytes, Charsets.UTF_8))
                    } catch (ex: Exception) {
                        warnings.add("manifest.json could not be parsed: ${ex.message}")
                    }
                }

                val splitMap = manifest?.splitNameByFile.orEmpty()
                for (name in allNames) {
                    val lowerName = name.lowercase()
                    if (!lowerName.endsWith(".apk")) continue
                    val baseName = name.substringAfterLast('/')
                    val (kind, splitName, abi) = classifyApkFileName(baseName, splitMap[baseName])
                    if (abi != null) abiSet.add(abi)
                    val size = zip.getEntry(name).size.coerceAtLeast(0L)
                    apkEntries.add(SplitEntry(baseName, name, size, kind, splitName, abi))
                }
            }
        } catch (ex: IOException) {
            malformed = true
            warnings.add("ZIP structure is unreadable: ${ex.message}")
        } catch (ex: Exception) {
            malformed = true
            warnings.add("Bundle parse failure: ${ex.message}")
        }

        if (apkEntries.isEmpty()) {
            malformed = true
            warnings.add("No APK entries found inside the bundle")
        }

        val kind = when {
            lower.endsWith(".xapk") -> BundleKind.XAPK
            lower.endsWith(".apkm") -> BundleKind.APKM
            sawManifestJson && apkEntries.size > 1 -> BundleKind.XAPK
            apkEntries.size == 1 -> BundleKind.SINGLE_APK
            else -> BundleKind.MULTI_APK
        }

        // Sorted: base first, then splits/configs by name — install order matters.
        val ordered = apkEntries.sortedWith(
            compareBy<SplitEntry> { if (it.kind == SplitKind.BASE) 0 else 1 }.thenBy { it.entryPath }
        )

        return BundlePlan(
            kind = kind,
            sourceFile = file,
            entries = ordered,
            manifest = manifest,
            abis = abiSet,
            warnings = warnings,
            isMalformed = malformed
        )
    }

    /**
     * Classify one APK file name into (kind, splitName, abi).
     * Handles APKM/APKPure naming ("base.apk", "split_config.arm64_v8a.apk",
     * "config.arm64_v8a.apk", "split_abi.apk" style names with language/abi tokens).
     */
    fun classifyApkFileName(fileName: String, knownSplitName: String?): Triple<SplitKind, String?, String?> {
        val base = fileName.substringAfterLast('/')
        val stem = base.removeSuffix(".apk").removeSuffix(".APK")
        val lower = stem.lowercase()
        val abi = KNOWN_ABIS.firstOrNull {
            lower.contains(it) || lower.contains(it.replace('-', '_'))
        }
        val kind = when {
            lower == "base" || lower == "main" -> SplitKind.BASE
            lower.startsWith("config.") || lower.contains("_config.") || lower.contains(".config.") -> SplitKind.CONFIG_SPLIT
            knownSplitName != null && knownSplitName.startsWith("config.") -> SplitKind.CONFIG_SPLIT
            lower.startsWith("split_") || lower.startsWith("split.") || lower.contains("split") -> SplitKind.SPLIT
            else -> SplitKind.UNKNOWN
        }
        val splitName = when {
            kind == SplitKind.BASE -> null
            knownSplitName != null -> knownSplitName
            lower.startsWith("split_") -> lower.removePrefix("split_")
            lower.startsWith("config.") -> lower
            lower.contains("split") && lower.length > 5 -> lower
            else -> null
        }
        return Triple(kind, splitName, abi)
    }

    fun parseBundleManifest(jsonText: String): BundleManifestInfo {
        val root = JsonParser.parse(jsonText).obj()
            ?: throw BundleParseException("manifest.json is not a JSON object")
        val localeObj = root.obj("locale")?.str("name")
        val name = root.str("name") ?: localeObj ?: root.str("title")
        val packageName = root.str("package_name") ?: root.str("packageName") ?: root.str("package")
        val versionName = root.str("version_name") ?: root.str("versionName") ?: root.str("version")
        fun numLong(vararg keys: String): Long? {
            for (k in keys) {
                val v = root.fields[k] ?: continue
                v.asLongOrNull()?.let { return it }
                v.asString()?.toLongOrNull()?.let { return it }
            }
            return null
        }
        fun numInt(vararg keys: String): Int? = numLong(*keys)?.toInt()
        val versionCode = numLong("version_code", "versionCode")
        val minSdk = numInt("min_sdk", "minSdk")

        // APKMirror APKM manifest: {"splits":{"name":"...", "config.<abi>": [...files]}} (best effort)
        // APKPure XAPK manifest: {"split_apks":[{"file":"base.apk"}, ...]} (best effort)
        val splitMap = mutableMapOf<String, String>()
        root.obj("splits")?.fields?.forEach { (splitName, value) ->
            val arr = (value as? com.kimia.apkinstaller.core.JArr)?.items.orEmpty()
            for (item in arr) {
                val fileName = item.asString()
                if (fileName != null) splitMap[fileName.substringAfterLast('/')] = splitName
            }
        }
        (root.fields["split_apks"] as? com.kimia.apkinstaller.core.JArr)?.items?.forEach { item ->
            val o = item.obj() ?: return@forEach
            val f = o.str("file") ?: return@forEach
            val sn = o.str("name") ?: o.str("split_name")
            if (sn != null) splitMap[f.substringAfterLast('/')] = sn
        }

        return BundleManifestInfo(
            packageName = packageName,
            name = name,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            splitNameByFile = splitMap
        )
    }

    /** Native ABIs present via lib/<abi> entries of a single APK. */
    fun scanAbiFolders(apkFile: File): Set<String> {
        val found = mutableSetOf<String>()
        try {
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/")) {
                        val abi = name.removePrefix("lib/").substringBefore('/')
                        if (abi.isNotEmpty()) found.add(abi)
                    }
                }
            }
        } catch (_: Exception) {
            // Not a readable ZIP — the Android layer will surface the real error.
        }
        return found
    }

    /**
     * Extracts [entries] of [plan] into [destDir], Zip-Slip safe.
     * Returns the extracted files in plan order.
     */
    fun extract(plan: BundlePlan, entries: List<SplitEntry>, destDir: File): List<File> {
        destDir.mkdirs()
        val destCanon = destDir.canonicalFile
        val out = mutableListOf<File>()
        ZipFile(plan.sourceFile).use { zip ->
            for (entry in entries) {
                val zipEntry = zip.getEntry(entry.entryPath)
                    ?: throw BundleParseException("Missing entry ${entry.entryPath} in ${plan.sourceFile.name}")
                val target = File(destDir, entry.fileName).canonicalFile
                require(target.path.startsWith(destCanon.path + File.separator)) {
                    "Zip-Slip blocked: ${entry.entryPath}"
                }
                target.parentFile?.mkdirs()
                zip.getInputStream(zipEntry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                out.add(target)
            }
        }
        return out
    }

    /** Convenience: a plan whose entries are already plain files (single APK / folder). */
    fun filesFor(plan: BundlePlan): List<File> =
        if (plan.kind == BundleKind.SINGLE_APK || plan.kind == BundleKind.MULTI_APK) {
            if (plan.sourceFile.isDirectory) {
                plan.entries.map { File(plan.sourceFile, it.entryPath).takeIf { f -> f.isFile } }.filterNotNull()
            } else {
                listOf(plan.sourceFile)
            }
        } else emptyList()
}
