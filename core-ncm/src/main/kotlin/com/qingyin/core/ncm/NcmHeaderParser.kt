package com.qingyin.core.ncm

import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class NcmFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

object NcmHeaderParser {
    private val magic = "CTENFDAM".toByteArray(StandardCharsets.US_ASCII)
    private val metadataPrefix = "163 key(Don't modify):".toByteArray(StandardCharsets.US_ASCII)
    private val musicPrefix = "music:".toByteArray(StandardCharsets.US_ASCII)
    private val coreKey = byteArrayOf(
        0x68, 0x7A, 0x48, 0x52, 0x41, 0x6D, 0x73, 0x6F,
        0x35, 0x6B, 0x49, 0x6E, 0x62, 0x61, 0x78, 0x57
    )
    private val metaKey = byteArrayOf(
        0x23, 0x31, 0x34, 0x6C, 0x6A, 0x6B, 0x5F, 0x21,
        0x5C, 0x5D, 0x26, 0x30, 0x55, 0x3C, 0x27, 0x28
    )

    private const val MAX_KEY_BLOCK = 1L * 1024L * 1024L
    private const val MAX_METADATA_BLOCK = 8L * 1024L * 1024L
    private const val MAX_COVER_BYTES = 128L * 1024L * 1024L

    fun parse(source: NcmRandomAccessSource): NcmContainer {
        if (source.length < 14) throw NcmFormatException("NCM file is shorter than its fixed header")
        val header = source.readFullyAt(0, 8)
        if (!header.contentEquals(magic)) throw NcmFormatException("invalid NCM magic")

        var cursor = 10L
        val keyLength = readLength(source, cursor, "key block")
        cursor += 4
        requireBoundedBlock(keyLength, MAX_KEY_BLOCK, "key block")
        val encryptedKey = source.readFullyAt(cursor, keyLength.toInt()).also { bytes ->
            for (i in bytes.indices) bytes[i] = (bytes[i].toInt() xor 0x64).toByte()
        }
        cursor += keyLength
        val musicKey = try {
            pkcs7Unpad(aesEcb(encryptedKey, coreKey, decrypt = true)).let { padded ->
                if (padded.size <= 17 || !padded.startsWith("neteasecloudmusic".toByteArray(StandardCharsets.US_ASCII))) throw NcmFormatException("NCM key block has no music key")
                padded.copyOfRange(17, padded.size)
            }
        } catch (e: Exception) {
            throw NcmFormatException("invalid NCM key block", e)
        }
        if (musicKey.isEmpty()) throw NcmFormatException("NCM key block has no music key")
        val keyBox = buildKeyBox(musicKey)

        val metadataLength = readLength(source, cursor, "metadata block")
        cursor += 4
        requireBoundedBlock(metadataLength, MAX_METADATA_BLOCK, "metadata block")
        val metadataRaw = source.readFullyAt(cursor, metadataLength.toInt())
        cursor += metadataLength
        val metadata = decodeMetadata(metadataRaw)

        val coverOffset: Long
        val coverLength: Long
        val reservedBytes: Int
        if (cursor == source.length) {
            coverOffset = cursor
            coverLength = 0
            reservedBytes = 0
        } else {
            if (source.length - cursor < 13) throw NcmFormatException("truncated cover header")
            cursor += 4 // CRC32; it is metadata integrity information, not audio.
            reservedBytes = 5
            cursor += 1 // image version
            val frameLength = readLength(source, cursor, "cover allocation")
            cursor += 4
            requireBoundedBlock(frameLength, MAX_COVER_BYTES, "cover allocation")
            coverLength = readLength(source, cursor, "cover")
            cursor += 4
            requireBoundedBlock(coverLength, MAX_COVER_BYTES, "cover")
            coverOffset = cursor
            if (coverLength > frameLength || coverOffset + frameLength > source.length) throw NcmFormatException("truncated cover block")
            cursor += frameLength
        }

        if (cursor > source.length) throw NcmFormatException("NCM payload offset exceeds file length")
        val payloadLength = source.length - cursor
        if (payloadLength <= 0) throw NcmFormatException("NCM has no audio payload")
        val preliminaryInfo = NcmContainerInfo(
            payloadOffset = cursor,
            payloadLength = payloadLength,
            coverOffset = coverOffset,
            coverLength = coverLength,
            reservedBytesAfterMetadata = reservedBytes,
            metadata = metadata,
            payloadFormat = NcmPayloadFormat.UNKNOWN
        )
        val preliminary = NcmContainer(source, preliminaryInfo, keyBox)
        val firstBytes = ByteArray(minOf(16L, payloadLength).toInt())
        preliminary.readPayloadAt(0, firstBytes, 0, firstBytes.size)
        val detectedFormat = detectPayloadFormat(firstBytes)
        return NcmContainer(source, preliminaryInfo.copy(payloadFormat = detectedFormat), keyBox)
    }

