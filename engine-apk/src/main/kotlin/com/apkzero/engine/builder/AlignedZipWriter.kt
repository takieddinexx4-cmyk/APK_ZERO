package com.apkzero.engine.builder

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
    var bytesWritten: Long = 0L
        private set

    override fun write(b: Int) {
        delegate.write(b)
        bytesWritten++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        bytesWritten += len
    }

    override fun flush() = delegate.flush()
    override fun close() = delegate.close()
}

/**
 * Pure-Kotlin streaming APK ZIP writer with Android-compliant alignment:
 * - resources.arsc: STORED, 4-byte aligned
 * - uncompressed .so libraries: STORED, 16KB (16384-byte) aligned (satisfies both 4KB & Android 15 16KB)
 * - Uses valid ZIP extra-field header (0xD935 Android alignment tag) so apksig/strict parsers accept it.
 */
class AlignedZipWriter(outputFile: File) : Closeable {

    private val countingOut = CountingOutputStream(BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024))
    private val zos = ZipOutputStream(countingOut)

    fun writeEntryFromStream(
        entryName: String,
        inputStream: InputStream,
        stored: Boolean,
        knownSize: Long = -1L,
        knownCrc: Long = -1L,
        alignmentBytes: Int = defaultAlignmentFor(entryName, stored),
        tempDir: File? = null
    ) {
        val entry = ZipEntry(entryName)
        if (stored) {
            entry.method = ZipEntry.STORED
            var dataFile: File? = null
            val finalSize: Long
            val finalCrc: Long

            if (knownSize >= 0 && knownCrc >= 0) {
                finalSize = knownSize
                finalCrc = knownCrc
            } else {
                // Stream to temp file to compute CRC32 & size with bounded RAM
                val tmp = File.createTempFile("zalign_", ".tmp", tempDir)
                dataFile = tmp
                val crc = CRC32()
                var total = 0L
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = inputStream.read(buf)
                        if (read <= 0) break
                        crc.update(buf, 0, read)
                        out.write(buf, 0, read)
                        total += read
                    }
                }
                finalSize = total
                finalCrc = crc.value
            }

            entry.size = finalSize
            entry.compressedSize = finalSize
            entry.crc = finalCrc

            if (alignmentBytes > 1) {
                zos.flush()
                val nameBytesLen = entryName.toByteArray(Charsets.UTF_8).size
                // Local file header is 30 bytes + nameLen + extraLen
                val baseOffset = countingOut.bytesWritten + 30L + nameBytesLen
                val pad = computeExtraPadding(baseOffset, alignmentBytes)
                if (pad > 0) {
                    entry.extra = buildAndroidAlignExtra(pad)
                }
            }

            zos.putNextEntry(entry)
            if (dataFile != null) {
                try {
                    FileInputStream(dataFile).use { streamCopy(it, zos) }
                } finally {
                    dataFile.delete()
                }
            } else {
                streamCopy(inputStream, zos)
            }
            zos.closeEntry()
        } else {
            entry.method = ZipEntry.DEFLATED
            zos.putNextEntry(entry)
            streamCopy(inputStream, zos)
            zos.closeEntry()
        }
    }

    fun writeStoredBytes(
        entryName: String,
        bytes: ByteArray,
        alignmentBytes: Int = defaultAlignmentFor(entryName, stored = true)
    ) {
        val crc = CRC32().apply { update(bytes) }.value
        writeEntryFromStream(
            entryName = entryName,
            inputStream = bytes.inputStream(),
            stored = true,
            knownSize = bytes.size.toLong(),
            knownCrc = crc,
            alignmentBytes = alignmentBytes
        )
    }

    fun writeDeflatedBytes(entryName: String, bytes: ByteArray) {
        writeEntryFromStream(
            entryName = entryName,
            inputStream = bytes.inputStream(),
            stored = false
        )
    }

    override fun close() {
        zos.close()
    }

    private fun streamCopy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
        }
    }

    companion object {
        const val ALIGN_ARSC = 4
        const val ALIGN_SO_16KB = 16_384
        private const val ANDROID_EXTRA_ALIGN_TAG: Short = 0xD935.toShort()

        fun defaultAlignmentFor(entryName: String, stored: Boolean): Int {
            if (!stored) return 1
            return when {
                entryName == "resources.arsc" -> ALIGN_ARSC
                entryName.endsWith(".so", ignoreCase = true) -> ALIGN_SO_16KB
                else -> ALIGN_ARSC
            }
        }

        fun computeExtraPadding(baseDataOffset: Long, alignment: Int): Int {
            val rem = (baseDataOffset % alignment).toInt()
            if (rem == 0) return 0
            var pad = alignment - rem
            // Valid ZIP extra header requires at least 4 bytes (2-byte ID + 2-byte length)
            if (pad < 4) {
                pad += alignment
            }
            return pad
        }

        fun buildAndroidAlignExtra(totalExtraBytes: Int): ByteArray {
            require(totalExtraBytes >= 4) { "ZIP extra field must be >= 4 bytes" }
            val payloadSize = totalExtraBytes - 4
            val buf = ByteBuffer.allocate(totalExtraBytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(ANDROID_EXTRA_ALIGN_TAG)
            buf.putShort(payloadSize.toShort())
            return buf.array()
        }

        /**
         * Verifies data offset alignment for STORED entries inside a built APK
         * by reading exact local header offsets from the ZIP Central Directory.
         */
        fun verifyAlignment(apkFile: File): Map<String, Boolean> {
            val results = LinkedHashMap<String, Boolean>()
            java.io.RandomAccessFile(apkFile, "r").use { raf ->
                val fileLen = raf.length()
                val searchLen = minOf(fileLen, 65_557L).toInt()
                val tail = ByteArray(searchLen)
                raf.seek(fileLen - searchLen)
                raf.readFully(tail)

                var eocdIdx = -1
                for (i in searchLen - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                        tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                    ) {
                        eocdIdx = i
                        break
                    }
                }
                if (eocdIdx < 0) return results

                val eocd = ByteBuffer.wrap(tail, eocdIdx, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
                val entryCount = eocd.getShort(10).toInt() and 0xFFFF
                val cdOffset = eocd.getInt(16).toLong() and 0xFFFFFFFFL

                var cdPos = cdOffset
                val cdHeader = ByteArray(46)
                val lfhHeader = ByteArray(30)
                repeat(entryCount) {
                    raf.seek(cdPos)
                    raf.readFully(cdHeader)
                    val cdBuf = ByteBuffer.wrap(cdHeader).order(ByteOrder.LITTLE_ENDIAN)
                    if (cdBuf.getInt(0) != 0x02014B50) return results
                    val method = cdBuf.getShort(10).toInt() and 0xFFFF
                    val nameLen = cdBuf.getShort(28).toInt() and 0xFFFF
                    val extraLen = cdBuf.getShort(30).toInt() and 0xFFFF
                    val commentLen = cdBuf.getShort(32).toInt() and 0xFFFF
                    val localHeaderOffset = cdBuf.getInt(42).toLong() and 0xFFFFFFFFL

                    val nameBytes = ByteArray(nameLen)
                    raf.readFully(nameBytes)
                    val name = String(nameBytes, Charsets.UTF_8)

                    if (method == ZipEntry.STORED && (name == "resources.arsc" || name.endsWith(".so"))) {
                        raf.seek(localHeaderOffset)
                        raf.readFully(lfhHeader)
                        val lfhBuf = ByteBuffer.wrap(lfhHeader).order(ByteOrder.LITTLE_ENDIAN)
                        val lfhNameLen = lfhBuf.getShort(26).toInt() and 0xFFFF
                        val lfhExtraLen = lfhBuf.getShort(28).toInt() and 0xFFFF
                        val dataOffset = localHeaderOffset + 30L + lfhNameLen + lfhExtraLen
                        val reqAlign = defaultAlignmentFor(name, stored = true)
                        results[name] = (dataOffset % reqAlign == 0L)
                    }
                    cdPos += 46L + nameLen + extraLen + commentLen
                }
            }
            return results
        }
    }
}
