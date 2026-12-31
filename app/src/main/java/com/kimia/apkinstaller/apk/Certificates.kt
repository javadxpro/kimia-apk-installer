package com.kimia.apkinstaller.apk

import java.io.ByteArrayInputStream
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/**
 * Certificate extraction at two layers:
 *  1. ZIP layer (pure): parse META-INF signature blocks (.RSA/.EC/.DSA) without
 *     needing PackageManager — works for not-yet-installed APKs and bundles.
 *  2. Object layer (pure): map any [X509Certificate] (e.g. from
 *     PackageManager SigningInfo on Android) to [CertInfo].
 */
object Certificates {

    fun fromX509(cert: X509Certificate): CertInfo = CertInfo(
        subject = cert.subjectX500Principal.name,
        issuer = cert.issuerX500Principal.name,
        serialNumberHex = cert.serialNumber.toString(16).uppercase().padStart(2, '0'),
        sha256Fingerprint = sha256Fingerprint(cert.encoded),
        notBeforeEpochMs = cert.notBefore.time,
        notAfterEpochMs = cert.notAfter.time,
        signatureAlgorithm = cert.sigAlgName
    )

    /**
     * Reads v1 signature certificates from an APK file's META-INF directory.
     * Returns null signature info when no v1 blocks exist (v2/v3-only APKs are
     * fully supported — the Android layer fills certs via PackageManager).
     */
    fun readV1Signatures(apkFile: File): SignatureInfo? {
        if (!apkFile.isFile) return null
        return ZipFile(apkFile).use { zip ->
            val certs = mutableListOf<CertInfo>()
            var hasV1 = false
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (!name.startsWith("META-INF/", ignoreCase = true)) continue
                val upper = name.uppercase()
                val isSigBlock = upper.endsWith(".RSA") || upper.endsWith(".EC") || upper.endsWith(".DSA")
                val isSigFile = upper.endsWith(".SF")
                if (isSigFile) hasV1 = true
                if (!isSigBlock) continue
                hasV1 = true
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                parsePkcs7(bytes)?.let { certs.addAll(it) }
            }
            when {
                certs.isEmpty() && !hasV1 -> null
                else -> SignatureInfo(certificates = certs.distinctBy { it.sha256Fingerprint }, hasV1Scheme = hasV1)
            }
        }
    }

    fun parsePkcs7(bytes: ByteArray): List<CertInfo>? = try {
        val factory = CertificateFactory.getInstance("X.509")
        val certs = factory.generateCertificates(ByteArrayInputStream(bytes))
        certs.mapNotNull { it as? X509Certificate }.map { fromX509(it) }
    } catch (e: Exception) {
        null
    }
}
