package com.qingyin.core.ncm

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class AudioMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val format: NcmPayloadFormat = NcmPayloadFormat.UNKNOWN,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    val bitrateKbps: Int? = null,
    val durationMs: Long? = null
)

object AudioMetadataInspector {
    fun inspect(source: NcmRandomAccessSource, fileName: String? = null, hint: AudioMetadata? = null): AudioMetadata {
        val prefix = ByteArray(minOf(128L, source.length).toInt())
        readAtMost(source, 0, prefix)
        return when {
            prefix.size >= 4 && prefix.copyOfRange(0, 4).contentEquals(byteArrayOf(0x66, 0x4C, 0x61, 0x43)) ->
                inspectFlac(source, fileName, hint)
            prefix.size >= 12 && prefix.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
                prefix.copyOfRange(8, 12).contentEquals("WAVE".toByteArray()) ->
                inspectWav(source, fileName, hint)
            prefix.size >= 4 && prefix.copyOfRange(0, 4).contentEquals("OggS".toByteArray()) ->
                inspectOgg(prefix, fileName, hint)
            prefix.size >= 3 && prefix.copyOfRange(0, 3).contentEquals(byteArrayOf(0x49, 0x44, 0x33)) ->
                inspectMp3(source, fileName, hint)
            prefix.size >= 2 && (prefix[0].toInt() and 0xff) == 0xff && (prefix[1].toInt() and 0xe0) == 0xe0 ->
                inspectMp3(source, fileName, hint)
            else -> hint ?: AudioMetadata(title = fallbackTitle(fileName))
        }
    }

    /** Ogg Vorbis / Opus identification packets. Opus always decodes at 48 kHz. */
    private fun inspectOgg(prefix: ByteArray, fileName: String?, hint: AudioMetadata?): AudioMetadata {
        val opus = prefix.indexOf("OpusHead".toByteArray(StandardCharsets.US_ASCII))
        if (opus >= 0 && opus + 16 <= prefix.size) {
            val channels = prefix[opus + 9].toInt() and 0xff
            return AudioMetadata(
                hint?.title ?: fallbackTitle(fileName), hint?.artist, hint?.album, NcmPayloadFormat.OPUS,
                48_000, null, channels.takeIf { it > 0 }, null, null
            )
        }
        val vorbis = prefix.indexOf("vorbis".toByteArray(StandardCharsets.US_ASCII))
        if (vorbis >= 0 && vorbis + 15 <= prefix.size) {
            val channels = prefix[vorbis + 10].toInt() and 0xff
            val sampleRate = littleEndianInt(prefix, vorbis + 11).takeIf { it > 0 }
            return AudioMetadata(
                hint?.title ?: fallbackTitle(fileName), hint?.artist, hint?.album, NcmPayloadFormat.VORBIS,
                sampleRate, null, channels.takeIf { it > 0 }, null, null
            )
        }
        return hint ?: AudioMetadata(title = fallbackTitle(fileName))
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > size) return -1
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    /** RIFF/WAVE PCM. Chunks are bounded and only the header area is read, never the payload. */
    private fun inspectWav(source: NcmRandomAccessSource, fileName: String?, hint: AudioMetadata?): AudioMetadata {
        var channels: Int? = null
        var sampleRate: Int? = null
        var bits: Int? = null
        var byteRate = 0L
        var dataBytes = 0L
        var cursor = 12L
        var chunks = 0
        while (cursor + 8 <= source.length && chunks++ < 64 && cursor < 1_048_576) {
            val header = source.readFullyAt(cursor, 8)
            val id = String(header, 0, 4, StandardCharsets.US_ASCII)
            val size = (header[4].toLong() and 0xff) or
                ((header[5].toLong() and 0xff) shl 8) or
                ((header[6].toLong() and 0xff) shl 16) or
                ((header[7].toLong() and 0xff) shl 24)
            if (size < 0 || size > 64L * 1024 * 1024) break
            val payload = cursor + 8L
            when (id) {
                "fmt " -> if (size >= 16 && payload + 16 <= source.length) {
                    val f = source.readFullyAt(payload, 16)
                    channels = (f[2].toInt() and 0xff) or ((f[3].toInt() and 0xff) shl 8)
                    sampleRate = (f[4].toInt() and 0xff) or ((f[5].toInt() and 0xff) shl 8) or
                        ((f[6].toInt() and 0xff) shl 16) or ((f[7].toInt() and 0xff) shl 24)
                    byteRate = (f[8].toLong() and 0xff) or ((f[9].toLong() and 0xff) shl 8) or
                        ((f[10].toLong() and 0xff) shl 16) or ((f[11].toLong() and 0xff) shl 24)
                    bits = (f[14].toInt() and 0xff) or ((f[15].toInt() and 0xff) shl 8)
                }
                "data" -> {
                    dataBytes = size
                    if (payload + size > source.length) dataBytes = source.length - payload
                }
            }
            cursor = payload + size + (size and 1L)
        }
        val duration = if (byteRate > 0 && dataBytes > 0) dataBytes * 1000 / byteRate else null
        val bitrate = if (byteRate > 0) ((byteRate * 8) / 1000).toInt() else null
        return AudioMetadata(
            hint?.title ?: fallbackTitle(fileName), hint?.artist, hint?.album, NcmPayloadFormat.WAV,
            sampleRate?.takeIf { it > 0 }, bits?.takeIf { it > 0 }, channels?.takeIf { it > 0 }, bitrate, duration
        )
    }

