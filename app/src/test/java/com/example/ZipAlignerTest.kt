package com.example

import com.example.engine.ZipAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ZipAlignerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun align_alignsStoredResourcesAndNativeLibraries() {
        val rawApk = tempFolder.newFile("raw.apk")
        val alignedApk = tempFolder.newFile("aligned.apk")

        ZipOutputStream(FileOutputStream(rawApk)).use { zos ->
            // 1. Deflated manifest
            zos.putNextEntry(ZipEntry("AndroidManifest.xml").apply { method = ZipEntry.DEFLATED })
            zos.write("<manifest package=\"com.test\"/>".toByteArray())
            zos.closeEntry()

            // 2. Stored resources.arsc (must be 4-byte aligned)
            val arscBytes = ByteArray(123) { (it % 127).toByte() }
            val arscCrc = CRC32().apply { update(arscBytes) }.value
            zos.putNextEntry(
                ZipEntry("resources.arsc").apply {
                    method = ZipEntry.STORED
                    size = arscBytes.size.toLong()
                    compressedSize = arscBytes.size.toLong()
                    crc = arscCrc
                }
            )
            zos.write(arscBytes)
            zos.closeEntry()

            // 3. Stored .so native library (must be 4096-byte aligned)
            val soBytes = ByteArray(512) { 0x7F }
            val soCrc = CRC32().apply { update(soBytes) }.value
            zos.putNextEntry(
                ZipEntry("lib/arm64-v8a/libsample.so").apply {
                    method = ZipEntry.STORED
                    size = soBytes.size.toLong()
                    compressedSize = soBytes.size.toLong()
                    crc = soCrc
                }
            )
            zos.write(soBytes)
            zos.closeEntry()
        }

        ZipAligner.align(rawApk, alignedApk)

        // Verify entries can be read back intact via standard ZipFile
        ZipFile(alignedApk).use { zf ->
            assertEquals(
                "<manifest package=\"com.test\"/>",
                zf.getInputStream(zf.getEntry("AndroidManifest.xml")).bufferedReader().readText()
            )
            assertEquals(123, zf.getInputStream(zf.getEntry("resources.arsc")).readBytes().size)
            assertEquals(512, zf.getInputStream(zf.getEntry("lib/arm64-v8a/libsample.so")).readBytes().size)
        }

        // Verify byte offsets of STORED data in local file headers
        val bytes = alignedApk.readBytes()
        val offsets = parseStoredDataOffsets(bytes)
        assertEquals(0L, offsets.getValue("resources.arsc") % 4L)
        assertEquals(0L, offsets.getValue("lib/arm64-v8a/libsample.so") % 4096L)
        assertTrue(alignedApk.length() > 0L)
    }

    private fun parseStoredDataOffsets(zipBytes: ByteArray): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        var pos = 0
        val buf = ByteBuffer.wrap(zipBytes).order(ByteOrder.LITTLE_ENDIAN)
        while (pos + 30 <= zipBytes.size) {
            val sig = buf.getInt(pos)
            if (sig != 0x04034B50) break
            val method = buf.getShort(pos + 8).toInt() and 0xFFFF
            val compSize = buf.getInt(pos + 18).toLong() and 0xFFFFFFFFL
            val nameLen = buf.getShort(pos + 26).toInt() and 0xFFFF
            val extraLen = buf.getShort(pos + 28).toInt() and 0xFFFF
            val name = String(zipBytes, pos + 30, nameLen, Charsets.UTF_8)
            val dataOffset = pos + 30L + nameLen + extraLen
            if (method == ZipEntry.STORED) {
                result[name] = dataOffset
            }
            val flags = buf.getShort(pos + 6).toInt() and 0xFFFF
            var nextPos = (dataOffset + compSize).toInt()
            if ((flags and 0x08) != 0 && nextPos + 16 <= zipBytes.size) {
                if (buf.getInt(nextPos) == 0x08074B50) nextPos += 16
            }
            pos = nextPos
        }
        return result
    }
}
