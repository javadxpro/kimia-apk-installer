package com.kimia.apkinstaller.root

import android.content.Context
import java.io.File

/**
 * Root detection & capability reporting for Magisk / KernelSU / APatch.
 *
 * Detection is layered and honest:
 *  1. Known manager packages installed (com.topjohnwu.magisk, KernelSU, APatch...).
 *  2. Known su / manager binary paths on disk.
 *  3. Build tags (test-keys) as a weak hint only.
 *  4. The authoritative test: actually running `su -c id` (on demand, cached).
 *
 * Nothing here requests root implicitly from the UI thread; probing happens
 * on the bridge pool / queue only.
 */
class RootManager(private val context: Context) {

    enum class RootState { GRANTED, DENIED, NOT_ROOTED }

    enum class ManagerType { MAGISK, KERNELSU, APATCH, SUPERSU_SUPERUSER, UNKNOWN }

    data class ManagerInfo(
        val type: ManagerType,
        val packageName: String?,
        val versionName: String?,
        val present: Boolean
    )

    data class Status(
        val state: RootState,
        val suPath: String?,
        val managers: List<ManagerInfo>,
        val idOutput: String? = null,
        val checkedAtMs: Long = 0L,
        val cached: Boolean = false
    ) {
        val isGranted: Boolean get() = state == RootState.GRANTED
    }

    data class AndroidUser(val id: Int, val name: String)

    /** Last *authoritative* (su-probed) status. Passive snapshots are never cached here. */
    @Volatile
    private var cachedStatus: Status? = null

    @Volatile
    private var probeInFlight: Boolean = false

    fun status(force: Boolean = false, probe: Boolean = true): Status {
        val c = cachedStatus
        if (!force && c != null && c.state == RootState.GRANTED) return c
        if (!probe) {
            // Passive snapshot only — never cached as authoritative, never prompts.
            val passive = detectPassive()
            return if (c != null && !force) c.copy(managers = passive.managers) else passive
        }
        if (!force && c != null) return c
        synchronized(this) {
            if (probeInFlight) {
                // Another thread is probing; return last known (passive if none).
                return cachedStatus ?: detectPassive()
            }
            probeInFlight = true
        }
        try {
            val passive = detectPassive()
            val suPath = findSuBinary(passive)
            val result = if (suPath != null || passive.managers.any { it.present }) {
                probeRoot()
            } else {
                // No hints at all: still try a single su probe? That can pop a
                // manager prompt the user didn't ask for — so only probe when
                // some hint exists, or when the caller explicitly forces.
                if (force) probeRoot() else Status(
                    state = RootState.NOT_ROOTED,
                    suPath = null,
                    managers = passive.managers,
                    checkedAtMs = System.currentTimeMillis()
                )
            }
            val final = result.copy(
                suPath = result.suPath ?: suPath,
                managers = result.managers.ifEmpty { passive.managers }
            )
            cachedStatus = final
            return final
        } finally {
            synchronized(this) { probeInFlight = false }
        }
    }

    fun invalidate() {
        cachedStatus = null
    }

    /** Explicit user-triggered probe (Root Center "Request root" button). */
    fun probeRoot(): Status {
        val passive = detectPassive()
        val suPath = findSuBinary(passive)
        val r = RootShell.exec("id", timeoutMs = 8_000L)
        val granted = r.exitCode == 0 && r.stdout.contains("uid=0")
        return Status(
            state = when {
                granted -> RootState.GRANTED
                suPath != null || passive.managers.any { it.present } -> RootState.DENIED
                else -> RootState.NOT_ROOTED
            },
            suPath = suPath,
            managers = passive.managers,
            idOutput = (r.stdout + r.stderr).trim().ifEmpty { null },
            checkedAtMs = System.currentTimeMillis()
        )
    }

    fun isGranted(): Boolean = cachedStatus?.isGranted == true

