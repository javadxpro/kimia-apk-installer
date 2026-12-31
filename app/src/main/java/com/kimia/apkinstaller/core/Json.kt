package com.kimia.apkinstaller.core

/**
 * Minimal, dependency-free JSON model, parser and writer.
 *
 * Why not org.json / kotlinx.serialization?
 *  - org.json is Android-only (stubbed on the JVM), which would make the pure
 *    modules impossible to unit-test outside an emulator.
 *  - Keeping the dependency surface at zero fits the "minimal dependencies"
 *    requirement of the product spec.
 *
 * The codec intentionally supports the subset of JSON used by the bridge
 * protocol, backup manifests, profiles and history files: objects, arrays,
 * strings (with \u escapes incl. surrogate pairs), numbers, booleans, null.
 */
sealed interface JsonValue

object JNull : JsonValue
data class JBool(val value: Boolean) : JsonValue
data class JNum(val raw: String) : JsonValue {
    constructor(value: Long) : this(value.toString())
    constructor(value: Int) : this(value.toString())
    constructor(value: Double) : this(
        if (value.isNaN() || value.isInfinite()) "null" else value.toString()
    )

    fun asLong(fallback: Long = 0L): Long = raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong() ?: fallback
    fun asDouble(fallback: Double = 0.0): Double = raw.toDoubleOrNull() ?: fallback
    fun asInt(fallback: Int = 0): Int = raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt() ?: fallback
}

data class JStr(val value: String) : JsonValue
data class JArr(val items: List<JsonValue>) : JsonValue
data class JObj(val fields: LinkedHashMap<String, JsonValue>) : JsonValue

// ---------------------------------------------------------------------------
// Builders
// ---------------------------------------------------------------------------

fun jObj(vararg pairs: Pair<String, JsonValue?>): JObj {
    val map = LinkedHashMap<String, JsonValue>()
    for ((k, v) in pairs) if (v != null) map[k] = v
    return JObj(map)
}

fun jArr(vararg values: JsonValue?): JArr = JArr(values.filterNotNull())
fun jArrOfStrings(values: Collection<String>): JArr = JArr(values.map { JStr(it) })
fun String?.jStr(): JsonValue = if (this == null) JNull else JStr(this)
fun Boolean?.jBool(): JsonValue = if (this == null) JNull else JBool(this)
fun Long?.jNum(): JsonValue = if (this == null) JNull else JNum(this)
fun Int?.jNum(): JsonValue = if (this == null) JNull else JNum(this)

/** Mutable builder used when assembling larger bridge replies field by field. */
class JObjBuilder {
    val map = LinkedHashMap<String, JsonValue>()
    fun put(key: String, value: JsonValue?) {
        if (value != null) map[key] = value else map[key] = JNull
    }

    fun put(key: String, value: String?) = put(key, value.jStr())
    fun put(key: String, value: Boolean?) = put(key, value.jBool())
    fun put(key: String, value: Long?) = put(key, value.jNum())
    fun put(key: String, value: Int?) = put(key, value.jNum())
    fun build(): JObj = JObj(map)
}

fun jObj(block: JObjBuilder.() -> Unit): JObj = JObjBuilder().apply(block).build()

// ---------------------------------------------------------------------------
// Accessors (lenient: missing/wrong type yields the fallback, never throws)
// ---------------------------------------------------------------------------

fun JsonValue?.asObj(): JObj? = this as? JObj
fun JsonValue?.obj(): JObj? = this as? JObj
fun JsonValue?.asArr(): List<JsonValue> = (this as? JArr)?.items ?: emptyList()
fun JsonValue?.asString(fallback: String? = null): String? = (this as? JStr)?.value ?: fallback
fun JsonValue?.asBool(fallback: Boolean = false): Boolean = (this as? JBool)?.value ?: fallback
fun JsonValue?.asLongOrNull(): Long? = (this as? JNum)?.raw?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }
fun JsonValue?.asIntOrNull(): Int? = asLongOrNull()?.toInt()

fun JObj.str(key: String): String? = fields[key].asString()
fun JObj.bool(key: String, fallback: Boolean = false): Boolean = fields[key].asBool(fallback)
fun JObj.long(key: String): Long? = fields[key].asLongOrNull()
fun JObj.int(key: String): Int? = fields[key].asIntOrNull()
fun JObj.obj(key: String): JObj? = fields[key].asObj()
fun JObj.arr(key: String): List<JsonValue> = fields[key].asArr()
fun JObj.strList(key: String): List<String> = arr(key).mapNotNull { it.asString() }

// ---------------------------------------------------------------------------
// Writer
// ---------------------------------------------------------------------------