    private fun inspectFlac(source: NcmRandomAccessSource, fileName: String?, hint: AudioMetadata?): AudioMetadata {
        var cursor = 4L
        var title: String? = hint?.title
        var artist: String? = hint?.artist
        var album: String? = hint?.album
        var sampleRate: Int? = null
        var channels: Int? = null
        var bits: Int? = null
        var totalSamples = 0L
        var last = false
        var blocks = 0
        while (!last && cursor + 4 <= source.length && blocks++ < 128) {
            val header = source.readFullyAt(cursor, 4)
            last = (header[0].toInt() and 0x80) != 0
            val type = header[0].toInt() and 0x7f
            val blockLength = ((header[1].toInt() and 0xff) shl 16) or
                ((header[2].toInt() and 0xff) shl 8) or
                (header[3].toInt() and 0xff)
            if (blockLength > 16 * 1024 * 1024 || cursor + 4L + blockLength > source.length) break
            if (type == 0 && blockLength >= 34) {
                val streamInfo = source.readFullyAt(cursor + 4, 34)
                sampleRate = ((streamInfo[10].toInt() and 0xff) shl 12) or
                    ((streamInfo[11].toInt() and 0xff) shl 4) or
                    ((streamInfo[12].toInt() and 0xff) ushr 4)
                channels = (((streamInfo[12].toInt() and 0x0e) ushr 1) + 1)
                bits = (((streamInfo[12].toInt() and 0x01) shl 4) or
                    ((streamInfo[13].toInt() and 0xf0) ushr 4)) + 1
                totalSamples = ((streamInfo[13].toLong() and 0x0f) shl 32) or
                    ((streamInfo[14].toLong() and 0xff) shl 24) or
                    ((streamInfo[15].toLong() and 0xff) shl 16) or
                    ((streamInfo[16].toLong() and 0xff) shl 8) or
                    (streamInfo[17].toLong() and 0xff)
            } else if (type == 4 && blockLength <= 4 * 1024 * 1024) {
                val comments = parseVorbisComments(source.readFullyAt(cursor + 4, blockLength))
                title = title ?: comments["TITLE"]
                artist = artist ?: comments["ARTIST"]
                album = album ?: comments["ALBUM"]
            }
            cursor += 4L + blockLength
        }
        val duration = if (sampleRate != null && sampleRate > 0 && totalSamples > 0) totalSamples * 1000L / sampleRate!! else null
        return AudioMetadata(title ?: fallbackTitle(fileName), artist, album, NcmPayloadFormat.FLAC, sampleRate, bits, channels, null, duration)
    }

    private fun parseVorbisComments(bytes: ByteArray): Map<String, String> {
        if (bytes.size < 8) return emptyMap()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLength = buffer.int
        if (vendorLength < 0 || vendorLength > buffer.remaining()) return emptyMap()
        buffer.position(buffer.position() + vendorLength)
        if (buffer.remaining() < 4) return emptyMap()
        val count = buffer.int
        if (count < 0 || count > 100_000) return emptyMap()
        val result = linkedMapOf<String, String>()
        repeat(count) {
            if (buffer.remaining() < 4) return@repeat
            val length = buffer.int
            if (length < 0 || length > buffer.remaining()) return@repeat
            val value = ByteArray(length)
            buffer.get(value)
            val text = value.toString(StandardCharsets.UTF_8)
            val split = text.indexOf('=')
            if (split > 0) result.putIfAbsent(text.substring(0, split).uppercase(), text.substring(split + 1))
        }
        return result
    }

