package com.kimia.apkinstaller.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.kimia.apkinstaller.KimiaApp
import java.io.File

/**
 * Sharing / saving helpers:
 *  - shareFile: FileProvider URI + ACTION_SEND chooser.
 *  - saveToDownloads: MediaStore Downloads collection (API 29+), no permission.
 *    On API 26–28 falls back to the app exports dir + share sheet.
 */
object ShareUtil {

    fun mimeFor(file: File): String = when (file.extension.lowercase()) {
        "apk", "xapk", "apkm" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        "json" -> "application/json"
        "txt" -> "text/plain"
        "log" -> "text/plain"
        else -> "application/octet-stream"
    }

    fun shareFile(context: Context, file: File, title: String = "Share") {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeFor(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    fun shareFiles(context: Context, files: List<File>, title: String = "Share") {
        if (files.size == 1) {
            shareFile(context, files.first(), title)
            return
        }
        val uris = ArrayList<Uri>()
        for (f in files) {
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/zip"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    /**
     * Copies [file] into the public Downloads/KIMIA folder via MediaStore.
     * Returns the MediaStore uri string, or a file:// path on old APIs.
     */
    fun saveToDownloads(context: Context, file: File, mimeType: String = mimeFor(file)): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KIMIA")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("Cannot open MediaStore output")
            return uri.toString()
        }
        // API 26–28: app-specific external dir (no permission needed there).
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: KimiaApp.require().exportsDir
        dir.mkdirs()
        val dest = File(dir, file.name)
        file.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }
}