    private fun readLength(source: NcmRandomAccessSource, position: Long, name: String): Long {
        val bytes = source.readFullyAt(position, 4)
        val value = (bytes[0].toLong() and 0xff) or
            ((bytes[1].toLong() and 0xff) shl 8) or
            ((bytes[2].toLong() and 0xff) shl 16) or
            ((bytes[3].toLong() and 0xff) shl 24)
        if (value < 0) throw NcmFormatException("negative $name length")
        return value
    }

    private fun requireBoundedBlock(length: Long, max: Long, name: String) {
        if (length < 0 || length > max || length > Int.MAX_VALUE) {
            throw NcmFormatException("$name length $length exceeds safe bound $max")
        }
    }

    private fun decodeMetadata(raw: ByteArray): NcmMetadata {
        if (raw.isEmpty()) return NcmMetadata.EMPTY
        return try {
            val clear = raw.copyOf()
            for (i in clear.indices) clear[i] = (clear[i].toInt() xor 0x63).toByte()
            if (!clear.startsWith(metadataPrefix)) throw NcmFormatException("invalid metadata prefix")
            val base64 = clear.copyOfRange(metadataPrefix.size, clear.size)
                .toString(StandardCharsets.US_ASCII)
                .filterNot(Char::isWhitespace)
            val decrypted = pkcs7Unpad(aesEcb(Base64.getDecoder().decode(base64), metaKey, decrypt = true))
            if (!decrypted.startsWith(musicPrefix)) throw NcmFormatException("invalid metadata payload prefix")
            val json = decrypted.copyOfRange(musicPrefix.size, decrypted.size).toString(StandardCharsets.UTF_8)
            parseMetadataJson(json)
        } catch (e: NcmFormatException) {
            throw e
        } catch (e: Exception) {
            throw NcmFormatException("invalid NCM metadata block", e)
        }
    }

    private fun parseMetadataJson(json: String): NcmMetadata {
        fun stringValue(key: String): String? =
            Regex("\\\"$key\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"])*)\\\"")
                .find(json)?.groupValues?.get(1)?.replace("\\\"", "\"")

        val idMatch = Regex("\\\"musicId\\\"\\s*:\\s*(?:\\\"([^\\\"]+)\\\"|(\\d+))").find(json)
        val musicId = idMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toLongOrNull()
        val artist = Regex("\\\"artist\\\"\\s*:\\s*\\[\\s*\\[\\s*\\\"([^\\\"]*)\\\"")
            .find(json)?.groupValues?.get(1)
        return NcmMetadata(
            rawJson = json,
            musicId = musicId,
            title = stringValue("musicName"),
            artist = artist,
            album = stringValue("album"),
            declaredFormat = when (stringValue("format")?.lowercase()) {
                "flac" -> NcmPayloadFormat.FLAC
                "mp3" -> NcmPayloadFormat.MP3
                "wav" -> NcmPayloadFormat.WAV
                "ogg", "vorbis" -> NcmPayloadFormat.VORBIS
                "opus" -> NcmPayloadFormat.OPUS
                else -> NcmPayloadFormat.UNKNOWN
            }
        )
    }

    private fun buildKeyBox(musicKey: ByteArray): ByteArray {
        val box = ByteArray(256) { it.toByte() }
        var c = 0
        var lastByte = 0
        var keyOffset = 0
        for (i in 0 until 256) {
            val swap = box[i].toInt() and 0xff
            c = (swap + lastByte + (musicKey[keyOffset].toInt() and 0xff)) and 0xff
            keyOffset = (keyOffset + 1) % musicKey.size
            val temp = box[i]
            box[i] = box[c]
            box[c] = temp
            lastByte = c
        }
        return box
    }

    private fun aesEcb(data: ByteArray, key: ByteArray, decrypt: Boolean): ByteArray {
        if (data.isEmpty() || data.size % 16 != 0) throw NcmFormatException("AES block is not 16-byte aligned")
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun pkcs7Unpad(data: ByteArray): ByteArray {
        if (data.isEmpty()) throw NcmFormatException("empty padded block")
        val padding = data.last().toInt() and 0xff
        if (padding !in 1..16 || padding > data.size) throw NcmFormatException("invalid PKCS#7 padding")
        for (i in data.size - padding until data.size) {
            if ((data[i].toInt() and 0xff) != padding) throw NcmFormatException("invalid PKCS#7 padding")
        }
        return data.copyOf(data.size - padding)
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun detectPayloadFormat(bytes: ByteArray): NcmPayloadFormat = when {
        bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0x66, 0x4C, 0x61, 0x43)) ->
            NcmPayloadFormat.FLAC
        bytes.size >= 12 && bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
            bytes.copyOfRange(8, 12).contentEquals("WAVE".toByteArray()) -> NcmPayloadFormat.WAV
        bytes.size >= 3 && bytes.copyOfRange(0, 3).contentEquals(byteArrayOf(0x49, 0x44, 0x33)) ->
            NcmPayloadFormat.MP3
        bytes.size >= 2 && (bytes[0].toInt() and 0xff) == 0xff && (bytes[1].toInt() and 0xe0) == 0xe0 ->
            NcmPayloadFormat.MP3
        else -> NcmPayloadFormat.UNKNOWN
    }
}
