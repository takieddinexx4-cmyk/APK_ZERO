package com.apkzero.engine

import com.apkzero.engine.builder.AlignedZipWriter
import com.apkzero.engine.importer.ZipSecurityException
import com.apkzero.engine.importer.ZipSecurityGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipSecurityAndAlignmentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test(expected = ZipSecurityException::class)
    fun zipSlipPathTraversalIsBlocked() {
        val dest = tempFolder.newFolder("extract")
        ZipSecurityGuard.validateEntryPath(dest, "../../etc/passwd")
    }

    @Test(expected = ZipSecurityException::class)
    fun absoluteEntryPathIsBlocked() {
        val dest = tempFolder.newFolder("extract_abs")
        ZipSecurityGuard.validateEntryPath(dest, "/system/bin/sh")
    }

    @Test
    fun alignedZipWriterEnforces4ByteArscAnd16KbSoAlignment() {
        val outApk = File(tempFolder.root, "aligned_test.apk")
        AlignedZipWriter(outApk).use { writer ->
            writer.writeDeflatedBytes("AndroidManifest.xml", ByteArray(123) { 0x03 })
            writer.writeStoredBytes("resources.arsc", ByteArray(512) { 0x02 })
            writer.writeStoredBytes("lib/arm64-v8a/libnative.so", ByteArray(4096) { 0x7F })
            writer.writeDeflatedBytes("classes.dex", ByteArray(256) { 0x64 })
        }

        val alignment = AlignedZipWriter.verifyAlignment(outApk)
        assertEquals(true, alignment["resources.arsc"])
        assertEquals(true, alignment["lib/arm64-v8a/libnative.so"])
    }

    @Test
    fun zipSecurityGuardAcceptsValidArchiveAndExtractsSafely() {
        val archive = File(tempFolder.root, "valid.zip")
        ZipOutputStream(FileOutputStream(archive)).use { zos ->
            zos.putNextEntry(ZipEntry("assets/config.txt"))
            zos.write("hello".toByteArray())
            zos.closeEntry()
        }
        val dest = tempFolder.newFolder("out")
        val extracted = ZipSecurityGuard.safeExtractAll(archive, dest)
        assertEquals(1, extracted.size)
        assertTrue(File(dest, "assets/config.txt").exists())
    }
}
