package com.kimia.apkinstaller.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/**
 * Android-layer inspection: merges PackageManager archive metadata with the
 * pure ZIP-level [BundleParser]/[Certificates] results into one
 * [InspectionReport]. This is the class the Bridge and Security Center call.
 *
 * Multi-APK bundles (.xapk/.apkm): PackageManager can only parse a single
 * base.apk; the parser extracts the base to a temp file for manifest data
 * while the full split list comes from the bundle plan.
 */
class ApkInspector(private val context: Context) {

    private val pm: PackageManager get() = context.packageManager

    // Cache of path+mtime -> report to avoid re-hashing big files on every UI refresh.
    private val cache = mutableMapOf<String, InspectionReport>()

    fun inspectFile(file: File, computeHash: Boolean = true): InspectionReport {
        val key = file.absolutePath + "|" + file.length() + "|" + file.lastModified() + "|" + computeHash
        synchronized(cache) { cache[key]?.let { return it } }

        val plan = try {
            BundleParser.parse(file)
        } catch (e: Exception) {
            return InspectionReport(
                kind = BundleKind.UNKNOWN,
                fileSizeBytes = if (file.isFile) file.length() else 0L,
                sourcePath = file.absolutePath,
                warnings = listOf("Could not parse file: ${e.message}"),
                isInstalled = false
            )
        }

        val warnings = plan.warnings.toMutableList()
        val archiveFile: File? = when (plan.kind) {
            BundleKind.SINGLE_APK -> if (file.isFile) file else plan.sourceFile
            BundleKind.MULTI_APK -> BundleParser.filesFor(plan).firstOrNull { it.name.equals("base.apk", true) }
                ?: BundleParser.filesFor(plan).firstOrNull()
            else -> null // bundle containers: base.apk parsed after extraction by caller paths
        }

        var report = InspectionReport(
            kind = plan.kind,
            packageName = plan.manifest?.packageName,
            label = plan.manifest?.name,
            versionName = plan.manifest?.versionName,
            versionCode = plan.manifest?.versionCode,
            minSdk = plan.manifest?.minSdk,
            fileSizeBytes = if (file.isFile) file.length() else plan.totalSizeBytes,
            abis = plan.abis,
            splits = plan.entries,
            sha256 = if (computeHash && file.isFile) runCatching { Hashing.sha256Hex(file) }.getOrNull() else null,
            sourcePath = file.absolutePath,
            warnings = warnings,
            isInstalled = false
        )

        if (archiveFile != null && archiveFile.isFile) {
            report = mergeArchiveInfo(report, archiveFile)
        }

        // Installed-version facts + conflict data.
        report.packageName?.let { pkg ->
            installedInfo(pkg)?.let { installed ->
                report = report.copy(
                    isInstalled = true,
                    installedVersionCode = installed.longVersionCodeCompat(),
                    installedVersionName = installed.versionName,
                    installerPackage = installerPackageCompat(pkg)
                )
            } ?: run { report = report.copy(isInstalled = false) }
        }

        synchronized(cache) {
            if (cache.size > 64) cache.clear()
            cache[key] = report
        }
        return report
    }

