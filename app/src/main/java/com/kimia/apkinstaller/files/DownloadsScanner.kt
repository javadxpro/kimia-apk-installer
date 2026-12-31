package com.kimia.apkinstaller.files

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/** One APK-like entry discovered in shared Downloads via MediaStore. */
data class DownloadEntry(
    val id: String, // MediaStore _id as string
    val name: String,
    val sizeBytes: Long,
    val dateModifiedSec: Long
)

/**
 * Lists package files the user already downloaded (MediaStore "external"
 * collection). On modern Android scoped storage restricts visibility of
 * other apps' files; when nothing is visible the caller falls back to the
 * SAF picker (which always works). Copying happens through ImportManager.
 */
object DownloadsScanner {

    private val EXTENSIONS = listOf("apk", "xapk", "apkm")

    fun list(context: Context, limit: Int = 200): List<DownloadEntry> {
        val out = mutableListOf<DownloadEntry>()
        val collection: Uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        // DISPLAY_NAME LIKE patterns per extension; OR-ed.
        val selection = EXTENSIONS.joinToString(" OR ") { "LOWER(" + MediaStore.Files.FileColumns.DISPLAY_NAME + ") LIKE ?" }
        val args = EXTENSIONS.map { "%.$it" }.toTypedArray()
        try {
            context.contentResolver.query(
                collection, projection, selection, args,
                MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                while (cursor.moveToNext() && out.size < limit) {
                    out.add(
                        DownloadEntry(
                            id = cursor.getLong(idIdx).toString(),
                            name = cursor.getString(nameIdx) ?: continue,
                            sizeBytes = cursor.getLong(sizeIdx),
                            dateModifiedSec = cursor.getLong(dateIdx)
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // No read access on this Android version — UI explains the SAF fallback.
        } catch (_: Exception) {
        }
        return out
    }

    fun uriFor(context: Context, id: String): Uri? {
        val numeric = id.toLongOrNull() ?: return null
        val collection = MediaStore.Files.getContentUri("external")
        return Uri.withAppendedPath(collection, numeric.toString())
    }

    /** True when the legacy read permission is both declared and needed (API <= 32). */
    fun legacyPermissionRequired(): Boolean = Build.VERSION.SDK_INT <= 32

    fun downloadsDirHint(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
}
