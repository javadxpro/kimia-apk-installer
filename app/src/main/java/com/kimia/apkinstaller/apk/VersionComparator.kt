package com.kimia.apkinstaller.apk

/** Direction of a candidate package relative to what is installed. */
enum class VersionDelta { UPGRADE, SAME, DOWNGRADE, UNKNOWN }

/**
 * Semantic-ish version comparison for Android versionName values.
 *
 * Android's versionCode is authoritative when present; versionName comparison
 * is the fallback and follows a tolerant tokenisation:
 *  - split on '.', '-', '_' and '+' separators,
 *  - numeric tokens compare numerically (missing token == 0),
 *  - alphanumeric tokens compare lexicographically,
 *  - a numeric token sorts after an alphanumeric one at the same position
 *    (so "1.0-rc1" < "1.0" style suffixes behave sensibly),
 *  - longer fully-zero-padded versions are equal ("1.0" == "1.0.0").
 *
 * Pure JVM — unit-tested without Android.
 */
object VersionComparator {

    fun compareVersionNames(a: String?, b: String?): Int {
        if (a == b) return 0
        if (a.isNullOrBlank()) return -1
        if (b.isNullOrBlank()) return 1
        val ta = tokenize(a)
        val tb = tokenize(b)
        val len = maxOf(ta.size, tb.size)
        for (i in 0 until len) {
            val x = ta.getOrNull(i)
            val y = tb.getOrNull(i)
            val cmp = compareTokens(x, y)
            if (cmp != 0) return cmp
        }
        return 0
    }

    /** Positive when [candidate] is newer than [installed]. Null when unknown. */
    fun compareVersionCodes(candidate: Long?, installed: Long?): Int? {
        if (candidate == null || installed == null) return null
        return candidate.compareTo(installed)
    }

    fun delta(
        candidateVersionCode: Long?,
        installedVersionCode: Long?,
        candidateName: String?,
        installedName: String?
    ): VersionDelta {
        compareVersionCodes(candidateVersionCode, installedVersionCode)?.let { cmp ->
            return when {
                cmp > 0 -> VersionDelta.UPGRADE
                cmp < 0 -> VersionDelta.DOWNGRADE
                else -> VersionDelta.SAME
            }
        }
        val named = compareVersionNames(candidateName, installedName)
        if (candidateName.isNullOrBlank() && installedName.isNullOrBlank()) return VersionDelta.UNKNOWN
        return when {
            named > 0 -> VersionDelta.UPGRADE
            named < 0 -> VersionDelta.DOWNGRADE
            else -> VersionDelta.SAME
        }
    }

    fun isDowngrade(
        candidateVersionCode: Long?, installedVersionCode: Long?,
        candidateName: String?, installedName: String?
    ): Boolean = delta(candidateVersionCode, installedVersionCode, candidateName, installedName) == VersionDelta.DOWNGRADE

    private fun tokenize(version: String): List<String> =
        version.split('.', '-', '_', '+', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun compareTokens(x: String?, y: String?): Int {
        if (x == null && y == null) return 0
        // Missing token behaves like numeric 0.
        val a = x ?: "0"
        val b = y ?: "0"
        if (a == b) return 0
        val aNum = a.toLongOrNull()
        val bNum = b.toLongOrNull()
        return when {
            aNum != null && bNum != null -> aNum.compareTo(bNum)
            aNum != null -> 1 // numeric > alphanumeric suffix (release > prerelease tag)
            bNum != null -> -1
            else -> a.compareTo(b, ignoreCase = true)
        }
    }
}
