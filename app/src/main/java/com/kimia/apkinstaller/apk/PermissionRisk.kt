package com.kimia.apkinstaller.apk

/**
 * Permission risk cataloguing (pure data + scoring).
 *
 * Important honesty note: this is a *permission-risk* assessment only.
 * It is NOT malware/antivirus detection — the app never claims otherwise
 * (see Security Center UI copy and docs/SECURITY.md).
 */
object PermissionRisk {

    enum class Level { NORMAL, DANGEROUS, SIGNATURE, PRIVILEGED }

    data class PermissionInfo(
        val permission: String,
        val level: Level,
        val group: String? = null,
        /** Relative weight used by the risk score (0..3). */
        val weight: Int = 1
    )

    enum class Grade { LOW, MEDIUM, HIGH, CRITICAL }

    data class Assessment(
        val grade: Grade,
        val score: Int,
        val dangerous: List<PermissionInfo>,
        val privileged: List<PermissionInfo>,
        /** Human-readable (English) reasons; UI maps the permission names itself. */
        val reasons: List<String>
    )

    private const val P = "android.permission."

    /**
     * Curated catalogue. Unknown permissions are treated as NORMAL (weight 0):
     * Android only reports permissions the app actually declared in its manifest.
     */
    val CATALOG: Map<String, PermissionInfo> = listOf(
        // Location / identity / communication — high sensitivity
        PermissionInfo(P + "ACCESS_FINE_LOCATION", Level.DANGEROUS, "LOCATION", 3),
        PermissionInfo(P + "ACCESS_COARSE_LOCATION", Level.DANGEROUS, "LOCATION", 2),
        PermissionInfo(P + "ACCESS_BACKGROUND_LOCATION", Level.DANGEROUS, "LOCATION", 3),
        PermissionInfo(P + "READ_SMS", Level.DANGEROUS, "SMS", 3),
        PermissionInfo(P + "RECEIVE_SMS", Level.DANGEROUS, "SMS", 3),
        PermissionInfo(P + "SEND_SMS", Level.DANGEROUS, "SMS", 3),
        PermissionInfo(P + "RECEIVE_MMS", Level.DANGEROUS, "SMS", 2),
        PermissionInfo(P + "RECEIVE_WAP_PUSH", Level.DANGEROUS, "SMS", 2),
        PermissionInfo(P + "READ_CONTACTS", Level.DANGEROUS, "CONTACTS", 2),
        PermissionInfo(P + "WRITE_CONTACTS", Level.DANGEROUS, "CONTACTS", 2),
        PermissionInfo(P + "GET_ACCOUNTS", Level.DANGEROUS, "CONTACTS", 1),
        PermissionInfo(P + "CALL_PHONE", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "READ_PHONE_STATE", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "READ_PHONE_NUMBERS", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "USE_SIP", Level.DANGEROUS, "PHONE", 1),
        PermissionInfo(P + "ANSWER_PHONE_CALLS", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "RECORD_AUDIO", Level.DANGEROUS, "MICROPHONE", 3),
        PermissionInfo(P + "CAMERA", Level.DANGEROUS, "CAMERA", 3),
        PermissionInfo(P + "BODY_SENSORS", Level.DANGEROUS, "BODY_SENSORS", 2),
        PermissionInfo(P + "ACTIVITY_RECOGNITION", Level.DANGEROUS, "ACTIVITY", 1),
        // Storage / media
        PermissionInfo(P + "READ_EXTERNAL_STORAGE", Level.DANGEROUS, "STORAGE", 2),
        PermissionInfo(P + "WRITE_EXTERNAL_STORAGE", Level.DANGEROUS, "STORAGE", 2),
        PermissionInfo(P + "READ_MEDIA_IMAGES", Level.DANGEROUS, "STORAGE", 1),
        PermissionInfo(P + "READ_MEDIA_VIDEO", Level.DANGEROUS, "STORAGE", 1),
        PermissionInfo(P + "READ_MEDIA_AUDIO", Level.DANGEROUS, "STORAGE", 1),
        PermissionInfo(P + "READ_MEDIA_VISUAL_USER_SELECTED", Level.DANGEROUS, "STORAGE", 1),
        PermissionInfo(P + "MANAGE_EXTERNAL_STORAGE", Level.PRIVILEGED, "STORAGE", 3),
        // Calendar / health / other runtime groups
        PermissionInfo(P + "READ_CALENDAR", Level.DANGEROUS, "CALENDAR", 1),
        PermissionInfo(P + "WRITE_CALENDAR", Level.DANGEROUS, "CALENDAR", 1),
        PermissionInfo(P + "BLUETOOTH_CONNECT", Level.DANGEROUS, "NEARBY", 1),
        PermissionInfo(P + "BLUETOOTH_SCAN", Level.DANGEROUS, "NEARBY", 1),
        PermissionInfo(P + "NEARBY_WIFI_DEVICES", Level.DANGEROUS, "NEARBY", 1),
        PermissionInfo(P + "ACCESS_NOTIFICATION_POLICY", Level.NORMAL, null, 0),
        PermissionInfo(P + "POST_NOTIFICATIONS", Level.DANGEROUS, "NOTIFICATIONS", 0),
        // Sensitive normal / privileged capabilities
        PermissionInfo(P + "SYSTEM_ALERT_WINDOW", Level.PRIVILEGED, "OVERLAY", 3),
        PermissionInfo(P + "REQUEST_INSTALL_PACKAGES", Level.PRIVILEGED, "INSTALL", 3),
        PermissionInfo(P + "INSTALL_PACKAGES", Level.SIGNATURE, "INSTALL", 3),
        PermissionInfo(P + "DELETE_PACKAGES", Level.SIGNATURE, "INSTALL", 3),
        PermissionInfo(P + "CLEAR_APP_CACHE", Level.SIGNATURE, "INSTALL", 2),
        PermissionInfo(P + "READ_PRIVILEGED_PHONE_STATE", Level.SIGNATURE, "PHONE", 3),
        PermissionInfo(P + "WRITE_SETTINGS", Level.PRIVILEGED, "SETTINGS", 2),
        PermissionInfo(P + "MANAGE_OWN_CALLS", Level.NORMAL, null, 0),
        PermissionInfo(P + "BIND_DEVICE_ADMIN", Level.SIGNATURE, "ADMIN", 3),
        PermissionInfo(P + "DEVICE_POWER", Level.SIGNATURE, null, 3),
        PermissionInfo(P + "REBOOT", Level.SIGNATURE, null, 3),
        PermissionInfo(P + "QUERY_ALL_PACKAGES", Level.PRIVILEGED, "PRIVACY", 2),
        PermissionInfo(P + "PACKAGE_USAGE_STATS", Level.PRIVILEGED, "PRIVACY", 1),
        PermissionInfo(P + "ACCESS_SURFACE_FLINGER", Level.SIGNATURE, null, 2),
        PermissionInfo(P + "READ_VOICEMAIL", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "WRITE_VOICEMAIL", Level.DANGEROUS, "PHONE", 2),
        PermissionInfo(P + "USE_FULL_SCREEN_INTENT", Level.NORMAL, null, 1),
        PermissionInfo(P + "SCHEDULE_EXACT_ALARM", Level.NORMAL, null, 1),
        PermissionInfo(P + "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", Level.NORMAL, null, 1),
        PermissionInfo(P + "VIBRATE", Level.NORMAL, null, 0),
        PermissionInfo(P + "WAKE_LOCK", Level.NORMAL, null, 0),
        PermissionInfo(P + "INTERNET", Level.NORMAL, null, 0),
        PermissionInfo(P + "ACCESS_NETWORK_STATE", Level.NORMAL, null, 0),
        PermissionInfo(P + "ACCESS_WIFI_STATE", Level.NORMAL, null, 0),
        PermissionInfo(P + "FOREGROUND_SERVICE", Level.NORMAL, null, 0),
        PermissionInfo(P + "RECEIVE_BOOT_COMPLETED", Level.NORMAL, null, 0),
        PermissionInfo(P + "NFC", Level.NORMAL, null, 0),
        PermissionInfo(P + "FLASHLIGHT", Level.NORMAL, null, 0),
        PermissionInfo(P + "MODIFY_AUDIO_SETTINGS", Level.NORMAL, null, 0),
        PermissionInfo("com.android.launcher.permission.INSTALL_SHORTCUT", Level.NORMAL, null, 0)
    ).associateBy { it.permission }

