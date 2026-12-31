package com.kimia.apkinstaller.tools

import com.kimia.apkinstaller.apk.BundleKind

/**
 * Repository entries and duplicate detection (pure).
 * The Android layer enumerates files (SAF tree, imports dir, MediaStore) and
 * fills these models; hashing/grouping logic here is JVM-tested.
 */
data class RepoEntry(
    /** Stable id: file path or SAF document uri string. */
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val kind: BundleKind = BundleKind.UNKNOWN,
    /** SHA-256 when computed (lazy — hashing a whole repository is opt-in). */
    val sha256: String? = null,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    /** Where the entry was found: IMPORTS, REPOSITORY (SAF), DOWNLOADS, BACKUP. */
    val source: String = "IMPORTS",
    val modifiedAtMs: Long = 0L
)

object RepositoryIndex {

    data class DuplicateGroup(
        val sha256: String,
        val entries: List<RepoEntry>,
        /** Bytes reclaimable by keeping one copy. */
        val wastedBytes: Long
    )

    fun findDuplicates(entries: List<RepoEntry>): List<DuplicateGroup> =
        entries
            .filter { !it.sha256.isNullOrBlank() && it.sizeBytes > 0 }
            .groupBy { it.sha256.orEmpty() }
            .filter { (_, group) -> group.size > 1 }
            .map { (sha, group) ->
                val keep = group.maxByOrNull { it.modifiedAtMs } ?: group.first()
                val wasted = group.sumOf { it.sizeBytes } - keep.sizeBytes
                DuplicateGroup(sha, group, wasted.coerceAtLeast(0L))
            }
            .sortedByDescending { it.wastedBytes }

    fun totalWastedBytes(groups: List<DuplicateGroup>): Long = groups.sumOf { it.wastedBytes }

    /** Same package+versionCode found several times (different files/hashes). */
    fun findSameVersionRepeats(entries: List<RepoEntry>): List<RepoEntry> =
        entries
            .filter { !it.packageName.isNullOrBlank() && it.versionCode != null }
            .groupBy { it.packageName to it.versionCode }
            .filter { it.value.size > 1 }
            .values
            .flatten()
            .sortedWith(compareBy<RepoEntry> { it.packageName }.thenByDescending { it.modifiedAtMs })
}
