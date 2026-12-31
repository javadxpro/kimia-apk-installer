package com.kimia.apkinstaller.profiles

import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JBool
import com.kimia.apkinstaller.core.JNull
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.asIntOrNull
import com.kimia.apkinstaller.core.asLongOrNull
import com.kimia.apkinstaller.core.bool
import com.kimia.apkinstaller.core.jNum
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.obj
import com.kimia.apkinstaller.core.str
import com.kimia.apkinstaller.core.toJsonString
import java.util.UUID

/** Engine selection for installs. AUTO prefers root when granted, else standard. */
enum class InstallMode { AUTO, ROOT, STANDARD }

/**
 * A named, reusable set of installation options (Installation Profiles tool).
 * Pure model; persistence (profiles.json) lives in the Android layer.
 */
data class InstallProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mode: InstallMode = InstallMode.AUTO,
    val allowDowngrade: Boolean = false,
    /** Root mode only: `pm install -g` (grant all runtime permissions). */
    val grantAllRuntimePermissions: Boolean = false,
    /** Root mode only: `pm install -t` (allow test-only packages). */
    val allowTestOnly: Boolean = false,
    /** Target Android user (root mode); null = current user. */
    val userId: Int? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JObj = jObj(
        "id" to JStr(id),
        "name" to JStr(name),
        "mode" to JStr(mode.name),
        "allowDowngrade" to JBool(allowDowngrade),
        "grantAllRuntimePermissions" to JBool(grantAllRuntimePermissions),
        "allowTestOnly" to JBool(allowTestOnly),
        "userId" to userId.jNum(),
        "createdAtMs" to com.kimia.apkinstaller.core.JNum(createdAtMs)
    )

    companion object {
        fun fromJson(o: JObj): InstallProfile? {
            val name = o.str("name") ?: return null
            return InstallProfile(
                id = o.str("id") ?: UUID.randomUUID().toString(),
                name = name,
                mode = runCatching { InstallMode.valueOf(o.str("mode") ?: "AUTO") }.getOrDefault(InstallMode.AUTO),
                allowDowngrade = o.bool("allowDowngrade"),
                grantAllRuntimePermissions = o.bool("grantAllRuntimePermissions"),
                allowTestOnly = o.bool("allowTestOnly"),
                userId = o.fields["userId"].asIntOrNull(),
                createdAtMs = o.fields["createdAtMs"].asLongOrNull() ?: System.currentTimeMillis()
            )
        }

        fun listToJsonString(profiles: List<InstallProfile>): String =
            JArr(profiles.map { it.toJson() }).toJsonString(pretty = true)

        fun listFromJsonString(text: String): List<InstallProfile> {
            val root = runCatching { JsonParser.parse(text) }.getOrNull() ?: return emptyList()
            val arr = (root as? JArr)?.items ?: return emptyList()
            return arr.mapNotNull { item -> item.obj()?.let { fromJson(it) } }
        }

        fun defaultProfiles(): List<InstallProfile> = listOf(
            InstallProfile(name = "Standard (safe)", mode = InstallMode.STANDARD),
            InstallProfile(name = "Auto", mode = InstallMode.AUTO),
            InstallProfile(
                name = "Root silent",
                mode = InstallMode.ROOT,
                grantAllRuntimePermissions = true
            ),
            InstallProfile(
                name = "Root + downgrade",
                mode = InstallMode.ROOT,
                allowDowngrade = true,
                grantAllRuntimePermissions = true
            )
        )
    }
}
