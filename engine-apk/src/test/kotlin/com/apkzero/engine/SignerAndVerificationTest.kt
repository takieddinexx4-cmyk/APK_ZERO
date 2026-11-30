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

    private val validMinimalBinaryManifest = byteArrayOf(
        0x03.toByte(), 0x00.toByte(), 0x08.toByte(), 0x00.toByte(), 0xA8.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x1C.toByte(), 0x00.toByte(), 0x50.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x03.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x28.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x0B.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x15.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x08.toByte(), 0x08.toByte(), 0x6D.toByte(), 0x61.toByte(), 0x6E.toByte(), 0x69.toByte(), 0x66.toByte(), 0x65.toByte(), 0x73.toByte(), 0x74.toByte(), 0x00.toByte(), 0x07.toByte(), 0x07.toByte(), 0x70.toByte(), 0x61.toByte(), 0x63.toByte(), 0x6B.toByte(), 0x61.toByte(), 0x67.toByte(), 0x65.toByte(), 0x00.toByte(), 0x10.toByte(), 0x10.toByte(), 0x63.toByte(), 0x6F.toByte(), 0x6D.toByte(), 0x2E.toByte(), 0x61.toByte(), 0x70.toByte(), 0x6B.toByte(), 0x7A.toByte(), 0x65.toByte(), 0x72.toByte(), 0x6F.toByte(), 0x2E.toByte(), 0x74.toByte(), 0x65.toByte(), 0x73.toByte(), 0x74.toByte(), 0x00.toByte(), 0x02.toByte(), 0x01.toByte(), 0x10.toByte(), 0x00.toByte(), 0x38.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x14.toByte(), 0x00.toByte(), 0x14.toByte(), 0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x02.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x08.toByte(), 0x00.toByte(), 0x00.toByte(), 0x03.toByte(), 0x02.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x03.toByte(), 0x01.toByte(), 0x10.toByte(), 0x00.toByte(), 0x18.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte()
    )

    @Test
    fun apksigSignsAndVerifiesAlignedApkWithV1V2V3() = runTest {
        val ksDir = tempFolder.newFolder("ks")
        val ksManager = KeystoreManager(ksDir)
        val key = ksManager.getOrCreateDefaultKey("test_password_123".toCharArray())

        val unsignedApk = File(tempFolder.root, "unsigned.apk")
        AlignedZipWriter(unsignedApk).use { writer ->
            writer.writeDeflatedBytes("AndroidManifest.xml", validMinimalBinaryManifest)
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
