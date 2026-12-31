package com.kimia.apkinstaller.core

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Append-only operation history persisted as JSONL (one JSON object per line)
 * in internal storage. Capped in size; oldest entries are dropped first.
 * Pure file format is defined by [HistoryEntry.toJson].
 */
data class HistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    /** install | uninstall | backup | restore | extract | verify | analyze | scan | system */
    val type: String,
    val title: String,
    val target: String? = null,
    /** success | failed | cancelled | info */
    val status: String = "info",
    val detail: String? = null,
    /** root | standard | auto */
    val engine: String? = null
) {
    fun toJson(): JObj = jObj(
        "id" to id.jStr(),
        "timestampMs" to timestampMs.jNum(),
        "type" to type.jStr(),
        "title" to title.jStr(),
        "target" to target.jStr(),
        "status" to status.jStr(),
        "detail" to detail.jStr(),
        "engine" to engine.jStr()
    )

    companion object {
        fun fromJson(o: JObj): HistoryEntry? {
            val type = o.str("type") ?: return null
            return HistoryEntry(
                id = o.str("id") ?: UUID.randomUUID().toString(),
                timestampMs = o.long("timestampMs") ?: 0L,
                type = type,
                title = o.str("title") ?: type,
                target = o.str("target"),
                status = o.str("status") ?: "info",
                detail = o.str("detail"),
                engine = o.str("engine")
            )
        }
    }
}

class HistoryStore(private val file: File, private val maxEntries: Int = 1000) {
    private val lock = Any()
    private val seq = AtomicLong(0)

    fun append(entry: HistoryEntry) {
        synchronized(lock) {
            try {
                file.parentFile?.mkdirs()
                file.appendText(entry.toJson().toJsonString() + "\n")
                trimIfNeeded()
            } catch (_: Exception) {
                // History must never break an operation.
            }
        }
    }

    fun record(
        type: String, title: String, target: String? = null,
        status: String = "info", detail: String? = null, engine: String? = null
    ) {
        append(HistoryEntry(type = type, title = title, target = target, status = status, detail = detail, engine = engine))
    }

    fun read(limit: Int = 200, typeFilter: String? = null): List<HistoryEntry> {
        synchronized(lock) {
            if (!file.isFile) return emptyList()
            val lines = try { file.readLines() } catch (_: Exception) { return emptyList() }
            val entries = ArrayList<HistoryEntry>()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val obj = try { JsonParser.parse(trimmed).obj() } catch (_: Exception) { null } ?: continue
                val entry = HistoryEntry.fromJson(obj) ?: continue
                if (typeFilter != null && entry.type != typeFilter) continue
                entries.add(entry)
            }
            // Newest first.
            return entries.asReversed().take(limit.coerceAtLeast(1))
        }
    }

    fun clear() {
        synchronized(lock) {
            try { if (file.exists()) file.delete() } catch (_: Exception) { }
        }
    }

    /** Full JSON export text (array) for the Export Center. */
    fun exportJson(): String {
        val all = read(limit = maxEntries)
        return JArr(all.map { it.toJson() }).toJsonString(pretty = true)
    }

    private fun trimIfNeeded() {
        try {
            if (!file.isFile) return
            val lines = file.readLines()
            if (lines.size > maxEntries + 100) {
                val kept = lines.takeLast(maxEntries)
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(kept.joinToString("\n") + "\n")
                tmp.renameTo(file)
            }
        } catch (_: Exception) { }
    }

    internal fun nextSeq(): Long = seq.incrementAndGet()
}
