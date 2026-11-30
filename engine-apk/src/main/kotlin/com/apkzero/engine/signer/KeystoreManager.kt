package com.apkzero.engine.signer

import com.apkzero.model.SigningConfig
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

data class LoadedSigningKey(
    val alias: String,
    val privateKey: PrivateKey,
    val certificates: List<X509Certificate>,
    val certSha256: String
)

class KeystoreManager(private val keystoreDir: File) {

    init {
        keystoreDir.mkdirs()
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    fun getOrCreateDefaultKey(password: CharArray): LoadedSigningKey {
        val defaultFile = File(keystoreDir, DEFAULT_KEYSTORE_FILE)
        if (!defaultFile.exists()) {
            generatePkcs12Keystore(defaultFile, DEFAULT_ALIAS, password)
        }
        return loadKeystore(defaultFile, DEFAULT_ALIAS, password, "PKCS12")
    }

    fun generatePkcs12Keystore(
        outputFile: File,
        alias: String,
        password: CharArray,
        commonName: String = "APK ZERO Local Signing Key"
    ): SigningConfig {
        val keyPairGen = KeyPairGenerator.getInstance("RSA")
        keyPairGen.initialize(2048, SecureRandom())
        val keyPair = keyPairGen.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L)
        val notAfter = Date(now + 25L * 365L * 24L * 60L * 60L * 1000L)
        val serial = BigInteger(64, SecureRandom())
        val subject = X500Name("CN=$commonName, O=APK ZERO, OU=Local Tool")

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))

        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(alias, keyPair.private, password, arrayOf(cert))
        FileOutputStream(outputFile).use { ks.store(it, password) }

        return SigningConfig(
            alias = alias,
            keystorePath = outputFile.absolutePath,
            keystoreType = "PKCS12",
            isCustomUserKey = false,
            certSha256 = sha256Fingerprint(cert)
        )
    }

    fun loadKeystore(
        file: File,
        alias: String,
        password: CharArray,
        keystoreType: String = detectKeystoreType(file)
    ): LoadedSigningKey {
        if (keystoreType.equals("JKS", ignoreCase = true)) {
            throw IllegalArgumentException(
                "Android ART does not include a native JKS provider. Convert your .jks file to PKCS#12 (.p12) with: " +
                    "keytool -importkeystore -srckeystore app.jks -destkeystore app.p12 -deststoretype PKCS12"
            )
        }
        val ks = KeyStore.getInstance(keystoreType)
        FileInputStream(file).use { ks.load(it, password) }
        val resolvedAlias = if (alias.isNotBlank() && ks.containsAlias(alias)) {
            alias
        } else {
            ks.aliases().asSequence().firstOrNull()
                ?: throw IllegalStateException("Keystore contains no signing key entries.")
        }
        val privateKey = ks.getKey(resolvedAlias, password) as? PrivateKey
            ?: throw IllegalStateException("Key entry '$resolvedAlias' is not a valid PrivateKey.")
        val chain = ks.getCertificateChain(resolvedAlias)
            ?.mapNotNull { it as? X509Certificate }
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Key entry '$resolvedAlias' has no X.509 certificate chain.")

        return LoadedSigningKey(
            alias = resolvedAlias,
            privateKey = privateKey,
            certificates = chain,
            certSha256 = sha256Fingerprint(chain.first())
        )
    }

    private fun detectKeystoreType(file: File): String {
        val ext = file.extension.lowercase()
        return when (ext) {
            "p12", "pfx" -> "PKCS12"
            "bks" -> "BKS"
            "jks" -> "JKS"
            else -> "PKCS12"
        }
    }

    private fun sha256Fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    companion object {
        const val DEFAULT_ALIAS = "apkzero_default"
        const val DEFAULT_KEYSTORE_FILE = "apkzero_default.p12"
    }
}
