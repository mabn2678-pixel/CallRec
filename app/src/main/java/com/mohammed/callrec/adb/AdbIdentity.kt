// app/src/main/java/com/mohammed/callrec/adb/AdbIdentity.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.system.Os
import com.mohammed.callrec.log.AppLogger
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date

/**
 * Generates and caches a persistent RSA-2048 private key and self-signed X.509 certificate
 * for local Wireless ADB authentication under `<filesDir>/adb/adbkey.pem` and `adbcert.pem`.
 *
 * IMPORTANT (Android 13 compatibility):
 * Uses [JcaX509v3CertificateBuilder], [JcaContentSignerBuilder]("SHA256withRSA"), and
 * [JcaX509CertificateConverter] WITHOUT calling `setProvider("BC")` and WITHOUT modifying
 * JVM/Android `Security` providers, avoiding `NoSuchAlgorithmException: SHA256withRSA for provider BC`.
 *
 * Security rule: NEVER log private keys, public keys, or certificate contents to [AppLogger].
 */
object AdbIdentity {

    private const val TAG = "AdbIdentity"
    private const val ADB_DIR_NAME = "adb"
    private const val KEY_FILE_NAME = "adbkey.pem"
    private const val CERT_FILE_NAME = "adbcert.pem"
    private const val RSA_KEY_SIZE_BITS = 2048
    private const val SIGN_ALGORITHM = "SHA256withRSA"
    private const val CERT_SUBJECT = "CN=CallRec, O=CallRecLocal, C=EG"
    private const val CERT_VALIDITY_MILLIS = 10L * 365L * 24L * 60L * 60L * 1000L // ~10 years

    private const val PEM_PRIVATE_KEY_HEADER = "-----BEGIN PRIVATE KEY-----"
    private const val PEM_PRIVATE_KEY_FOOTER = "-----END PRIVATE KEY-----"
    private const val PEM_CERT_HEADER = "-----BEGIN CERTIFICATE-----"
    private const val PEM_CERT_FOOTER = "-----END CERTIFICATE-----"

    private val lock = Any()

    @Volatile
    private var cachedIdentity: Pair<PrivateKey, X509Certificate>? = null

    fun keys(context: Context): Pair<PrivateKey, X509Certificate> {
        val adbDir = File(context.applicationContext.filesDir, ADB_DIR_NAME)
        return keysInDirectory(adbDir)
    }

    internal fun keysInDirectory(adbDir: File): Pair<PrivateKey, X509Certificate> {
        cachedIdentity?.let { return it }

        synchronized(lock) {
            cachedIdentity?.let { return it }

            if (!adbDir.exists()) {
                adbDir.mkdirs()
            }

            val keyFile = File(adbDir, KEY_FILE_NAME)
            val certFile = File(adbDir, CERT_FILE_NAME)

            val loaded = loadExistingIfValid(keyFile, certFile)
            if (loaded != null) {
                cachedIdentity = loaded
                AppLogger.i(TAG, "تم تحميل هوية ADB المحلية والتحقق من مطابقة المفتاح والشهادة")
                return loaded
            }

            val generated = generateAndVerifyIdentity()
            persistIdentity(keyFile, certFile, generated.first, generated.second)
            cachedIdentity = generated
            AppLogger.i(TAG, "تم توليد وحفظ هوية ADB جديدة (RSA 2048 + X.509) بنجاح")
            return generated
        }
    }

    internal fun clearCacheForTesting() {
        synchronized(lock) {
            cachedIdentity = null
        }
    }

    private fun loadExistingIfValid(
        keyFile: File,
        certFile: File
    ): Pair<PrivateKey, X509Certificate>? {
        if (!keyFile.exists() || !certFile.exists()) return null

        return runCatching {
            enforceOwnerOnlyPermissions(keyFile)
            val keyPem = keyFile.readText(StandardCharsets.UTF_8)
            val certPem = certFile.readText(StandardCharsets.UTF_8)

            val privateKey = decodePrivateKeyPem(keyPem)
            val certificate = decodeCertificatePem(certPem)

            if (verifyKeyMatchesCertificate(privateKey, certificate)) {
                privateKey to certificate
            } else {
                AppLogger.w(TAG, "ملفات هوية ADB المخزنة غير متطابقة — سيتم إعادة توليدها")
                null
            }
        }.getOrElse { error ->
            AppLogger.w(TAG, "تعذر قراءة هوية ADB المخزنة (${error.javaClass.simpleName}) — سيتم إعادة توليدها")
            null
        }
    }

