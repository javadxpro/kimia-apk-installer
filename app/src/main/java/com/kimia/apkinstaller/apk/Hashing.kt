package com.kimia.apkinstaller.apk

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * SHA-256 helpers (pure JVM: java.security only).
 * Streaming implementation keeps memory flat for large APKs.
 */
object Hashing {

    fun sha256Hex(file: File): String {
        file.inputStream().use { input ->
            return sha256Hex(input)
        }
    }

    fun sha256Hex(input: InputStream, bufferSize: Int = 64 * 1024): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSize)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return toHex(digest.digest())
    }

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** Colon-separated uppercase fingerprint ("AB:CD:...") used for certificates. */
    fun fingerprint(bytes: ByteArray): String {
        val hex = sha256Hex(bytes)
        return hex.chunked(2).joinToString(":") { it.uppercase() }
    }

    fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}

/** Format arbitrary bytes as a SHA-256 certificate fingerprint (colon separated). */
fun sha256Fingerprint(certBytes: ByteArray): String = Hashing.fingerprint(certBytes)
