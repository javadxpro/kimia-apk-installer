package com.kimia.apkinstaller.tools

import com.kimia.apkinstaller.apk.InspectionReport
import com.kimia.apkinstaller.apk.VersionComparator
import com.kimia.apkinstaller.apk.VersionDelta

/**
 * Field-by-field comparison of two inspection reports (Package Comparator tool).
 * Pure: operates only on [InspectionReport] models.
 */
object PackageComparator {

    data class DiffRow(
        val field: String,
        val labelA: String,
        val labelB: String,
        val same: Boolean
    )

    data class Comparison(
        val rows: List<DiffRow>,
        val samePackage: Boolean,
        val versionDelta: VersionDelta,
        val signerSame: Boolean?,
        val permissionsAdded: List<String>,
        val permissionsRemoved: List<String>,
        val abisAdded: List<String>,
        val abisRemoved: List<String>
    )

    fun compare(a: InspectionReport, b: InspectionReport): Comparison {
        fun <T> row(field: String, va: T?, vb: T?, fmt: (T?) -> String = { it?.toString() ?: "—" }): DiffRow =
            DiffRow(field, fmt(va), fmt(vb), va == vb)

        val rows = listOf(
            row("packageName", a.packageName, b.packageName),
            row("label", a.label, b.label),
            row("versionName", a.versionName, b.versionName),
            row("versionCode", a.versionCode, b.versionCode),
            row("minSdk", a.minSdk, b.minSdk),
            row("targetSdk", a.targetSdk, b.targetSdk),
            row("kind", a.kind.name, b.kind.name),
            row("fileSize", a.fileSizeBytes, b.fileSizeBytes) { formatSize(it ?: 0L) },
            row("sha256", a.sha256?.take(16), b.sha256?.take(16)),
            row("primarySigner", a.primarySha256, b.primarySha256),
            row("abis", a.abis.sorted().joinToString(", ").ifEmpty { null }, b.abis.sorted().joinToString(", ").ifEmpty { null }),
            row("permissions", a.permissions.size.toString(), b.permissions.size.toString()),
            row("splits", a.splits.size.toString(), b.splits.size.toString()),
            row("debuggable", a.debuggable, b.debuggable),
            row("allowBackup", a.allowBackup, b.allowBackup)
        )

        val permsA = a.permissions.toSet()
        val permsB = b.permissions.toSet()
        val sigA = a.primarySha256
        val sigB = b.primarySha256

        return Comparison(
            rows = rows,
            samePackage = a.packageName != null && a.packageName == b.packageName,
            versionDelta = VersionComparator.delta(b.versionCode, a.versionCode, b.versionName, a.versionName),
            signerSame = if (sigA != null && sigB != null) sigA == sigB else null,
            permissionsAdded = (permsB - permsA).sorted(),
            permissionsRemoved = (permsA - permsB).sorted(),
            abisAdded = (b.abis - a.abis).sorted(),
            abisRemoved = (a.abis - b.abis).sorted()
        )
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = "B"
        for (u in units) {
            value /= 1024.0
            unit = u
            if (value < 1024.0) break
        }
        return "%.1f %s".format(value, unit)
    }
}