    private fun generateAndVerifyIdentity(): Pair<PrivateKey, X509Certificate> {
        val secureRandom = SecureRandom()
        val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
        keyPairGenerator.initialize(RSA_KEY_SIZE_BITS, secureRandom)
        val keyPair: KeyPair = keyPairGenerator.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L) // -1 day clock skew margin
        val notAfter = Date(now + CERT_VALIDITY_MILLIS)
        val serialNumber = BigInteger(128, secureRandom).abs().max(BigInteger.ONE)
        val subject = X500Name(CERT_SUBJECT)

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serialNumber,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )

        // بدون setProvider("BC") لتفادي NoSuchAlgorithmException: SHA256withRSA for provider BC على Android 13
        val contentSigner = JcaContentSignerBuilder(SIGN_ALGORITHM).build(keyPair.private)
        val certHolder = certBuilder.build(contentSigner)
        val certificate: X509Certificate = JcaX509CertificateConverter().getCertificate(certHolder)

        check(verifyKeyMatchesCertificate(keyPair.private, certificate)) {
            "Generated X.509 certificate does not match RSA private key"
        }

        return keyPair.private to certificate
    }

    private fun verifyKeyMatchesCertificate(
        privateKey: PrivateKey,
        certificate: X509Certificate
    ): Boolean {
        return runCatching {
            // 1) Self-signature validity check
            certificate.verify(certificate.publicKey)

            // 2) RSA modulus/exponent structural check when available
            val rsaPub = certificate.publicKey as? RSAPublicKey ?: return false
            if (rsaPub.modulus.bitLength() < RSA_KEY_SIZE_BITS) return false
            if (privateKey is RSAPrivateCrtKey) {
                if (privateKey.modulus != rsaPub.modulus ||
                    privateKey.publicExponent != rsaPub.publicExponent
                ) {
                    return false
                }
            }

            // 3) Live sign-and-verify challenge to prove private/public key pairing
            val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val signer = Signature.getInstance(SIGN_ALGORITHM)
            signer.initSign(privateKey)
            signer.update(challenge)
            val signatureBytes = signer.sign()

            val verifier = Signature.getInstance(SIGN_ALGORITHM)
            verifier.initVerify(certificate.publicKey)
            verifier.update(challenge)
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
    }

    private fun persistIdentity(
        keyFile: File,
        certFile: File,
        privateKey: PrivateKey,
        certificate: X509Certificate
    ) {
        val keyPem = encodePem(PEM_PRIVATE_KEY_HEADER, PEM_PRIVATE_KEY_FOOTER, privateKey.encoded)
        val certPem = encodePem(PEM_CERT_HEADER, PEM_CERT_FOOTER, certificate.encoded)

        writeFileAtomically(keyFile, keyPem, privateOnly = true)
        writeFileAtomically(certFile, certPem, privateOnly = false)
    }

    private fun writeFileAtomically(target: File, content: String, privateOnly: Boolean) {
        val parent = target.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()

        val tempFile = File(parent, "${target.name}.tmp")
        tempFile.writeText(content, StandardCharsets.UTF_8)
        if (privateOnly) {
            enforceOwnerOnlyPermissions(tempFile)
        }
        if (target.exists()) {
            target.delete()
        }
        if (!tempFile.renameTo(target)) {
            tempFile.copyTo(target, overwrite = true)
            tempFile.delete()
        }
        if (privateOnly) {
            enforceOwnerOnlyPermissions(target)
        }
    }

    private fun enforceOwnerOnlyPermissions(file: File) {
        if (!file.exists()) return
        runCatching { Os.chmod(file.absolutePath, 0x180) } // 0600
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
            file.setExecutable(false, false)
        }
    }

    private fun encodePem(header: String, footer: String, derBytes: ByteArray): String {
        val base64Body = Base64.getMimeEncoder(64, "\n".toByteArray(StandardCharsets.US_ASCII))
            .encodeToString(derBytes)
        return "$header\n$base64Body\n$footer\n"
    }

    private fun decodePrivateKeyPem(pem: String): PrivateKey {
        val cleaned = pem
            .replace(PEM_PRIVATE_KEY_HEADER, "")
            .replace(PEM_PRIVATE_KEY_FOOTER, "")
            .replace("\\s".toRegex(), "")
        val derBytes = Base64.getDecoder().decode(cleaned)
        val keySpec = PKCS8EncodedKeySpec(derBytes)
        return KeyFactory.getInstance("RSA").generatePrivate(keySpec)
    }

    private fun decodeCertificatePem(pem: String): X509Certificate {
        val factory = CertificateFactory.getInstance("X.509")
        return ByteArrayInputStream(pem.toByteArray(StandardCharsets.UTF_8)).use { stream ->
            factory.generateCertificate(stream) as X509Certificate
        }
    }
}
