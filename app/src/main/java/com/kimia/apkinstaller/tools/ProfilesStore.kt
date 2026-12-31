package com.kimia.apkinstaller.tools

import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.profiles.InstallProfile
import java.io.File

/** profiles.json persistence for Installation Profiles. */
class ProfilesStore {

    private val file: File get() = File(KimiaApp.require().filesDir, "profiles.json")

    @Synchronized
    fun list(): List<InstallProfile> {
        val f = file
        if (!f.isFile) {
            val defaults = InstallProfile.defaultProfiles()
            saveAll(defaults)
            return defaults
        }
        val parsed = try {
            InstallProfile.listFromJsonString(f.readText())
        } catch (_: Exception) {
            emptyList()
        }
        return if (parsed.isEmpty()) InstallProfile.defaultProfiles() else parsed
    }

    @Synchronized
    fun save(profile: InstallProfile): List<InstallProfile> {
        val all = list().toMutableList()
        val idx = all.indexOfFirst { it.id == profile.id }
        if (idx >= 0) all[idx] = profile else all.add(profile)
        saveAll(all)
        return all
    }

    @Synchronized
    fun delete(id: String): List<InstallProfile> {
        val all = list().filter { it.id != id }
        saveAll(all)
        return all
    }

    @Synchronized
    private fun saveAll(profiles: List<InstallProfile>) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(InstallProfile.listToJsonString(profiles))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Profile persistence failures surface as empty defaults next read.
        }
    }
}