    /**
     * Inspection for an extracted bundle: [baseApk] provides manifest data,
     * [report] already carries kind/splits/sha from the container.
     */
    fun mergeArchiveInfo(report: InspectionReport, apkFile: File): InspectionReport {
        val info = archiveInfo(apkFile) ?: return report.copy(
            warnings = report.warnings + "PackageManager could not parse this APK (corrupt or non-APK content)"
        )
        val appInfo = info.applicationInfo
        val label = try {
            appInfo?.let { pm.getApplicationLabel(it)?.toString() }
        } catch (_: Exception) { null }

        val signature = readSignature(info, apkFile)
        val abis = report.abis + BundleParser.scanAbiFolders(apkFile)
        val fromFlags = flagAllowBackup()
        return report.copy(
            packageName = info.packageName ?: report.packageName,
            label = label ?: report.label,
            versionName = info.versionName ?: report.versionName,
            versionCode = info.longVersionCodeCompat(),
            minSdk = appInfo?.minSdkVersion ?: report.minSdk,
            targetSdk = appInfo?.targetSdkVersion ?: report.targetSdk,
            permissions = info.requestedPermissions?.toList() ?: report.permissions,
            signature = signature ?: report.signature,
            abis = abis,
            debuggable = appInfo?.let { (it.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 },
            testOnly = appInfo?.let { (it.flags and ApplicationInfo.FLAG_TEST_ONLY) != 0 },
            allowBackup = if (fromFlags != null && appInfo != null) {
                (appInfo.flags and fromFlags) != 0
            } else null,
            isSystemApp = appInfo?.let { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 }
        )
    }

    fun installedInfo(packageName: String): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(
                    (PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
                        PackageManager.GET_META_DATA).toLong()
                )
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(
                packageName,
                PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
                    PackageManager.GET_META_DATA
            )
        }
    } catch (_: Exception) {
        null
    }

    fun archiveInfo(apkFile: File): PackageInfo? {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
            PackageManager.GET_META_DATA
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Signature facts: prefers PackageManager SigningInfo (covers v2/v3/v4 and
     * rotation proofs) and falls back to pure ZIP-level v1 parsing.
     */
    fun readSignature(info: PackageInfo, apkFile: File? = null): SignatureInfo? {
        val fromPm = signatureFromPackageInfo(info)
        if (fromPm != null && fromPm.certificates.isNotEmpty()) return fromPm
        if (apkFile != null) {
            val v1 = Certificates.readV1Signatures(apkFile)
            if (v1 != null) {
                return v1.copy(hasV2OrLaterScheme = fromPm?.hasV2OrLaterScheme)
            }
        }
        return fromPm
    }

    private fun signatureFromPackageInfo(info: PackageInfo): SignatureInfo? {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return null
                val signers = signingInfo.apkContentsSigners
                    ?: signingInfo.signingCertificateHistory
                    ?: return SignatureInfo(hasV2OrLaterScheme = true)
                @Suppress("DEPRECATION")
                val certs = signers.mapNotNull { sig ->
                    try {
                        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                        val cert = cf.generateCertificate(java.io.ByteArrayInputStream(sig.toByteArray()))
                        (cert as? java.security.cert.X509Certificate)?.let { Certificates.fromX509(it) }
                    } catch (_: Exception) {
                        null
                    }
                }
                return SignatureInfo(
                    certificates = certs,
                    hasV1Scheme = false, // refined by caller merge when a file is available
                    hasV2OrLaterScheme = true,
                    signingSchemeConsistent = signingInfo.signingCertificateHistory != null
                )
            } else {
                @Suppress("DEPRECATION")
                val sigs = info.signatures ?: return null
                val certs = sigs.mapNotNull { sig ->
                    try {
                        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                        val cert = cf.generateCertificate(java.io.ByteArrayInputStream(sig.toByteArray()))
                        (cert as? java.security.cert.X509Certificate)?.let { Certificates.fromX509(it) }
                    } catch (_: Exception) { null }
                }
                return SignatureInfo(certificates = certs, hasV1Scheme = true, hasV2OrLaterScheme = false)
            }
        } catch (_: Exception) {
            return null
        }
    }

    fun installerPackageCompat(packageName: String): String? {
        return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Reflective: InstallSourceInfo getters changed across API levels
            // (installerPackageName deprecated/removed in newer stubs).
            val info = pm.getInstallSourceInfo(packageName)
            val cls = info.javaClass
            for (m in listOf("getInstallerPackageName", "getInstallingPackageName", "getInstallInitiatingPackageName")) {
                try {
                    val v = cls.getMethod(m).invoke(info) as? String
                    if (!v.isNullOrBlank()) return v
                } catch (_: Exception) { }
            }
            null
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(packageName)
        }
    } catch (_: Exception) {
        null
    }
    }

    /** android:allowBackup flag of an ApplicationInfo (reflective; null if unavailable). */
    fun isAllowBackup(appInfo: ApplicationInfo): Boolean? {
        val flag = flagAllowBackup() ?: return null
        return (appInfo.flags and flag) != 0
    }

    private fun flagAllowBackup(): Int? = try {
        val field = ApplicationInfo::class.java.getField("FLAG_ALLOW_BACKUP")
        field.getInt(null)
    } catch (_: Exception) {
        null
    }
}

/** longVersionCode without depending on the API-28 property at compile-time issues. */
fun PackageInfo.longVersionCodeCompat(): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()
