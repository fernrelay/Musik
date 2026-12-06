package com.qingyin.core.ncm

import java.io.Closeable

enum class NcmPayloadFormat {
    FLAC,
    MP3,
    WAV,
    VORBIS,
    OPUS,
    UNKNOWN;

    val displayName: String
        get() = when (this) {
            FLAC -> "FLAC"
            MP3 -> "MP3"
            WAV -> "WAV"
            VORBIS -> "OGG Vorbis"
            OPUS -> "Opus"
            UNKNOWN -> "未知"
        }
}

data class NcmMetadata(
    val rawJson: String? = null,
    val musicId: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val declaredFormat: NcmPayloadFormat = NcmPayloadFormat.UNKNOWN
) {
    companion object {
        val EMPTY = NcmMetadata()
    }
}

data class NcmContainerInfo(
    val payloadOffset: Long,
    val payloadLength: Long,
    val coverOffset: Long,
    val coverLength: Long,
    val reservedBytesAfterMetadata: Int,
    val metadata: NcmMetadata,
    val payloadFormat: NcmPayloadFormat
)

class NcmContainer internal constructor(
    private val source: NcmRandomAccessSource,
    val info: NcmContainerInfo,
    private val keyBox: ByteArray
) : Closeable {
    private val stream = ByteArray(256) { keyStreamByte(it.toLong()).toByte() }
    val payloadLength: Long get() = info.payloadLength

    fun openReader(): NcmRandomAccessReader = NcmRandomAccessReader(this)

    fun readPayloadAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int {
        require(position >= 0) { "position must be non-negative" }
        require(offset >= 0 && byteCount >= 0 && offset + byteCount <= buffer.size) {
            "invalid destination range"
        }
        if (position >= payloadLength || byteCount == 0) return if (byteCount == 0) 0 else -1
        val count = minOf(byteCount.toLong(), payloadLength - position).toInt()
        val n = source.readAt(info.payloadOffset + position, buffer, offset, count)
        if (n <= 0) throw NcmFormatException("unexpected EOF in encrypted audio at $position")
        for (i in 0 until n) {
            buffer[offset + i] = (buffer[offset + i].toInt() xor stream[((position + i) and 255).toInt()].toInt()).toByte()
        }
        return n
    }

    fun payloadSource(): NcmRandomAccessSource = object : NcmRandomAccessSource {
        override val length: Long = payloadLength

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int =
            readPayloadAt(position, buffer, offset, byteCount)

        override fun close() = Unit
    }

    private fun keyStreamByte(position: Long): Int {
        val j = ((position + 1L) and 0xffL).toInt()
        val first = keyBox[j]
        val index = (first + j) and 0xff
        return keyBox[(first + keyBox[index]) and 0xff].toInt() and 0xff
    }

    override fun close() = source.close()
}

class NcmRandomAccessReader internal constructor(private val container: NcmContainer) : Closeable {
    var position: Long = 0
        private set

    fun seek(newPosition: Long) {
        if (newPosition < 0 || newPosition > container.payloadLength) {
            throw NcmFormatException("logical seek outside audio payload: $newPosition")
        }
        position = newPosition
    }

    fun read(buffer: ByteArray, offset: Int = 0, byteCount: Int = buffer.size - offset): Int {
        val n = container.readPayloadAt(position, buffer, offset, byteCount)
        if (n > 0) position += n
        return n
    }

    fun readAt(logicalPosition: Long, buffer: ByteArray, offset: Int = 0, byteCount: Int = buffer.size - offset): Int {
        return container.readPayloadAt(logicalPosition, buffer, offset, byteCount)
    }

    override fun close() = Unit
}
