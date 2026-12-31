package com.kimia.apkinstaller.install

import com.kimia.apkinstaller.core.QueueManager
import com.kimia.apkinstaller.profiles.InstallMode
import java.io.File

/** Options shared by both engines (mirrors an InstallProfile). */
data class InstallOptions(
    val mode: InstallMode = InstallMode.AUTO,
    val allowDowngrade: Boolean = false,
    /** Root only — standard sessions cannot silently grant runtime permissions. */
    val grantAllRuntimePermissions: Boolean = false,
    /** Root only (`pm install -t`). Standard mode relies on the system UI. */
    val allowTestOnly: Boolean = false,
    val userId: Int? = null,
    val installerPackageName: String? = null
)

sealed interface InstallOutcome {
    data class Success(val message: String = "Installed") : InstallOutcome
    data class Failure(val code: String, val message: String) : InstallOutcome
}

/**
 * One package (base + its splits) installed atomically by an engine.
 * Implementations must honour [JobControl.isCancelled] cooperatively and
 * register heavyweight cleanup via [JobControl.onCancel] where applicable.
 */
interface InstallEngine {
    val id: String // "standard" | "root"
    fun installGroup(
        files: List<File>,
        packageName: String?,
        options: InstallOptions,
        control: QueueManager.JobControl
    ): InstallOutcome
}
