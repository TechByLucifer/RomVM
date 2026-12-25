package com.example.romvm

import android.content.Context
import android.net.Uri
import org.brotli.dec.BrotliInputStream
import org.tukaani.xz.XZInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/** Turns a downloaded ROM into a raw system image. */
class RomImporter(private val context: Context, private val progress: (String) -> Unit) {

    val romDir = File(context.filesDir, "roms").apply { mkdirs() }

    fun importRom(uri: Uri, name: String): File {
        val work = File(context.cacheDir, "import")
        work.deleteRecursively()
        work.mkdirs()
        try {
            progress("Copying file…")
            var file = save(context.contentResolver.openInputStream(uri)!!, File(work, "input"))

            val head = magic(file, 0, 6)
            if (head == "fd377a585a00") {
                progress("Decompressing…")
                file = save(XZInputStream(file.inputStream().buffered()), File(work, "unxz"))
            } else if (head.startsWith("1f8b")) {
                progress("Decompressing…")
                file = save(GZIPInputStream(file.inputStream()), File(work, "ungz"))
            }
            if (magic(file, 0, 4) == "504b0304") file = fromZip(file, work)
            if (magic(file, 0, 4) == "3aff26ed") file = unsparse(file, File(work, "raw"))

            val type = when {
                magic(file, 1024, 4) == "e2e1f5e0" -> "erofs"
                magic(file, 1080, 2) == "53ef" -> "ext4"
                else -> error("No ext4 or EROFS system image found")
            }
            val safe = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_")
            val out = File(romDir, "$safe-$type.img")
            check(file.renameTo(out)) { "Could not save the image" }
            return out
        } finally {
            work.deleteRecursively()
        }
    }

    private fun magic(file: File, offset: Long, count: Int): String =
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < offset + count) return@use ""
            raf.seek(offset)
            val bytes = ByteArray(count)
            raf.readFully(bytes)
            bytes.joinToString("") { "%02x".format(it) }
        }

    private fun save(input: InputStream, out: File): File {
        input.use { src -> out.outputStream().use { dst -> src.copyTo(dst, 1 shl 16) } }
        return out
    }

    private fun fromZip(source: File, work: File): File = ZipFile(source).use { zip ->
        progress("Unpacking ROM zip…")
        val img = zip.entries().asSequence().firstOrNull { it.name.substringAfterLast('/') == "system.img" }
        val data = zip.getEntry("system.new.dat.br")
        val list = zip.getEntry("system.transfer.list")
        val out = File(work, "system.img")
        when {
            img != null -> save(zip.getInputStream(img), out)
            data != null && list != null -> fromNewDat(
                BrotliInputStream(zip.getInputStream(data)),
                zip.getInputStream(list).bufferedReader().readLines(),
                out
            )
            zip.getEntry("payload.bin") != null -> error("payload.bin ROMs aren't supported yet")
            else -> error("No system image in this zip")
        }
    }

    private fun fromNewDat(data: InputStream, lines: List<String>, out: File): File {
        data.use { input ->
            RandomAccessFile(out, "rw").use { raf ->
                var end = 0L
                for (line in lines) {
                    if (line.startsWith("move") || line.startsWith("bsdiff")) {
                        error("This is an incremental update, not a full ROM")
                    }
                    val parts = line.split(' ')
                    if (parts.size != 2) continue
                    val numbers = parts[1].split(',').drop(1).map { it.toLong() }
                    for ((start, stop) in numbers.chunked(2)) {
                        end = maxOf(end, stop * 4096)
                        if (parts[0] == "new") {
                            raf.seek(start * 4096)
                            copy(input, raf, (stop - start) * 4096)
                        }
                    }
                }
                raf.setLength(end)
            }
        }
        return out
    }

    /** Expands the Android sparse image format. */
    private fun unsparse(source: File, out: File): File {
        progress("Expanding sparse image…")
        DataInputStream(source.inputStream().buffered()).use { input ->
            fun read(n: Int): ByteBuffer {
                val bytes = ByteArray(n)
                input.readFully(bytes)
                return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            }
            val header = read(28)
            val fileHeaderSize = header.getShort(8).toInt()
            val chunkHeaderSize = header.getShort(10).toInt()
            val blockSize = header.getInt(12)
            val totalBlocks = header.getInt(16).toLong()
            val chunks = header.getInt(20)
            read(fileHeaderSize - 28)
            RandomAccessFile(out, "rw").use { raf ->
                repeat(chunks) {
                    val chunk = read(12)
                    read(chunkHeaderSize - 12)
                    val blocks = chunk.getInt(4)
                    val size = blocks.toLong() * blockSize
                    when (chunk.getShort(0).toInt() and 0xffff) {
                        0xCAC1 -> copy(input, raf, size)
                        0xCAC2 -> {
                            val fill = read(4).array()
                            val block = ByteArray(blockSize) { i -> fill[i % 4] }
                            repeat(blocks) { raf.write(block) }
                        }
                        0xCAC3 -> raf.seek(raf.filePointer + size)
                        0xCAC4 -> read(4)
                        else -> error("Damaged sparse image")
                    }
                }
                raf.setLength(totalBlocks * blockSize)
            }
        }
        return out
    }

    private fun copy(input: InputStream, out: RandomAccessFile, bytes: Long) {
        val buffer = ByteArray(1 shl 16)
        var left = bytes
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw EOFException("The file is cut off")
            out.write(buffer, 0, n)
            left -= n
        }
    }
}
