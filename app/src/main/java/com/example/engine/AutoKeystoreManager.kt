package com.example.engine

import android.content.Context
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Date

class AutoKeystoreManager(
    private val context: Context,
    private val prefsRepo: SecurePreferencesRepository
) {
    companion object {
        const val KEY_ALIAS = "apkcozucu"
        private const val KEYSTORE_FILENAME = "auto_signing.p12"
        private const val KEYSTORE_TYPE = "PKCS12"
    }

    data class SigningCredentials(
        val privateKey: PrivateKey,
        val certificates: List<X509Certificate>,
        val sha256Fingerprint: String
    )

    fun keystoreFile(): File {
        val dir = File(context.filesDir, "keystore").apply { if (!exists()) mkdirs() }
        return File(dir, KEYSTORE_FILENAME)
    }

    suspend fun getOrCreateCredentials(
        onLog: ((String) -> Unit)? = null
    ): SigningCredentials = withContext(Dispatchers.IO) {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }

        val ksFile = keystoreFile()
        val password = prefsRepo.getOrCreateKeystorePassword { generateRandomPassword() }
        val chars = password.toCharArray()

        if (ksFile.exists() && ksFile.length() > 0) {
            val loaded = runCatching { loadFromFile(ksFile, chars) }.getOrNull()
            if (loaded != null) {
                prefsRepo.saveKeystoreSha256(loaded.sha256Fingerprint)
                return@withContext loaded
            }
            onLog?.invoke("Mevcut anahtar deposu okunamadı, yeni PKCS12 anahtarı oluşturuluyor...")
        }

        onLog?.invoke("Otomatik 2048-bit RSA imzalama anahtarı (PKCS12) oluşturuluyor...")
        val keyPairGen = KeyPairGenerator.getInstance("RSA")
        keyPairGen.initialize(2048, SecureRandom())
        val keyPair = keyPairGen.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + 25L * 365 * 24 * 60 * 60 * 1000)
        val issuer = X500Name("CN=APK Cozucu, OU=Mobile Workbench, O=ApkCozucu, C=TR")
        val serial = BigInteger(64, SecureRandom())

        val certBuilder = JcaX509v3CertificateBuilder(
            issuer,
            serial,
            notBefore,
            notAfter,
            issuer,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private)
        val certHolder = certBuilder.build(signer)
        val cert = JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider())
            .getCertificate(certHolder)

        val keyStore = KeyStore.getInstance(KEYSTORE_TYPE)
        keyStore.load(null, null)
        keyStore.setKeyEntry(KEY_ALIAS, keyPair.private, chars, arrayOf(cert))

        FileOutputStream(ksFile).use { fos ->
            keyStore.store(fos, chars)
        }

        val fingerprint = computeSha256(cert)
        prefsRepo.saveKeystoreSha256(fingerprint)
        onLog?.invoke("İmzalama anahtarı oluşturuldu (SHA-256: ${fingerprint.take(23)}...).")

        SigningCredentials(
            privateKey = keyPair.private,
            certificates = listOf(cert),
            sha256Fingerprint = fingerprint
        )
    }

    private fun loadFromFile(file: File, password: CharArray): SigningCredentials {
        val ks = KeyStore.getInstance(KEYSTORE_TYPE)
        FileInputStream(file).use { fis ->
            ks.load(fis, password)
        }
        val privateKey = ks.getKey(KEY_ALIAS, password) as PrivateKey
        val cert = ks.getCertificate(KEY_ALIAS) as X509Certificate
        return SigningCredentials(
            privateKey = privateKey,
            certificates = listOf(cert),
            sha256Fingerprint = computeSha256(cert)
        )
    }

    private fun computeSha256(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    private fun generateRandomPassword(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$"
        val rnd = SecureRandom()
        return buildString(24) {
            repeat(24) { append(alphabet[rnd.nextInt(alphabet.length)]) }
        }
    }
}
