package com.apkzero.engine.signer

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class SigningResult(
    val signedFile: File,
    val verified: Boolean,
    val sha256: String,
    val verifiedSchemes: List<String>,
    val errors: List<String>
)

class ApkZeroSigner {

    suspend fun signAndVerify(
        unsignedApk: File,
        signedApk: File,
        signingKey: LoadedSigningKey,
        minSdkVersion: Int = 26
    ): SigningResult = withContext(Dispatchers.IO) {
        val tmpSigned = File(signedApk.parentFile, "${signedApk.name}.signing.tmp")
        try {
            val signerConfig = ApkSigner.SignerConfig.Builder(
                signingKey.alias,
                signingKey.privateKey,
                signingKey.certificates
            ).build()

            val signer = ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(unsignedApk)
                .setOutputApk(tmpSigned)
                .setMinSdkVersion(minSdkVersion.coerceAtLeast(21))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()

            signer.sign()

            val verification = ApkVerifier.Builder(tmpSigned)
                .setMinCheckedPlatformVersion(minSdkVersion.coerceAtLeast(21))
                .build()
                .verify()

            val schemes = buildList {
                if (verification.isVerifiedUsingV1Scheme) add("v1")
                if (verification.isVerifiedUsingV2Scheme) add("v2")
                if (verification.isVerifiedUsingV3Scheme) add("v3")
            }
            val errors = verification.allErrors.map { it.toString() }

            if (!verification.isVerified) {
                tmpSigned.delete()
                return@withContext SigningResult(
                    signedFile = signedApk,
                    verified = false,
                    sha256 = "",
                    verifiedSchemes = schemes,
                    errors = errors.ifEmpty { listOf("APK signature verification failed.") }
                )
            }

            if (signedApk.exists()) signedApk.delete()
            if (!tmpSigned.renameTo(signedApk)) {
                tmpSigned.copyTo(signedApk, overwrite = true)
                tmpSigned.delete()
            }

            SigningResult(
                signedFile = signedApk,
                verified = true,
                sha256 = computeSha256(signedApk),
                verifiedSchemes = schemes,
                errors = emptyList()
            )
        } catch (t: Throwable) {
            tmpSigned.delete()
            throw t
        }
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
