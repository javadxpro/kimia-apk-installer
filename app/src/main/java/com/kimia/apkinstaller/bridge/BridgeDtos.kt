package com.kimia.apkinstaller.bridge

import com.kimia.apkinstaller.apk.CertInfo
import com.kimia.apkinstaller.apk.InspectionReport
import com.kimia.apkinstaller.apk.SignatureInfo
import com.kimia.apkinstaller.apps.InstalledApp
import com.kimia.apkinstaller.backup.BackupSummary
import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.core.jArrOfStrings
import com.kimia.apkinstaller.core.jBool
import com.kimia.apkinstaller.core.jNum
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.jStr
import com.kimia.apkinstaller.files.DownloadEntry
import com.kimia.apkinstaller.files.ImportedFile
import com.kimia.apkinstaller.root.RootManager
import com.kimia.apkinstaller.security.SecurityAnalyzer
import com.kimia.apkinstaller.tools.PackageComparator
import com.kimia.apkinstaller.tools.RepoEntry
import com.kimia.apkinstaller.tools.StorageStats

/** JSON DTO mapping for the bridge protocol. Keep field names in sync with web-src/src/types.ts. */
object BridgeDtos {

    fun importedToJson(item: ImportedFile): JObj = jObj(
        "id" to item.id.jStr(),
        "name" to item.name.jStr(),
        "sizeBytes" to item.sizeBytes.jNum(),
        "modifiedAtMs" to item.modifiedAtMs.jNum()
    )

    fun downloadToJson(entry: DownloadEntry): JObj = jObj(
        "id" to entry.id.jStr(),
        "name" to entry.name.jStr(),
        "sizeBytes" to entry.sizeBytes.jNum(),
        "dateModifiedSec" to entry.dateModifiedSec.jNum()
    )

    fun repoToJson(entry: RepoEntry): JObj = jObj(
        "id" to entry.id.jStr(),
        "name" to entry.name.jStr(),
        "sizeBytes" to entry.sizeBytes.jNum(),
        "kind" to entry.kind.name.jStr(),
        "source" to entry.source.jStr(),
        "modifiedAtMs" to entry.modifiedAtMs.jNum(),
        "packageName" to entry.packageName.jStr(),
        "versionName" to entry.versionName.jStr(),
        "versionCode" to entry.versionCode.jNum(),
        "sha256" to entry.sha256.jStr()
    )

    fun inspectionToJson(r: InspectionReport): JObj = jObj(
        "kind" to r.kind.name.jStr(),
        "packageName" to r.packageName.jStr(),
        "label" to r.label.jStr(),
        "versionName" to r.versionName.jStr(),
        "versionCode" to r.versionCode.jNum(),
        "minSdk" to r.minSdk.jNum(),
        "targetSdk" to r.targetSdk.jNum(),
        "permissions" to jArrOfStrings(r.permissions),
        "signature" to signatureToJson(r.signature),
        "sha256" to r.sha256.jStr(),
        "fileSizeBytes" to r.fileSizeBytes.jNum(),
        "abis" to jArrOfStrings(r.abis.sorted()),
        "splits" to JArr(r.splits.map { s ->
            jObj(
                "fileName" to s.fileName.jStr(),
                "sizeBytes" to s.sizeBytes.jNum(),
                "kind" to s.kind.name.jStr(),
                "splitName" to s.splitName.jStr(),
                "abi" to s.abi.jStr()
            )
        }),
        "debuggable" to r.debuggable.jBool(),
        "allowBackup" to r.allowBackup.jBool(),
        "testOnly" to r.testOnly.jBool(),
        "installerPackage" to r.installerPackage.jStr(),
        "isSystemApp" to r.isSystemApp.jBool(),
        "isInstalled" to r.isInstalled.jBool(),
        "installedVersionCode" to r.installedVersionCode.jNum(),
        "installedVersionName" to r.installedVersionName.jStr(),
        "warnings" to jArrOfStrings(r.warnings)
    )

    fun signatureToJson(sig: SignatureInfo?): JObj = jObj(
        "certificates" to JArr(sig?.certificates.orEmpty().map { certToJson(it) }),
        "hasV1Scheme" to (sig?.hasV1Scheme ?: false).jBool(),
        "hasV2OrLaterScheme" to sig?.hasV2OrLaterScheme.jBool()
    )

    fun certToJson(c: CertInfo): JObj = jObj(
        "subject" to c.subject.jStr(),
        "issuer" to c.issuer.jStr(),
        "serialNumberHex" to c.serialNumberHex.jStr(),
        "sha256Fingerprint" to c.sha256Fingerprint.jStr(),
        "notBeforeMs" to c.notBeforeEpochMs.jNum(),
        "notAfterMs" to c.notAfterEpochMs.jNum(),
        "signatureAlgorithm" to c.signatureAlgorithm.jStr()
    )

    fun appToJson(a: InstalledApp): JObj = jObj(
        "packageName" to a.packageName.jStr(),
        "label" to a.label.jStr(),
        "versionName" to a.versionName.jStr(),
        "versionCode" to a.versionCode.jNum(),
        "minSdk" to a.minSdk.jNum(),
        "targetSdk" to a.targetSdk.jNum(),
        "isSystem" to a.isSystem.jBool(),
        "enabled" to a.enabled.jBool(),
        "installerPackage" to a.installerPackage.jStr(),
        "sizeBytes" to a.sizeBytes.jNum(),
        "firstInstallTimeMs" to a.firstInstallTimeMs.jNum(),
        "lastUpdateTimeMs" to a.lastUpdateTimeMs.jNum(),
        "splitCount" to a.splitCount.jNum()
    )

