package com.apkzero.engine

import com.apkzero.engine.builder.AlignedZipWriter
import com.apkzero.engine.signer.ApkZeroSigner
import com.apkzero.engine.signer.KeystoreManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SignerAndVerificationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun apksigSignsAndVerifiesAlignedApkWithV1V2V3() = runTest {
        val ksDir = tempFolder.newFolder("ks")
        val ksManager = KeystoreManager(ksDir)
        val key = ksManager.getOrCreateDefaultKey("test_password_123".toCharArray())

        val unsignedApk = File(tempFolder.root, "unsigned.apk")
        AlignedZipWriter(unsignedApk).use { writer ->
            writer.writeDeflatedBytes("AndroidManifest.xml", ByteArray(64) { 0x03 })
            writer.writeStoredBytes("resources.arsc", ByteArray(256) { 0x02 })
            writer.writeDeflatedBytes("classes.dex", ByteArray(128) { 0x64 })
        }

        val signedApk = File(tempFolder.root, "signed.apk")
        val signer = ApkZeroSigner()
        val result = signer.signAndVerify(unsignedApk, signedApk, key, minSdkVersion = 26)

        assertTrue("Expected verified APK, errors: ${result.errors}", result.verified)
        assertTrue(result.verifiedSchemes.contains("v2"))
        assertTrue(result.verifiedSchemes.contains("v3"))
        assertEquals(64, result.sha256.length)
        assertTrue(signedApk.exists())
    }
}
