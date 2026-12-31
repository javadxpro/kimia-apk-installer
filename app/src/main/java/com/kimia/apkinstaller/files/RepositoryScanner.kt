package com.kimia.apkinstaller.files

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.kimia.apkinstaller.tools.RepoEntry

/**
 * Walks a user-picked SAF directory tree looking for package files.
 * Depth- and count-capped so a whole SD card scan stays bounded; hashing is
 * left to the explicit duplicate-scan operation.
 */
object RepositoryScanner {

    private val EXTENSIONS = setOf("apk", "xapk", "apkm")

    data class ScanResult(
        val entries: List<RepoEntry>,
        val truncated: Boolean
    )

    fun scanTree(context: Context, treeUriString: String, maxDepth: Int = 3, maxEntries: Int = 500): ScanResult {
        val treeUri = try { Uri.parse(treeUriString) } catch (_: Exception) { return ScanResult(emptyList(), false) }
        val root = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (_: Exception) {
            null
        } ?: return ScanResult(emptyList(), false)

        val out = mutableListOf<RepoEntry>()
        var truncated = false

        fun walk(dir: DocumentFile, depth: Int) {
            if (truncated) return
            val children = try { dir.listFiles() } catch (_: Exception) { emptyArray() }
            for (child in children) {
                if (truncated) return
                if (child.isDirectory) {
                    if (depth < maxDepth) walk(child, depth + 1)
                } else if (child.isFile) {
                    val name = child.name ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in EXTENSIONS) {
                        out.add(
                            RepoEntry(
                                id = child.uri.toString(),
                                name = name,
                                sizeBytes = child.length().coerceAtLeast(0L),
                                source = "REPOSITORY",
                                modifiedAtMs = child.lastModified().coerceAtLeast(0L)
                            )
                        )
                        if (out.size >= maxEntries) {
                            truncated = true
                            return
                        }
                    }
                }
            }
        }

        walk(root, 0)
        return ScanResult(out.sortedByDescending { it.modifiedAtMs }, truncated)
    }

    /** Entries for files already copied into the imports directory. */
    fun scanImports(imports: ImportManager): List<RepoEntry> =
        imports.list().map { item ->
            RepoEntry(
                id = "import://" + item.id,
                name = item.name,
                sizeBytes = item.sizeBytes,
                source = "IMPORTS",
                modifiedAtMs = item.modifiedAtMs
            )
        }
}
