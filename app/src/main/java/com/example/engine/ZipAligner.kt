package com.example.engine

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Pure Kotlin streaming ZIP aligner compatible with Android APK alignment rules:
 * - Uncompressed (.STORED) entries are aligned to 4 bytes
 * - Uncompressed native shared libraries (.so) are aligned to 4096 bytes
 * - Compressed (.DEFLATED) entries are preserved without extra padding
 */
object ZipAligner {

    private const val LFH_SIG = 0x04034B50
    private const val CDH_SIG = 0x02014B50
    private const val EOCD_SIG = 0x06054B50
    private const val METHOD_STORED = 0
    private const val METHOD_DEFLATED = 8
    private const val IO_BUF = 64 * 1024

    private data class CentralEntry(
        val nameBytes: ByteArray,
        val method: Int,
        val dosTime: Int,
        val dosDate: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long,
        val extraBytes: ByteArray,
        val commentBytes: ByteArray
    )

    fun align(inputApk: File, outputApk: File, onLog: ((String) -> Unit)? = null) {
        if (outputApk.exists()) outputApk.delete()

        val centralEntries = mutableListOf<CentralEntry>()
        var bytesWritten = 0L

        ZipFile(inputApk).use { zipFile ->
            BufferedOutputStream(FileOutputStream(outputApk), IO_BUF).use { out ->
                val entries = zipFile.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) {
                        val record = writeDirectoryEntry(out, entry, bytesWritten)
                        bytesWritten = record.second
                        centralEntries.add(record.first)
                        continue
                    }

                    val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
                    val dosTimeDate = toDosTimeDate(entry.time)

                    if (entry.method == ZipEntry.STORED) {
                        val alignment = if (entry.name.endsWith(".so", ignoreCase = true)) 4096 else 4
                        val baseHeaderLen = 30 + nameBytes.size
                        val bias = (bytesWritten + baseHeaderLen) % alignment
                        val padLen = if (bias == 0L) 0 else (alignment - bias).toInt()
                        val extra = ByteArray(padLen)

                        val size = entry.size.takeIf { it >= 0 }
                            ?: computeSizeAndCrc(zipFile.getInputStream(entry)).first
                        val crc = entry.crc.takeIf { it >= 0 }
                            ?: computeSizeAndCrc(zipFile.getInputStream(entry)).second

                        val localOffset = bytesWritten
                        val lfh = buildLocalFileHeader(
                            nameBytes = nameBytes,
                            method = METHOD_STORED,
                            dosTime = dosTimeDate.first,
                            dosDate = dosTimeDate.second,
                            crc = crc,
                            compressedSize = size,
                            uncompressedSize = size,
                            extraBytes = extra
                        )
                        out.write(lfh)
                        bytesWritten += lfh.size

                        zipFile.getInputStream(entry).use { input ->
                            bytesWritten += copyStream(input, out)
                        }

                        centralEntries.add(
                            CentralEntry(
                                nameBytes = nameBytes,
                                method = METHOD_STORED,
                                dosTime = dosTimeDate.first,
                                dosDate = dosTimeDate.second,
                                crc = crc,
                                compressedSize = size,
                                uncompressedSize = size,
                                localHeaderOffset = localOffset,
                                extraBytes = extra,
                                commentBytes = ByteArray(0)
                            )
                        )
                    } else {
                        val compressedResult = deflateEntry(zipFile.getInputStream(entry))
                        val localOffset = bytesWritten
                        val lfh = buildLocalFileHeader(
                            nameBytes = nameBytes,
                            method = METHOD_DEFLATED,
                            dosTime = dosTimeDate.first,
                            dosDate = dosTimeDate.second,
                            crc = compressedResult.crc,
                            compressedSize = compressedResult.compressedBytes.size.toLong(),
                            uncompressedSize = compressedResult.uncompressedSize,
                            extraBytes = ByteArray(0)
                        )
                        out.write(lfh)
                        out.write(compressedResult.compressedBytes)
                        bytesWritten += lfh.size + compressedResult.compressedBytes.size

                        centralEntries.add(
                            CentralEntry(
                                nameBytes = nameBytes,
                                method = METHOD_DEFLATED,
                                dosTime = dosTimeDate.first,
                                dosDate = dosTimeDate.second,
                                crc = compressedResult.crc,
                                compressedSize = compressedResult.compressedBytes.size.toLong(),
                                uncompressedSize = compressedResult.uncompressedSize,
                                localHeaderOffset = localOffset,
                                extraBytes = ByteArray(0),
                                commentBytes = ByteArray(0)
                            )
                        )
                    }
                }

                val cdOffset = bytesWritten
                var cdSize = 0L
                for (ce in centralEntries) {
                    val cdh = buildCentralDirectoryHeader(ce)
                    out.write(cdh)
                    cdSize += cdh.size
                }

                val eocd = buildEndOfCentralDirectory(
                    entryCount = centralEntries.size,
                    centralDirSize = cdSize,
                    centralDirOffset = cdOffset
                )
                out.write(eocd)
                out.flush()
            }
        }
        onLog?.invoke("ZipAlign tamamlandı (${centralEntries.size} girdi hizalandı).")
    }

    private fun writeDirectoryEntry(
        out: OutputStream,
        entry: ZipEntry,
        offset: Long
    ): Pair<CentralEntry, Long> {
        val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
        val dosTimeDate = toDosTimeDate(entry.time)
        val lfh = buildLocalFileHeader(
            nameBytes = nameBytes,
            method = METHOD_STORED,
            dosTime = dosTimeDate.first,
            dosDate = dosTimeDate.second,
            crc = 0L,
            compressedSize = 0L,
            uncompressedSize = 0L,
            extraBytes = ByteArray(0)
        )
        out.write(lfh)
        val ce = CentralEntry(
            nameBytes = nameBytes,
            method = METHOD_STORED,
            dosTime = dosTimeDate.first,
            dosDate = dosTimeDate.second,
            crc = 0L,
            compressedSize = 0L,
            uncompressedSize = 0L,
            localHeaderOffset = offset,
            extraBytes = ByteArray(0),
            commentBytes = ByteArray(0)
        )
        return ce to (offset + lfh.size)
    }

    private data class DeflatedData(
        val compressedBytes: ByteArray,
        val uncompressedSize: Long,
        val crc: Long
    )

    private fun deflateEntry(input: InputStream): DeflatedData {
        val baos = ByteArrayOutputStream()
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val crc = CRC32()
        var total = 0L
        input.use { src ->
            DeflaterOutputStream(baos, deflater, IO_BUF).use { defOut ->
                val buf = ByteArray(IO_BUF)
                while (true) {
                    val n = src.read(buf)
                    if (n <= 0) break
                    crc.update(buf, 0, n)
                    defOut.write(buf, 0, n)
                    total += n
                }
                defOut.finish()
            }
        }
        deflater.end()
        return DeflatedData(baos.toByteArray(), total, crc.value)
    }

    private fun computeSizeAndCrc(input: InputStream): Pair<Long, Long> {
        val crc = CRC32()
        var total = 0L
        input.use { src ->
            val buf = ByteArray(IO_BUF)
            while (true) {
                val n = src.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
                total += n
            }
        }
        return total to crc.value
    }

    private fun copyStream(input: InputStream, output: OutputStream): Long {
        val buf = ByteArray(IO_BUF)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            total += n
        }
        return total
    }

    private fun buildLocalFileHeader(
        nameBytes: ByteArray,
        method: Int,
        dosTime: Int,
        dosDate: Int,
        crc: Long,
        compressedSize: Long,
        uncompressedSize: Long,
        extraBytes: ByteArray
    ): ByteArray {
        val buf = ByteBuffer.allocate(30 + nameBytes.size + extraBytes.size)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(LFH_SIG)
        buf.putShort(20) // version needed
        buf.putShort(0x0800.toShort()) // UTF-8 flag
        buf.putShort(method.toShort())
        buf.putShort(dosTime.toShort())
        buf.putShort(dosDate.toShort())
        buf.putInt(crc.toInt())
        buf.putInt(compressedSize.toInt())
        buf.putInt(uncompressedSize.toInt())
        buf.putShort(nameBytes.size.toShort())
        buf.putShort(extraBytes.size.toShort())
        buf.put(nameBytes)
        buf.put(extraBytes)
        return buf.array()
    }

    private fun buildCentralDirectoryHeader(ce: CentralEntry): ByteArray {
        val buf = ByteBuffer.allocate(46 + ce.nameBytes.size + ce.extraBytes.size + ce.commentBytes.size)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(CDH_SIG)
        buf.putShort(20) // version made by
        buf.putShort(20) // version needed
        buf.putShort(0x0800.toShort()) // UTF-8
        buf.putShort(ce.method.toShort())
        buf.putShort(ce.dosTime.toShort())
        buf.putShort(ce.dosDate.toShort())
        buf.putInt(ce.crc.toInt())
        buf.putInt(ce.compressedSize.toInt())
        buf.putInt(ce.uncompressedSize.toInt())
        buf.putShort(ce.nameBytes.size.toShort())
        buf.putShort(ce.extraBytes.size.toShort())
        buf.putShort(ce.commentBytes.size.toShort())
        buf.putShort(0) // disk number start
        buf.putShort(0) // internal attrs
        buf.putInt(0)   // external attrs
        buf.putInt(ce.localHeaderOffset.toInt())
        buf.put(ce.nameBytes)
        buf.put(ce.extraBytes)
        buf.put(ce.commentBytes)
        return buf.array()
    }

    private fun buildEndOfCentralDirectory(
        entryCount: Int,
        centralDirSize: Long,
        centralDirOffset: Long
    ): ByteArray {
        val buf = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(EOCD_SIG)
        buf.putShort(0)
        buf.putShort(0)
        buf.putShort(entryCount.toShort())
        buf.putShort(entryCount.toShort())
        buf.putInt(centralDirSize.toInt())
        buf.putInt(centralDirOffset.toInt())
        buf.putShort(0)
        return buf.array()
    }

    @Suppress("DEPRECATION")
    private fun toDosTimeDate(timeMillis: Long): Pair<Int, Int> {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = if (timeMillis > 0) timeMillis else System.currentTimeMillis()
        }
        val year = (cal.get(java.util.Calendar.YEAR) - 1980).coerceAtLeast(0)
        val month = cal.get(java.util.Calendar.MONTH) + 1
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val min = cal.get(java.util.Calendar.MINUTE)
        val sec = cal.get(java.util.Calendar.SECOND) / 2
        val dosDate = (year shl 9) or (month shl 5) or day
        val dosTime = (hour shl 11) or (min shl 5) or sec
        return dosTime to dosDate
    }
}
