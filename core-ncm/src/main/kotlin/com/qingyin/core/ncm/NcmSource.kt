package com.qingyin.core.ncm

import java.io.Closeable
import java.io.RandomAccessFile

/** A seekable, read-only byte source. Implementations must not load the whole file. */
interface NcmRandomAccessSource : Closeable {
    val length: Long

    /** Returns -1 only when position is at or beyond EOF. */
    fun readAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int
}

class ByteArrayNcmSource(private val bytes: ByteArray) : NcmRandomAccessSource {
    override val length: Long = bytes.size.toLong()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int {
        require(position >= 0) { "position must be non-negative" }
        require(offset >= 0 && byteCount >= 0 && offset + byteCount <= buffer.size) {
            "invalid destination range"
        }
        if (position >= bytes.size) return -1
        val count = minOf(byteCount, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }

    override fun close() = Unit
}

class FileNcmSource(file: java.io.File) : NcmRandomAccessSource {
    private val randomAccessFile = RandomAccessFile(file, "r")
    override val length: Long = randomAccessFile.length()

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int {
        require(position >= 0) { "position must be non-negative" }
        require(offset >= 0 && byteCount >= 0 && offset + byteCount <= buffer.size) {
            "invalid destination range"
        }
        if (position >= length) return -1
        randomAccessFile.seek(position)
        return randomAccessFile.read(buffer, offset, minOf(byteCount.toLong(), length - position).toInt())
    }

    override fun close() = randomAccessFile.close()
}

internal fun NcmRandomAccessSource.readFullyAt(position: Long, byteCount: Int): ByteArray {
    require(byteCount >= 0) { "byteCount must be non-negative" }
    if (position < 0 || position + byteCount > length) {
        throw NcmFormatException("truncated NCM block at $position, requested $byteCount bytes")
    }
    val result = ByteArray(byteCount)
    var done = 0
    while (done < byteCount) {
        val n = readAt(position + done, result, done, byteCount - done)
        if (n <= 0) throw NcmFormatException("truncated NCM block at ${position + done}")
        done += n
    }
    return result
}
