package com.kimia.apkinstaller.apk

/**
 * Pure domain models for APK intelligence.
 *
 * These types deliberately contain no Android APIs: they are produced by the
 * Android layer (PackageManager) merged with the pure ZIP-level parser, and
 * consumed unchanged by the JVM tests, the bridge DTO mapper and the
 * comparator/security services.
 */

/** Container format detected for an input package file. */
enum class BundleKind {
    /** A single .apk file. */
    SINGLE_APK,

    /** .xapk — ZIP with manifest.json + base/split APKs (APKPure style). */
    XAPK,

    /** .apkm — ZIP with manifest.json + split APKs (APKMirror style). */
    APKM,

    /** A folder/extracted set of APKs belonging to one package. */
    MULTI_APK,

    /** A .zip whose contents could not be classified. */
    UNKNOWN
}

enum class SplitKind {
    BASE,
    SPLIT,
    CONFIG_SPLIT,
    UNKNOWN
}

/** One APK entry inside a bundle (or the single APK itself). */
data class SplitEntry(
    val fileName: String,
    /** Bundle-relative path when extracted, e.g. "split_config.arm64_v8a.apk". */
    val entryPath: String,
    val sizeBytes: Long,
    val kind: SplitKind = SplitKind.UNKNOWN,
    /** Android split name ("config.arm64_v8a", ...) when known. */
    val splitName: String? = null,
    /** ABI implied by the entry name/config, if any. */
    val abi: String? = null
)

/** X.509 signer certificate facts (SHA-256 fingerprint is the portable identity). */
data class CertInfo(
    val subject: String,
    val issuer: String,
    val serialNumberHex: String,
    val sha256Fingerprint: String,
    val notBeforeEpochMs: Long,
    val notAfterEpochMs: Long,
    val signatureAlgorithm: String
)

data class SignatureInfo(
    val certificates: List<CertInfo> = emptyList(),
    /** True when META-INF signature files (.SF/.RSA/.EC/.DSA) are present (v1 scheme). */
    val hasV1Scheme: Boolean = false,
    /** True when signing-block entries suggest v2/v3/v4 schemes (set by the Android layer). */
    val hasV2OrLaterScheme: Boolean? = null,
    /** Compared by PackageManager: all signers identical across schemes. */
    val signingSchemeConsistent: Boolean? = null
)

/**
 * Full inspection report for one package file/bundle or one installed app.
 * Nullable fields mean "not available at this layer" (e.g. archive inspection
 * cannot always resolve the label before install).
 */
data class InspectionReport(
    val kind: BundleKind,
    val packageName: String? = null,
    val label: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val permissions: List<String> = emptyList(),
    val signature: SignatureInfo? = null,
    /** SHA-256 of the source file (single APK or bundle container). */
    val sha256: String? = null,
    val fileSizeBytes: Long = 0L,
    /** ABIs seen in native lib folders / config split names. */
    val abis: Set<String> = emptySet(),
    val splits: List<SplitEntry> = emptyList(),
    val debuggable: Boolean? = null,
    val allowBackup: Boolean? = null,
    val testOnly: Boolean? = null,
    /** Installer package that provided an installed app, when known. */
    val installerPackage: String? = null,
    val isSystemApp: Boolean? = null,
    val isInstalled: Boolean? = null,
    val installedVersionCode: Long? = null,
    val installedVersionName: String? = null,
    /** Path of the inspected file on this device (native layer only). */
    val sourcePath: String? = null,
    /** Non-fatal problems discovered while parsing (malformed indicators). */
    val warnings: List<String> = emptyList()
) {
    val totalSplitSizeBytes: Long get() = splits.sumOf { it.sizeBytes }
    val primarySha256: String? get() = signature?.certificates?.firstOrNull()?.sha256Fingerprint
}