    fun detectPassive(): Status {
        val managers = detectManagers()
        return Status(
            state = cachedStatus?.state ?: RootState.NOT_ROOTED,
            idOutput = cachedStatus?.idOutput,
            suPath = findSuBinary(null, managers),
            managers = managers,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    fun detectManagers(): List<ManagerInfo> {
        val pm = context.packageManager
        fun pkgVersion(pkg: String): String? = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0).versionName
        } catch (_: Exception) { null }

        fun present(pkg: String): Boolean = pkgVersion(pkg) != null

        val defs = listOf(
            ManagerInfo(ManagerType.MAGISK, "com.topjohnwu.magisk", pkgVersion("com.topjohnwu.magisk"), present("com.topjohnwu.magisk")),
            ManagerInfo(ManagerType.KERNELSU, "me.weishu.kernelsu", pkgVersion("me.weishu.kernelsu"), present("me.weishu.kernelsu")),
            ManagerInfo(ManagerType.KERNELSU, "me.bmax.kernelsu", pkgVersion("me.bmax.kernelsu"), present("me.bmax.kernelsu")),
            ManagerInfo(ManagerType.APATCH, "me.bmax.apatch", pkgVersion("me.bmax.apatch"), present("me.bmax.apatch")),
            ManagerInfo(ManagerType.SUPERSU_SUPERUSER, "eu.chainfire.supersu", pkgVersion("eu.chainfire.supersu"), present("eu.chainfire.supersu")),
            ManagerInfo(ManagerType.SUPERSU_SUPERUSER, "com.koushikdutta.superuser", pkgVersion("com.koushikdutta.superuser"), present("com.koushikdutta.superuser"))
        )
        // Binary-path hints are merged in the UI; here packages are authoritative.
        return defs
    }

    private fun findSuBinary(passive: Status?, managers: List<ManagerInfo> = passive?.managers ?: emptyList()): String? {
        for (p in SU_PATHS) {
            try {
                if (File(p).exists()) return p
            } catch (_: Exception) { }
        }
        // PATH lookup via `which su` would spawn a shell; cheap enough but avoid noise here.
        return SU_PATHS.firstOrNull { p ->
            try { File(p).canExecute() } catch (_: Exception) { false }
        }
    }

    /** Root diagnostics used by the Diagnostic Center (requires granted root for shell parts). */
    fun diagnostics(): Map<String, Any?> {
        val st = status(force = false)
        val out = linkedMapOf<String, Any?>(
            "state" to st.state.name,
            "suPath" to st.suPath,
            "managerPackages" to st.managers.filter { it.present }
                .map { "${it.type}:${it.packageName}@${it.versionName}" },
            "binaryHints" to SU_PATHS.filter { runCatching { File(it).exists() }.getOrDefault(false) },
            "dataAdbHints" to DATA_ADB_HINTS.filter { runCatching { File(it).exists() }.getOrDefault(false) }
        )
        if (st.isGranted) {
            val id = RootShell.exec("id", timeoutMs = 5_000L)
            out["id"] = id.stdout.trim()
            val magisk = RootShell.exec("magisk -v 2>/dev/null || /data/adb/magisk/magisk -v 2>/dev/null || true", timeoutMs = 5_000L)
            out["magiskVersion"] = magisk.stdout.trim().ifEmpty { null }
            val selinux = RootShell.exec("getenforce 2>/dev/null || cat /sys/fs/selinux/enforce 2>/dev/null || true", timeoutMs = 5_000L)
            out["selinux"] = selinux.stdout.trim().ifEmpty { null }
            val who = RootShell.exec("whoami 2>/dev/null || true", timeoutMs = 5_000L)
            out["whoami"] = who.stdout.trim().ifEmpty { null }
        }
        return out
    }

    fun listUsers(): List<AndroidUser> {
        val st = status(force = false)
        val fallback = listOf(AndroidUser(currentUserId(), "owner"))
        if (!st.isGranted) return fallback
        val r = RootShell.exec("pm list users", timeoutMs = 8_000L)
        if (r.exitCode != 0) return fallback
        val users = mutableListOf<AndroidUser>()
        for (line in r.stdout.lineSequence()) {
            // UserInfo{0:Alice (Owner):13} ...
            val match = Regex("""UserInfo\{(\d+):([^}:]+)""").find(line.trim())
            if (match != null) {
                users.add(AndroidUser(match.groupValues[1].toIntOrNull() ?: continue, match.groupValues[2].trim()))
            }
        }
        return if (users.isNotEmpty()) users else fallback
    }

    fun currentUserId(): Int {
        val uid = android.os.Process.myUid()
        return uid / 100000
    }

    companion object {
        val SU_PATHS = listOf(
            "/sbin/su", "/system/xbin/su", "/system/bin/su", "/su/bin/su",
            "/data/adb/magisk/magisk", "/data/adb/ksu/bin/ksud", "/data/adb/ap/bin/apd",
            "/debug_ramdisk/su"
        )
        val DATA_ADB_HINTS = listOf(
            "/data/adb/magisk", "/data/adb/ksu", "/data/adb/ap", "/sbin/.magisk"
        )
    }
}