    private fun inspectMp3(source: NcmRandomAccessSource, fileName: String?, hint: AudioMetadata?): AudioMetadata {
        var cursor = 0L
        var title = hint?.title
        var artist = hint?.artist
        var album = hint?.album
        if (source.length >= 10) {
            val header = source.readFullyAt(0, 10)
            if (header.copyOfRange(0, 3).contentEquals(byteArrayOf(0x49, 0x44, 0x33))) {
                val size = ((header[6].toInt() and 0x7f) shl 21) or
                    ((header[7].toInt() and 0x7f) shl 14) or
                    ((header[8].toInt() and 0x7f) shl 7) or
                    (header[9].toInt() and 0x7f)
                cursor = minOf(source.length, 10L + size + if ((header[5].toInt() and 0x10) != 0) 10 else 0)
                if (size <= 16 * 1024 * 1024 && cursor >= 10) {
                    val tagBytes = source.readFullyAt(10, (cursor - 10).toInt())
                    val tags = parseId3(tagBytes, if ((header[3].toInt() and 0xff) >= 3) header[3].toInt() and 0xff else 2)
                    title = title ?: tags["TIT2"]
                    artist = artist ?: tags["TPE1"]
                    album = album ?: tags["TALB"]
                }
            }
        }
        val frame = findMp3Frame(source, cursor)
        val sampleRate = frame?.sampleRate
        val bitrate = frame?.bitrateKbps
        val channels = frame?.channels
        val duration = if (bitrate != null && bitrate > 0) (source.length - cursor).coerceAtLeast(0L) * 8L / bitrate else null
        return AudioMetadata(title ?: fallbackTitle(fileName), artist, album, NcmPayloadFormat.MP3, sampleRate, null, channels, bitrate, duration)
    }

    private data class Mp3Frame(val sampleRate: Int, val bitrateKbps: Int, val channels: Int)

    private fun findMp3Frame(source: NcmRandomAccessSource, start: Long): Mp3Frame? {
        val bytes = ByteArray(minOf(64L * 1024, (source.length - start).coerceAtLeast(0)).toInt())
        if (bytes.isEmpty()) return null
        readAtMost(source, start, bytes)
        for (i in 0..bytes.size - 4) {
            val header = ((bytes[i].toInt() and 0xff) shl 24) or
                ((bytes[i + 1].toInt() and 0xff) shl 16) or
                ((bytes[i + 2].toInt() and 0xff) shl 8) or
                (bytes[i + 3].toInt() and 0xff)
            if ((header ushr 21) and 0x7ff != 0x7ff) continue
            val version = (header ushr 19) and 0x3
            val layer = (header ushr 17) and 0x3
            val bitrateIndex = (header ushr 12) and 0xf
            val sampleIndex = (header ushr 10) and 0x3
            if (version == 1 || layer != 1 || bitrateIndex == 0 || bitrateIndex == 15 || sampleIndex == 3) continue
            val versionGroup = if (version == 3) 0 else 1
            val bitrates = if (versionGroup == 0) intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
            else intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
            val baseRates = intArrayOf(44100, 48000, 32000)
            val rate = (baseRates[sampleIndex] shr if (version == 2) 1 else if (version == 0) 2 else 0)
            return Mp3Frame(rate, bitrates[bitrateIndex], if (((header ushr 6) and 0x3) == 3) 1 else 2)
        }
        return null
    }

    private fun parseId3(bytes: ByteArray, version: Int): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var cursor = 0
        while (cursor + 10 <= bytes.size) {
            val id = String(bytes, cursor, 4, StandardCharsets.ISO_8859_1)
            if (id.all { it == '\u0000' }) break
            val size = if (version >= 4) {
                (bytes[cursor + 4].toInt() and 0x7f shl 21) or
                    (bytes[cursor + 5].toInt() and 0x7f shl 14) or
                    (bytes[cursor + 6].toInt() and 0x7f shl 7) or
                    (bytes[cursor + 7].toInt() and 0x7f)
            } else {
                ((bytes[cursor + 4].toInt() and 0xff) shl 24) or
                    ((bytes[cursor + 5].toInt() and 0xff) shl 16) or
                    ((bytes[cursor + 6].toInt() and 0xff) shl 8) or
                    (bytes[cursor + 7].toInt() and 0xff)
            }
            if (size <= 0 || cursor + 10 + size > bytes.size) break
            if (id == "TIT2" || id == "TPE1" || id == "TALB") {
                val payload = bytes.copyOfRange(cursor + 10, cursor + 10 + size)
                result[id] = decodeId3Text(payload)
            }
            cursor += 10 + size
        }
        return result
    }

    private fun decodeId3Text(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val charset = when (payload[0].toInt() and 0xff) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return payload.copyOfRange(1, payload.size).toString(charset).trim('\u0000', ' ')
    }

    private fun readAtMost(source: NcmRandomAccessSource, position: Long, buffer: ByteArray) {
        var done = 0
        while (done < buffer.size) {
            val n = source.readAt(position + done, buffer, done, buffer.size - done)
            if (n <= 0) break
            done += n
        }
    }

    private fun fallbackTitle(fileName: String?): String? = fileName?.substringBeforeLast('.', fileName)
}