    fun backupToJson(b: BackupSummary): JObj = jObj(
        "id" to b.id.jStr(),
        "fileName" to b.fileName.jStr(),
        "packageName" to b.packageName.jStr(),
        "label" to b.label.jStr(),
        "versionName" to b.versionName.jStr(),
        "versionCode" to b.versionCode.jNum(),
        "createdAtMs" to b.createdAtMs.jNum(),
        "sizeBytes" to b.sizeBytes.jNum(),
        "fileCount" to b.fileCount.jNum(),
        "totalApkBytes" to b.totalApkBytes.jNum(),
        "manifestValid" to b.manifestValid.jBool()
    )

    fun rootStatusToJson(s: RootManager.Status): JObj = jObj(
        "state" to s.state.name.lowercase().jStr(), // granted | denied | not_rooted
        "suPath" to s.suPath.jStr(),
        "idOutput" to s.idOutput.jStr(),
        "checkedAtMs" to s.checkedAtMs.jNum(),
        "managers" to JArr(s.managers.map { m ->
            jObj(
                "type" to m.type.name.lowercase().jStr(),
                "packageName" to m.packageName.jStr(),
                "versionName" to m.versionName.jStr(),
                "present" to m.present.jBool()
            )
        }),
        "users" to JArr(emptyList())
    )

    fun securityToJson(r: SecurityAnalyzer.Report): JObj {
        val a = r.permissionAssessment
        return jObj(
            "inspection" to inspectionToJson(r.inspection),
            "grade" to a.grade.name.lowercase().jStr(),
            "score" to a.score.jNum(),
            "dangerousPermissions" to JArr(a.dangerous.map { p ->
                jObj("permission" to p.permission.jStr(), "group" to p.group.jStr(), "weight" to p.weight.jNum())
            }),
            "privilegedPermissions" to JArr(a.privileged.map { p ->
                jObj("permission" to p.permission.jStr(), "group" to p.group.jStr(), "weight" to p.weight.jNum())
            }),
            "permissionReasons" to jArrOfStrings(a.reasons),
            "compatibility" to jObj(
                "minSdkOk" to r.compatibility.minSdkOk.jBool(),
                "targetSdk" to r.compatibility.targetSdk.jNum(),
                "abiOk" to r.compatibility.abiOk.jBool(),
                "deviceAbis" to jArrOfStrings(r.compatibility.deviceAbis),
                "packageAbis" to jArrOfStrings(r.compatibility.packageAbis),
                "note" to r.compatibility.note.jStr()
            ),
            "signatureCheck" to jObj(
                "signerFingerprint" to r.signatureCheck.signerFingerprint.jStr(),
                "installedFingerprint" to r.signatureCheck.installedFingerprint.jStr(),
                "matchesInstalled" to r.signatureCheck.matchesInstalled.jBool(),
                "certificateCount" to r.signatureCheck.certificateCount.jNum(),
                "certExpired" to r.signatureCheck.certExpired.jBool()
            ),
            "versionDelta" to r.versionDelta.name.lowercase().jStr(),
            "signatureConflictRisk" to r.signatureConflictRisk.jBool(),
            "downgradeRisk" to r.downgradeRisk.jBool(),
            "malformed" to r.malformed.jBool(),
            "notes" to jArrOfStrings(r.notes)
        )
    }

    fun comparisonToJson(c: PackageComparator.Comparison, aLabel: String?, bLabel: String?): JObj = jObj(
        "aLabel" to aLabel.jStr(),
        "bLabel" to bLabel.jStr(),
        "rows" to JArr(c.rows.map { row ->
            jObj(
                "field" to row.field.jStr(),
                "a" to row.labelA.jStr(),
                "b" to row.labelB.jStr(),
                "same" to row.same.jBool()
            )
        }),
        "samePackage" to c.samePackage.jBool(),
        "versionDelta" to c.versionDelta.name.lowercase().jStr(),
        "signerSame" to c.signerSame.jBool(),
        "permissionsAdded" to jArrOfStrings(c.permissionsAdded),
        "permissionsRemoved" to jArrOfStrings(c.permissionsRemoved),
        "abisAdded" to jArrOfStrings(c.abisAdded),
        "abisRemoved" to jArrOfStrings(c.abisRemoved)
    )

    fun storageToJson(s: StorageStats): JObj = jObj(
        "internalTotalBytes" to s.internalTotalBytes.jNum(),
        "internalFreeBytes" to s.internalFreeBytes.jNum(),
        "internalAvailableBytes" to s.internalAvailableBytes.jNum(),
        "appOwnBytes" to jObj(*s.appOwnBytes.map { (k, v) -> k to v.jNum() }.toTypedArray()),
        "topApps" to JArr(s.topApps.map { t ->
            jObj(
                "packageName" to t.packageName.jStr(),
                "label" to t.label.jStr(),
                "sizeBytes" to t.sizeBytes.jNum(),
                "isSystem" to t.isSystem.jBool()
            )
        })
    )
}

/** Job DTOs (referenced by KimiaApp's queue listener). */
object JobDtos {
    fun jobToJson(job: QueueManager.Job): JObj = jObj(
        "id" to job.id.jStr(),
        "type" to job.type.name.lowercase().jStr(),
        "title" to job.title.jStr(),
        "state" to job.state.name.lowercase().jStr(),
        "progress" to com.kimia.apkinstaller.core.JNum(job.progress.toDouble()),
        "message" to job.message.jStr(),
        "errorCode" to job.errorCode.jStr(),
        "detail" to job.message.jStr(),
        "createdAtMs" to job.createdAtMs.jNum(),
        "startedAtMs" to job.startedAtMs.jNum(),
        "finishedAtMs" to job.finishedAtMs.jNum()
    )
}
