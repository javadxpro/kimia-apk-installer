package com.kimia.apkinstaller.tools

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import android.webkit.WebView
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.apk.longVersionCodeCompat
import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.jArrOfStrings
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.jStr

/**
 * Diagnostic Center: one honest snapshot of device/app/root/storage facts.
 * Used for support exports — contains no personal file content.
 */
class Diagnostics(private val context: Context) {

    fun collect(): JObj {
        val app = KimiaApp.require()
        val root = app.rootManager.status(force = false)
        val rootDiag = try {
            if (root.isGranted) app.rootManager.diagnostics() else emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val stat = StatFs(context.filesDir.absolutePath)
        val selinux = readSelinuxEnforce()

        val users = try { app.rootManager.listUsers() } catch (_: Exception) { emptyList() }

        return jObj(
            "generatedAtMs" to com.kimia.apkinstaller.core.JNum(System.currentTimeMillis()),
            "app" to jObj(
                "packageName" to JStr(context.packageName),
                "versionName" to (try {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                } catch (_: Exception) { null }).jStr(),
                "versionCode" to (try {
                    context.packageManager.getPackageInfo(context.packageName, 0).longVersionCodeCompat()
                } catch (_: Exception) { null } ?: 0L).let { com.kimia.apkinstaller.core.JNum(it) }
            ),
            "device" to jObj(
                "manufacturer" to Build.MANUFACTURER.jStr(),
                "brand" to Build.BRAND.jStr(),
                "model" to Build.MODEL.jStr(),
                "device" to Build.DEVICE.jStr(),
                "product" to Build.PRODUCT.jStr(),
                "hardware" to Build.HARDWARE.jStr(),
                "buildId" to Build.DISPLAY.jStr(),
                "buildTags" to Build.TAGS.jStr(),
                "fingerprint" to Build.FINGERPRINT.jStr(),
                "androidRelease" to Build.VERSION.RELEASE.jStr(),
                "sdkInt" to com.kimia.apkinstaller.core.JNum(Build.VERSION.SDK_INT),
                "securityPatch" to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else null).jStr(),
                "supportedAbis" to jArrOfStrings(Build.SUPPORTED_ABIS.toList()),
                "primaryAbi" to (Build.SUPPORTED_ABIS.firstOrNull() ?: "").jStr()
            ),
            "webView" to jObj(
                "version" to webViewVersion().jStr(),
                "currentPackage" to currentWebViewPackage().jStr()
            ),
            "memory" to jObj(
                "totalBytes" to com.kimia.apkinstaller.core.JNum(memoryInfo.totalMem),
                "availableBytes" to com.kimia.apkinstaller.core.JNum(memoryInfo.availMem),
                "lowMemory" to com.kimia.apkinstaller.core.JBool(memoryInfo.lowMemory)
            ),
            "storage" to jObj(
                "internalTotalBytes" to com.kimia.apkinstaller.core.JNum(stat.totalBytes),
                "internalAvailableBytes" to com.kimia.apkinstaller.core.JNum(stat.availableBytes)
            ),
            "selinuxEnforce" to selinux.jStr(),
            "root" to jObj(
                "state" to root.state.name.jStr(),
                "suPath" to root.suPath.jStr(),
                "managers" to JArr(root.managers.map { m ->
                    jObj(
                        "type" to m.type.name.jStr(),
                        "packageName" to m.packageName.jStr(),
                        "versionName" to m.versionName.jStr(),
                        "present" to com.kimia.apkinstaller.core.JBool(m.present)
                    )
                }),
                "diagnostics" to jObj(
                    *rootDiag.map { (k, v) -> k to (v?.toString().jStr()) }.toTypedArray()
                )
            ),
            "users" to JArr(users.map { u ->
                jObj(
                    "id" to com.kimia.apkinstaller.core.JNum(u.id),
                    "name" to u.name.jStr()
                )
            }),
            "queue" to JArr(app.queue.snapshot().map { job ->
                jObj(
                    "id" to job.id.jStr(),
                    "type" to job.type.name.jStr(),
                    "title" to job.title.jStr(),
                    "state" to job.state.name.jStr()
                )
            })
        )
    }

    fun webViewVersion(): String? = try {
        val pkg = WebView.getCurrentWebViewPackage()
        pkg?.versionName
    } catch (_: Exception) {
        null
    }

    private fun currentWebViewPackage(): String? = try {
        WebView.getCurrentWebViewPackage()?.packageName
    } catch (_: Exception) {
        null
    }

    private fun readSelinuxEnforce(): String? = try {
        val f = java.io.File("/sys/fs/selinux/enforce")
        if (f.canRead()) f.readText().trim().ifEmpty { null } else null
    } catch (_: Exception) {
        null
    }
}
