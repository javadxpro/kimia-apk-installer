package com.kimia.apkinstaller.core

import android.content.Context
import android.content.SharedPreferences

/** UI/engine preferences persisted in SharedPreferences (never synced anywhere). */
data class Settings(
    /** "system" | "dark" | "light" */
    val theme: String = "system",
    /** "system" | "fa" | "en" */
    val language: String = "system",
    /** "auto" | "root" | "standard" */
    val engineMode: String = "auto",
    /** Show the analysis/confirmation sheet before installing. */
    val confirmBeforeInstall: Boolean = true,
    /** Default for the allow-downgrade option in the installer. */
    val allowDowngradeDefault: Boolean = false,
    /** Default for root -g (grant all runtime permissions). */
    val grantAllDefault: Boolean = false,
    val keepHistory: Boolean = true,
    /** SAF tree URI of the user-picked repository directory, if any. */
    val repositoryTreeUri: String? = null,
    val lastUserId: Int? = null
) {
    fun toJson(): JObj = jObj(
        "theme" to theme.jStr(),
        "language" to language.jStr(),
        "engineMode" to engineMode.jStr(),
        "confirmBeforeInstall" to confirmBeforeInstall.jBool(),
        "allowDowngradeDefault" to allowDowngradeDefault.jBool(),
        "grantAllDefault" to grantAllDefault.jBool(),
        "keepHistory" to keepHistory.jBool(),
        "repositoryTreeUri" to repositoryTreeUri.jStr(),
        "lastUserId" to lastUserId.jNum()
    )
}

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("kimia_settings", Context.MODE_PRIVATE)

    @Synchronized
    fun get(): Settings = Settings(
        theme = sp.getString("theme", "system") ?: "system",
        language = sp.getString("language", "system") ?: "system",
        engineMode = sp.getString("engineMode", "auto") ?: "auto",
        confirmBeforeInstall = sp.getBoolean("confirmBeforeInstall", true),
        allowDowngradeDefault = sp.getBoolean("allowDowngradeDefault", false),
        grantAllDefault = sp.getBoolean("grantAllDefault", false),
        keepHistory = sp.getBoolean("keepHistory", true),
        repositoryTreeUri = sp.getString("repositoryTreeUri", null),
        lastUserId = if (sp.contains("lastUserId")) sp.getInt("lastUserId", 0) else null
    )

    /** Applies a partial patch (only keys present in [patch] change). */
    @Synchronized
    fun patch(patch: JObj): Settings {
        val cur = get()
        val next = Settings(
            theme = patch.str("theme") ?: cur.theme,
            language = patch.str("language") ?: cur.language,
            engineMode = patch.str("engineMode") ?: cur.engineMode,
            confirmBeforeInstall = if ("confirmBeforeInstall" in patch.fields) patch.bool("confirmBeforeInstall") else cur.confirmBeforeInstall,
            allowDowngradeDefault = if ("allowDowngradeDefault" in patch.fields) patch.bool("allowDowngradeDefault") else cur.allowDowngradeDefault,
            grantAllDefault = if ("grantAllDefault" in patch.fields) patch.bool("grantAllDefault") else cur.grantAllDefault,
            keepHistory = if ("keepHistory" in patch.fields) patch.bool("keepHistory") else cur.keepHistory,
            repositoryTreeUri = if ("repositoryTreeUri" in patch.fields) patch.str("repositoryTreeUri") else cur.repositoryTreeUri,
            lastUserId = if ("lastUserId" in patch.fields) patch.fields["lastUserId"].asIntOrNull() else cur.lastUserId
        )
        save(next)
        return next
    }

    @Synchronized
    fun save(s: Settings) {
        val e = sp.edit()
        e.putString("theme", s.theme)
        e.putString("language", s.language)
        e.putString("engineMode", s.engineMode)
        e.putBoolean("confirmBeforeInstall", s.confirmBeforeInstall)
        e.putBoolean("allowDowngradeDefault", s.allowDowngradeDefault)
        e.putBoolean("grantAllDefault", s.grantAllDefault)
        e.putBoolean("keepHistory", s.keepHistory)
        if (s.repositoryTreeUri == null) e.remove("repositoryTreeUri") else e.putString("repositoryTreeUri", s.repositoryTreeUri)
        if (s.lastUserId == null) e.remove("lastUserId") else e.putInt("lastUserId", s.lastUserId)
        e.apply()
    }
}