object JsonWriter {
    fun write(value: JsonValue, pretty: Boolean = false, indent: String = "  "): String {
        val sb = StringBuilder()
        writeValue(sb, value, pretty, indent, 0)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: JsonValue, pretty: Boolean, indent: String, depth: Int) {
        when (value) {
            is JNull -> sb.append("null")
            is JBool -> sb.append(if (value.value) "true" else "false")
            is JNum -> sb.append(value.raw)
            is JStr -> writeString(sb, value.value)
            is JArr -> {
                if (value.items.isEmpty()) { sb.append("[]"); return }
                sb.append("[")
                value.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(",")
                    if (pretty) { sb.append("\n"); repeat(depth + 1) { sb.append(indent) } }
                    writeValue(sb, item, pretty, indent, depth + 1)
                }
                if (pretty) { sb.append("\n"); repeat(depth) { sb.append(indent) } }
                sb.append("]")
            }
            is JObj -> {
                if (value.fields.isEmpty()) { sb.append("{}"); return }
                sb.append("{")
                var first = true
                for ((k, v) in value.fields) {
                    if (!first) sb.append(",")
                    first = false
                    if (pretty) { sb.append("\n"); repeat(depth + 1) { sb.append(indent) } }
                    writeString(sb, k)
                    sb.append(":")
                    if (pretty) sb.append(" ")
                    writeValue(sb, v, pretty, indent, depth + 1)
                }
                if (pretty) { sb.append("\n"); repeat(depth) { sb.append(indent) } }
                sb.append("}")
            }
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) {
                    sb.append("\\u")
                    sb.append(c.code.toString(16).padStart(4, '0'))
                } else sb.append(c)
            }
        }
        sb.append('"')
    }
}

// ---------------------------------------------------------------------------
// Parser (recursive descent; throws JsonParseException on malformed input)
// ---------------------------------------------------------------------------

class JsonParseException(message: String) : Exception(message)

object JsonParser {
    fun parse(text: String): JsonValue {
        val p = Parser(text)
        p.skipWhitespace()
        val v = p.parseValue()
        p.skipWhitespace()
        if (!p.atEnd()) throw JsonParseException("Trailing characters at index ${p.pos}")
        return v
    }

    private class Parser(val text: String) {
        var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && (text[pos] == ' ' || text[pos] == '\n' || text[pos] == '\r' || text[pos] == '\t')) pos++
        }

        fun parseValue(): JsonValue {
            if (atEnd()) throw JsonParseException("Unexpected end of input")
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JStr(parseString())
                't' -> { expect("true"); JBool(true) }
                'f' -> { expect("false"); JBool(false) }
                'n' -> { expect("null"); JNull }
                else -> parseNumber()
            }
        }

        fun expect(word: String) {
            if (!text.startsWith(word, pos)) throw JsonParseException("Expected '$word' at index $pos")
            pos += word.length
        }

        fun parseObject(): JObj {
            pos++ // {
            val map = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[pos] == '}') { pos++; return JObj(map) }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[pos] != '"') throw JsonParseException("Expected string key at index $pos")
                val key = parseString()
                skipWhitespace()
                if (atEnd() || text[pos] != ':') throw JsonParseException("Expected ':' at index $pos")
                pos++
                skipWhitespace()
                map[key] = parseValue()
                skipWhitespace()
                if (atEnd()) throw JsonParseException("Unterminated object")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return JObj(map) }
                    else -> throw JsonParseException("Expected ',' or '}' at index $pos")
                }
            }
        }

        fun parseArray(): JArr {
            pos++ // [
            val items = mutableListOf<JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[pos] == ']') { pos++; return JArr(items) }
            while (true) {
                skipWhitespace()
                items.add(parseValue())
                skipWhitespace()
                if (atEnd()) throw JsonParseException("Unterminated array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return JArr(items) }
                    else -> throw JsonParseException("Expected ',' or ']' at index $pos")
                }
            }
        }

        fun parseString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonParseException("Unterminated string")
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) throw JsonParseException("Unterminated escape")
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val first = parseHex4()
                                if (first in 0xD800..0xDBFF && pos + 1 < text.length && text[pos] == '\\' && text[pos + 1] == 'u') {
                                    pos += 2
                                    val second = parseHex4()
                                    if (second in 0xDC00..0xDFFF) {
                                        sb.appendCodePoint(0x10000 + ((first - 0xD800) shl 10) + (second - 0xDC00))
                                    } else {
                                        sb.append(first.toChar()); sb.append(second.toChar())
                                    }
                                } else {
                                    sb.append(first.toChar())
                                }
                            }
                            else -> throw JsonParseException("Invalid escape '\\$e' at index ${pos - 1}")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun parseHex4(): Int {
            if (pos + 4 > text.length) throw JsonParseException("Truncated \\u escape at index $pos")
            val hex = text.substring(pos, pos + 4)
            pos += 4
            return hex.toIntOrNull(16) ?: throw JsonParseException("Invalid \\u escape '$hex'")
        }

        fun parseNumber(): JNum {
            val start = pos
            if (!atEnd() && text[pos] == '-') pos++
            while (!atEnd() && text[pos].isDigit()) pos++
            if (!atEnd() && text[pos] == '.') {
                pos++
                while (!atEnd() && text[pos].isDigit()) pos++
            }
            if (!atEnd() && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (!atEnd() && (text[pos] == '+' || text[pos] == '-')) pos++
                while (!atEnd() && text[pos].isDigit()) pos++
            }
            if (start == pos) throw JsonParseException("Invalid value at index $start")
            return JNum(text.substring(start, pos))
        }
    }
}

fun JsonValue.toJsonString(pretty: Boolean = false): String = JsonWriter.write(this, pretty)
