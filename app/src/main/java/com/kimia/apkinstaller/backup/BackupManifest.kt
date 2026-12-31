package com.kimia.apkinstaller.backup

import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.asIntOrNull
import com.kimia.apkinstaller.core.asLongOrNull
import com.kimia.apkinstaller.core.arr
import com.kimia.apkinstaller.core.jArrOfStrings
import com.kimia.apkinstaller.core.jBool
import com.kimia.apkinstaller.core.jNum
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.jStr
import com.kimia.apkinstaller.core.long
import com.kimia.apkinstaller.core.obj
import com.kimia.apkinstaller.core.str
import com.kimia.apkinstaller.core.toJsonString

/**
 * Backup manifest ("kimia-backup.json") stored inside every backup ZIP.
 * Pure model + JSON mapping, so backup creation/verification logic is
 * fully testable on the JVM.
 *
 * Backup ZIP layout:
 *   kimia-backup.json
 *   apk/base.apk
 *   apk/<split files...>
 *
 * Only public package files (base + splits) are backed up. Private app data
 * (/data/data/<pkg>) is never included: Android forbids reading it without
 * root, and even with root this app deliberately does not copy app data —
 * see docs/ARCHITECTURE.md ("Backup scope").
 */
data class BackupFileEntry(
    val name: String,
    /** Path inside the backup ZIP, e.g. "apk/base.apk". */
    val zipPath: String,
    val sizeBytes: Long,
    val sha256: String,
    val splitName: String? = null
)

data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT,
    val backupId: String,
    val packageName: String,
    val label: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val createdAtMs: Long,
    val createdBy: String = "KIMIA APK Installer",
    val engine: String? = null,
    val userId: Int? = null,
    val installerPackage: String? = null,
    val permissions: List<String> = emptyList(),
    val files: List<BackupFileEntry> = emptyList()
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }

    fun toJson(): JObj = jObj(
        "formatVersion" to JNumSafe(formatVersion),
        "backupId" to JStr(backupId),
        "packageName" to JStr(packageName),
        "label" to label.jStr(),
        "versionName" to versionName.jStr(),
        "versionCode" to versionCode.jNum(),
        "minSdk" to minSdk.jNum(),
        "targetSdk" to targetSdk.jNum(),
        "createdAtMs" to JNumSafe(createdAtMs),
        "createdBy" to JStr(createdBy),
        "engine" to engine.jStr(),
        "userId" to userId.jNum(),
        "installerPackage" to installerPackage.jStr(),
        "permissions" to jArrOfStrings(permissions),
        "files" to JArr(files.map { f ->
            jObj(
                "name" to JStr(f.name),
                "zipPath" to JStr(f.zipPath),
                "sizeBytes" to JNumSafe(f.sizeBytes),
                "sha256" to JStr(f.sha256),
                "splitName" to f.splitName.jStr()
            )
        })
    )

    fun toJsonString(): String = toJson().toJsonString(pretty = true)

    companion object {
        const val CURRENT_FORMAT = 1
        const val MANIFEST_NAME = "kimia-backup.json"
        const val APK_DIR = "apk"

        fun fromJson(jsonText: String): BackupManifest {
            val root = JsonParser.parse(jsonText).obj()
                ?: throw IllegalArgumentException("Backup manifest is not a JSON object")
            val pkg = root.str("packageName")
                ?: throw IllegalArgumentException("Backup manifest misses packageName")
            val files = root.arr("files").mapNotNull { item ->
                val o = item.obj() ?: return@mapNotNull null
                val name = o.str("name") ?: return@mapNotNull null
                BackupFileEntry(
                    name = name,
                    zipPath = o.str("zipPath") ?: "$APK_DIR/$name",
                    sizeBytes = o.long("sizeBytes") ?: 0L,
                    sha256 = o.str("sha256") ?: "",
                    splitName = o.str("splitName")
                )
            }
            return BackupManifest(
                formatVersion = root.fields["formatVersion"].asLongOrNull()?.toInt() ?: CURRENT_FORMAT,
                backupId = root.str("backupId") ?: "",
                packageName = pkg,
                label = root.str("label"),
                versionName = root.str("versionName"),
                versionCode = root.long("versionCode"),
                minSdk = root.fields["minSdk"].asIntOrNull(),
                targetSdk = root.fields["targetSdk"].asIntOrNull(),
                createdAtMs = root.long("createdAtMs") ?: 0L,
                createdBy = root.str("createdBy") ?: "KIMIA APK Installer",
                engine = root.str("engine"),
                userId = root.fields["userId"].asIntOrNull(),
                installerPackage = root.str("installerPackage"),
                permissions = root.strListCompat(),
                files = files
            )
        }

        private fun JObj.strListCompat(): List<String> =
            arr("permissions").mapNotNull { (it as? JStr)?.value }
    }
}

private fun JNumSafe(v: Int) = com.kimia.apkinstaller.core.JNum(v)
private fun JNumSafe(v: Long) = com.kimia.apkinstaller.core.JNum(v)
