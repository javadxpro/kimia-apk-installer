package com.kimia.apkinstaller.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One imported package file held in the imports directory. */
data class ImportedFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val file: File
)

/**
 * File intake: copies user-selected / shared / dropped packages into the
 * private imports directory where the install/inspection engines can read
 * them with plain java.io (no storage permissions needed afterwards).
 *
 * Also implements chunked base64 import used by WebView drag-and-drop
 * (WebView DataTransfer gives File objects to JS, not filesystem paths).
 */
class ImportManager(
    private val importsDir: File,
    private val workDir: File
) {
    private val chunkSessions = ConcurrentHashMap<String, ChunkSession>()

    private class ChunkSession(val tmpFile: File, val displayName: String, val expectedSize: Long)

    fun list(): List<ImportedFile> {
        val files = importsDir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: return emptyList()
        return files.map { f ->
            ImportedFile(
                id = f.name, // file name is the id (unique-ified on import)
                name = f.name,
                sizeBytes = f.length(),
                modifiedAtMs = f.lastModified(),
                file = f
            )
        }.sortedByDescending { it.modifiedAtMs }
    }

    fun byId(id: String): ImportedFile? {
        // Guard against path traversal from bridge-supplied ids.
        val safe = File(id).name
        val f = File(importsDir, safe)
        if (!f.isFile || f.parentFile?.canonicalPath != importsDir.canonicalPath) return null
        return ImportedFile(safe, safe, f.length(), f.lastModified(), f)
    }

    fun delete(id: String): Boolean {
        val item = byId(id) ?: return false
        return item.file.delete()
    }

    fun workSubdir(tag: String): File {
        val dir = File(workDir, sanitize(tag) + "-" + UUID.randomUUID().toString().take(8))
        dir.mkdirs()
        return dir
    }

    fun cleanupWorkDir(dir: File?) {
        if (dir == null) return
        try {
            val root = workDir.canonicalPath
            if (dir.canonicalPath.startsWith(root)) dir.deleteRecursively()
        } catch (_: Exception) { }
    }

    /** Copies a content:// (or file://) Uri into imports. Returns the imported file. */
    fun importUri(context: Context, uri: Uri, displayNameOverride: String? = null): ImportedFile {
        val name = displayNameOverride ?: queryDisplayName(context, uri) ?: fallbackName(uri)
        val target = uniqueFile(sanitizeFileName(name))
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out -> input.copyTo(out) }
        } ?: throw IOException("Cannot open $uri")
        return ImportedFile(target.name, target.name, target.length(), target.lastModified(), target)
    }

    fun importStream(displayName: String, input: java.io.InputStream): ImportedFile {
        val target = uniqueFile(sanitizeFileName(displayName))
        target.outputStream().use { out -> input.copyTo(out) }
        return ImportedFile(target.name, target.name, target.length(), target.lastModified(), target)
    }

    // ------------------------------------------------------------------
    // Chunked import (drag & drop from the WebView)
    // ------------------------------------------------------------------

    fun chunkStart(displayName: String, expectedSize: Long): String {
        if (expectedSize > MAX_IMPORT_BYTES) {
            throw IllegalArgumentException("File too large: $expectedSize bytes (max ${MAX_IMPORT_BYTES / (1024 * 1024)} MB)")
        }
        val sessionId = UUID.randomUUID().toString()
        val tmp = File(importsDir, ".chunk-$sessionId.tmp")
        tmp.parentFile?.mkdirs()
        if (!tmp.exists()) tmp.createNewFile()
        chunkSessions[sessionId] = ChunkSession(tmp, sanitizeFileName(displayName), expectedSize)
        return sessionId
    }

    fun chunkAppend(sessionId: String, base64Data: String) {
        val session = chunkSessions[sessionId] ?: throw IllegalArgumentException("Unknown chunk session")
        val bytes = Base64.decode(base64Data, Base64.DEFAULT)
        if (session.tmpFile.length() + bytes.size > MAX_IMPORT_BYTES) {
            throw IllegalArgumentException("Import exceeds size limit")
        }
        session.tmpFile.appendBytes(bytes)
    }

    fun chunkFinish(sessionId: String): ImportedFile {
        val session = chunkSessions.remove(sessionId)
            ?: throw IllegalArgumentException("Unknown chunk session")
        val target = uniqueFile(session.displayName)
        if (!session.tmpFile.renameTo(target)) {
            session.tmpFile.copyTo(target, overwrite = true)
            session.tmpFile.delete()
        }
        return ImportedFile(target.name, target.name, target.length(), target.lastModified(), target)
    }

    fun chunkAbort(sessionId: String) {
        val session = chunkSessions.remove(sessionId) ?: return
        session.tmpFile.delete()
    }

    // ------------------------------------------------------------------

    fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sanitizeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.map { c ->
            if (c.isLetterOrDigit() || c == '.' || c == '-' || c == '_' || c == ' ') c else '_'
        }.joinToString("").trim().trim('.')
        return cleaned.ifEmpty { "package.apk" }
    }

    private fun sanitize(tag: String): String =
        tag.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(40)

    private fun uniqueFile(name: String): File {
        importsDir.mkdirs()
        var candidate = File(importsDir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (candidate.exists()) {
            candidate = File(importsDir, "$stem ($i)$ext")
            i++
        }
        return candidate
    }

    private fun fallbackName(uri: Uri): String {
        val last = uri.lastPathSegment ?: "package.apk"
        return if (last.contains('.')) last else "$last.apk"
    }

    companion object {
        const val MAX_IMPORT_BYTES = 2L * 1024 * 1024 * 1024 // 2 GiB hard cap
    }
}

/** Cheap stable fingerprint of a file list, handy for cache keys. */
fun filesFingerprint(files: List<File>): String {
    val md = MessageDigest.getInstance("SHA-256")
    for (f in files.sortedBy { it.name }) {
        md.update(f.name.toByteArray(Charsets.UTF_8))
        md.update(f.length().toString().toByteArray(Charsets.UTF_8))
        md.update(f.lastModified().toString().toByteArray(Charsets.UTF_8))
    }
    return md.digest().joinToString("") { "%02x".format(it) }.take(16)
}
