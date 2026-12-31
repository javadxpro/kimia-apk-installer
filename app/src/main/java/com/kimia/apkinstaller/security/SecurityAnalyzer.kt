package com.kimia.apkinstaller.security

import com.kimia.apkinstaller.apk.InspectionReport
import com.kimia.apkinstaller.apk.PermissionRisk
import com.kimia.apkinstaller.apk.VersionComparator
import com.kimia.apkinstaller.apk.VersionDelta

/**
 * Security Center analysis.
 *
 * IMPORTANT SCOPE LIMIT: this analyzer performs signature/certificate,
 * permission-risk, compatibility and integrity checks. It is NOT an
 * antivirus/malware scanner and makes no malware claims — there is no
 * signature database, no heuristics engine and no cloud lookup.
 */
object SecurityAnalyzer {

    data class Compatibility(
        val minSdkOk: Boolean?,
        val targetSdk: Int?,
        val abiOk: Boolean?,
        val deviceAbis: List<String>,
        val packageAbis: List<String>,
        val note: String?
    )

    data class SignatureCheck(
        val signerFingerprint: String?,
        val installedFingerprint: String?,
        val matchesInstalled: Boolean?,
        val certificateCount: Int,
        val certExpired: Boolean
    )

    data class Report(
        val inspection: InspectionReport,
        val permissionAssessment: PermissionRisk.Assessment,
        val compatibility: Compatibility,
        val signatureCheck: SignatureCheck,
        val versionDelta: VersionDelta,
        val signatureConflictRisk: Boolean,
        val downgradeRisk: Boolean,
        val malformed: Boolean,
        val notes: List<String>
    )

    /** Well-known installer stores (used only for an informational note). */
    private val KNOWN_STORES = mapOf(
        "com.android.vending" to "Google Play",
        "org.fdroid.fdroid" to "F-Droid",
        "com.apkpure.aegon" to "APKPure",
        "com.apkmirror" to "APKMirror"
    )

    fun analyze(
        inspection: InspectionReport,
        installed: InspectionReport?,
        deviceSdk: Int,
        deviceAbis: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): Report {
        val assessment = PermissionRisk.assess(inspection.permissions)
        val notes = mutableListOf<String>()

        val minSdkOk = inspection.minSdk?.let { deviceSdk >= it }
        if (minSdkOk == false) {
            notes.add("Requires Android API ${inspection.minSdk} (device: API $deviceSdk)")
        }

        val pkgAbis = inspection.abis
        val abiOk = when {
            pkgAbis.isEmpty() -> null // pure-Java packages have no ABI constraint
            else -> pkgAbis.any { it in deviceAbis }
        }
        if (abiOk == false) {
            notes.add("Native ABIs (${pkgAbis.joinToString()}) do not match this device (${deviceAbis.joinToString()})")
        }

        val signer = inspection.primarySha256
        val installedSigner = installed?.primarySha256
        val matchesInstalled = if (signer != null && installedSigner != null) signer == installedSigner else null
        val certExpired = inspection.signature?.certificates?.any { nowMs > it.notAfterEpochMs } == true
        if (certExpired) notes.add("A signer certificate is expired (install may still succeed; treat with caution)")

        val signatureConflictRisk = matchesInstalled == false
        if (signatureConflictRisk) {
            notes.add("Signer differs from the installed app — Android will reject an update; uninstall first if replacing intentionally")
        }

        val delta = VersionComparator.delta(
            inspection.versionCode, installed?.versionCode,
            inspection.versionName, installed?.versionName
        )
        val downgradeRisk = delta == VersionDelta.DOWNGRADE
        if (downgradeRisk) {
            notes.add("Older than the installed version (downgrade)")
        }
        if (inspection.debuggable == true) {
            notes.add("Package is debuggable (test builds are usually debuggable)")
        }
        if (inspection.allowBackup == true) {
            notes.add("android:allowBackup is enabled — app data may be backed up by adb/root tools")
        }
        inspection.installerPackage?.let { inst ->
            val store = KNOWN_STORES[inst]
            if (store != null) notes.add("Installed from $store ($inst)")
        }
        if (inspection.signature?.certificates.isNullOrEmpty()) {
            notes.add("No signer certificate could be read at this layer (see Signature section)")
        }
        if (inspection.warnings.isNotEmpty()) {
            notes.addAll(inspection.warnings)
        }

        val malformed = inspection.warnings.any { w ->
            w.contains("could not", ignoreCase = true) ||
                w.contains("unreadable", ignoreCase = true) ||
                w.contains("No APK entries", ignoreCase = true)
        }

        return Report(
            inspection = inspection,
            permissionAssessment = assessment,
            compatibility = Compatibility(
                minSdkOk = minSdkOk,
                targetSdk = inspection.targetSdk,
                abiOk = abiOk,
                deviceAbis = deviceAbis,
                packageAbis = pkgAbis.sorted(),
                note = when {
                    minSdkOk == false -> "minSdk too high for this device"
                    abiOk == false -> "ABI mismatch"
                    else -> null
                }
            ),
            signatureCheck = SignatureCheck(
                signerFingerprint = signer,
                installedFingerprint = installedSigner,
                matchesInstalled = matchesInstalled,
                certificateCount = inspection.signature?.certificates?.size ?: 0,
                certExpired = certExpired
            ),
            versionDelta = delta,
            signatureConflictRisk = signatureConflictRisk,
            downgradeRisk = downgradeRisk,
            malformed = malformed,
            notes = notes
        )
    }
}