    fun describe(permission: String): PermissionInfo =
        CATALOG[permission] ?: PermissionInfo(permission, Level.NORMAL, null, 0)

    fun assess(permissions: List<String>): Assessment {
        val infos = permissions.distinct().map { describe(it) }
        val dangerous = infos.filter { it.level == Level.DANGEROUS }
        val privileged = infos.filter { it.level == Level.PRIVILEGED || it.level == Level.SIGNATURE }
        val score = infos.sumOf { it.weight }
        val grade = when {
            privileged.any { it.weight >= 3 } && score >= 9 -> Grade.CRITICAL
            score >= 9 -> Grade.HIGH
            score >= 4 -> Grade.MEDIUM
            else -> Grade.LOW
        }
        val reasons = mutableListOf<String>()
        if (dangerous.isNotEmpty()) reasons.add("${dangerous.size} dangerous runtime permission(s)")
        if (privileged.isNotEmpty()) reasons.add("${privileged.size} privileged/signature permission(s)")
        if (infos.any { it.permission == P + "MANAGE_EXTERNAL_STORAGE" }) {
            reasons.add("Requests all-files access (MANAGE_EXTERNAL_STORAGE)")
        }
        if (infos.any { it.permission == P + "REQUEST_INSTALL_PACKAGES" }) {
            reasons.add("Can request installation of other packages")
        }
        if (infos.any { it.permission == P + "SYSTEM_ALERT_WINDOW" }) {
            reasons.add("Can draw overlays over other apps")
        }
        if (infos.any { it.permission == P + "BIND_DEVICE_ADMIN" }) {
            reasons.add("Device-admin capable")
        }
        return Assessment(grade, score, dangerous, privileged, reasons)
    }

    /** Official protection-level groups are approximated from the permission name. */
    fun isDangerous(permission: String): Boolean = describe(permission).level == Level.DANGEROUS
}
