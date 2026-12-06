package com.qingyin.core.ncm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class NcmCoreTest {
    @Test fun lyricHighlightUsesWordTimingAndLineOnlyFallback() {
        val doc = LrcParser.parse("[00:01.00]<00:01.00>清风<00:04.00>入窗\n[00:07.00]夜色渐深")
        val first = doc.lines.first()
        assertEquals("清风入窗", first.text)
        assertEquals(.25f, first.sungFraction(2500, 7000), .001f)
        assertEquals(.5f, first.sungFraction(4000, 7000), .001f)
        assertEquals(1f, first.sungFraction(8000, 7000), .001f)
        assertEquals(.5f, doc.lines[1].sungFraction(8500, 10000), .001f)
    }

    @Test
    fun parsesMetadataCoverReserveAndPayloadFormat() {
        val fixture = Fixture.create(
            audio = byteArrayOf(0x66, 0x4c, 0x61, 0x43) + ByteArray(700) { (it * 31).toByte() },
            cover = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x01, 0x02, 0x03)
        )
        val source = ByteArrayNcmSource(fixture.bytes)
        val container = NcmHeaderParser.parse(source)
        assertEquals(9001L, container.info.metadata.musicId)
        assertEquals("中文_日本語_한국어", container.info.metadata.title)
        assertEquals("歌手", container.info.metadata.artist)
        assertEquals(NcmPayloadFormat.FLAC, container.info.payloadFormat)
        assertEquals(5L, container.info.coverLength)
        assertEquals(5, container.info.reservedBytesAfterMetadata)
        assertEquals(fixture.audio.size.toLong(), container.payloadLength)
        container.close()
    }

    @Test
    fun skipsAllocatedCoverPadding() {
        val audio = "fLaC".toByteArray() + ByteArray(1024) { it.toByte() }
        val fixture = Fixture.create(audio, cover = byteArrayOf(1, 2, 3), padding = 4096)
        val container = NcmHeaderParser.parse(ByteArrayNcmSource(fixture.bytes))
        assertEquals(audio.size.toLong(), container.payloadLength)
        val actual = ByteArray(audio.size)
        container.readPayloadAt(0, actual, 0, actual.size)
        assertArrayEquals(audio, actual)
        assertArrayEquals(audio, referenceDecode(fixture.bytes, 0, audio.size))
    }

    @Test
    fun mp3DurationUsesMilliseconds() {
        val audio = ByteArray(16000)
        byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64).copyInto(audio)
        assertEquals(1000L, AudioMetadataInspector.inspect(ByteArrayNcmSource(audio)).durationMs)
    }

    @Test
    fun independentReferenceMatchesAbsoluteRandomReadsAcross256Boundaries() {
        val audio = ByteArray(900) { index -> ((index * 73) xor (index ushr 2)).toByte() }
        audio[0] = 0x49
        audio[1] = 0x44
        audio[2] = 0x33
        val fixture = Fixture.create(audio = audio, metadata = null, cover = ByteArray(0))
        val expected = referenceDecode(fixture.bytes, 0, audio.size)
        assertArrayEquals(audio, expected)

        val container = NcmHeaderParser.parse(ByteArrayNcmSource(fixture.bytes))
        val reader = container.openReader()
        val output = ByteArray(audio.size)
        var position = 0
        val irregularReads = intArrayOf(1, 254, 1, 2, 257, 3, 128, 255, 1, 97)
        var patternIndex = 0
        while (position < output.size) {
            val requested = minOf(irregularReads[patternIndex++ % irregularReads.size], output.size - position)
            reader.seek(position.toLong())
            val read = reader.read(output, position, requested)
            assertEquals(requested, read)
            position += read
        }
        assertArrayEquals(expected, output)

        for (boundary in intArrayOf(0, 1, 255, 256, 257, 511, 899)) {
            val count = minOf(7, audio.size - boundary)
            val actual = ByteArray(count)
            val read = reader.readAt(boundary.toLong(), actual)
            assertEquals(count, read)
            assertArrayEquals(expected.copyOfRange(boundary, boundary + count), actual)
        }
        reader.seek(audio.size.toLong())
        assertEquals(-1, reader.read(ByteArray(1)))
        container.close()
    }

    @Test
    fun rejectsBadMagicAndTruncatedCoverInsteadOfReadingPastBounds() {
        val fixture = Fixture.create(
            audio = byteArrayOf(0x66, 0x4c, 0x61, 0x43, 1, 2, 3),
            cover = byteArrayOf(1, 2, 3, 4)
        )
        val badMagic = fixture.bytes.copyOf()
        badMagic[0] = 0
        assertFails<NcmFormatException> { NcmHeaderParser.parse(ByteArrayNcmSource(badMagic)) }

        val truncated = fixture.bytes.copyOf(fixture.coverOffset + fixture.cover.size - 1)
        assertFails<NcmFormatException> { NcmHeaderParser.parse(ByteArrayNcmSource(truncated)) }

        val hugeKey = fixture.bytes.copyOf()
        writeIntLe(hugeKey, 10, 0x7fffffff)
        assertFails<NcmFormatException> { NcmHeaderParser.parse(ByteArrayNcmSource(hugeKey)) }
    }

    @Test
    fun parsesLrcPrecisionOffsetAndDuplicateTimestampsWithoutOverwritingLines() {
        val text = "\uFEFF[offset:-100]\n[ar:歌手]\n[00:01.2][00:01.234]原文\n[00:01.234]翻译\n[00:02.000]结尾"
        val document = LrcParser.parse(text.toByteArray(StandardCharsets.UTF_8))
        assertEquals(-100L, document.offsetMs)
        assertEquals("歌手", document.metadata["ar"])
        assertEquals(4, document.lines.size)
        assertEquals(1100L, document.lines[0].timestampMs)
        assertEquals(1134L, document.lines[1].timestampMs)
        assertEquals("原文", document.lines[1].text)
        assertEquals("翻译", document.lines[2].text)
        assertEquals(2, document.lineIndexAt(1200))
    }

    @Test
    fun inspectsFlacStreamInfoAndMp3FrameWithoutInventingMp3BitDepth() {
        val flac = minimalFlac(192000, 2, 24, 192000)
        val flacMetadata = AudioMetadataInspector.inspect(ByteArrayNcmSource(flac), "中文.日文.한국어.flac")
        assertEquals(NcmPayloadFormat.FLAC, flacMetadata.format)
        assertEquals(192000, flacMetadata.sampleRate)
        assertEquals(24, flacMetadata.bitDepth)
        assertEquals(2, flacMetadata.channels)

        val mp3 = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) + ByteArray(1000)
        val mp3Metadata = AudioMetadataInspector.inspect(ByteArrayNcmSource(mp3), "长文件名.mp3")
        assertEquals(NcmPayloadFormat.MP3, mp3Metadata.format)
        assertEquals(44100, mp3Metadata.sampleRate)
        assertEquals(128, mp3Metadata.bitrateKbps)
        assertEquals(null, mp3Metadata.bitDepth)
        assertEquals("长文件名", mp3Metadata.title)
    }

    @Test
    fun inspectsReadOnlyDirectoryWhenExplicitlyProvided() {
        val rootPath = System.getProperty("qingyin.sampleDir").orEmpty()
        if (rootPath.isBlank()) return
        val root = File(rootPath)
        assertTrue("sample directory must exist", root.isDirectory)
        val files = Files.walk(root.toPath()).use { stream -> stream.filter { Files.isRegularFile(it) }.map { it.toFile() }.toList() }
        val audioFiles = files.filter { it.extension.lowercase() in setOf("flac", "mp3", "ncm") }
        val counts = audioFiles.groupingBy { it.extension.lowercase() }.eachCount()
        var ncmFlac = 0
        var ncmMp3 = 0
        var ncmMusicId = 0
        var ncmWithCover = 0
        var parsedLrc = 0
        var cjkOrLongName = 0
        audioFiles.forEach { file ->
            if (file.name.length >= 35 || file.name.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' || it in '\uac00'..'\ud7af' }) cjkOrLongName++
            FileNcmSource(file).use { source ->
                if (file.extension.equals("ncm", ignoreCase = true)) {
                    val container = NcmHeaderParser.parse(source)
                    if (container.info.metadata.musicId != null) ncmMusicId++
                    if (container.info.coverLength > 0) ncmWithCover++
                    when (container.info.payloadFormat) {
                        NcmPayloadFormat.FLAC -> ncmFlac++
                        NcmPayloadFormat.MP3 -> ncmMp3++
                        NcmPayloadFormat.WAV -> Unit
                        NcmPayloadFormat.VORBIS -> Unit
                        NcmPayloadFormat.OPUS -> Unit
                        NcmPayloadFormat.UNKNOWN -> Unit
                    }
                    AudioMetadataInspector.inspect(container.payloadSource(), file.name, AudioMetadata(
                        title = container.info.metadata.title,
                        artist = container.info.metadata.artist,
                        album = container.info.metadata.album,
                        format = container.info.payloadFormat
                    ))
                } else {
                    AudioMetadataInspector.inspect(source, file.name)
                }
            }
        }
        files.filter { it.extension.equals("lrc", ignoreCase = true) }.forEach { LrcParser.parse(it.readBytes()); parsedLrc++ }
        println("REAL_SAMPLE_COUNTS audio=${audioFiles.size} extensions=$counts ncmFlac=$ncmFlac ncmMp3=$ncmMp3 ncmMusicId=$ncmMusicId ncmCover=$ncmWithCover lrc=$parsedLrc cjkOrLong=$cjkOrLongName")
        assertEquals(770, audioFiles.size)
        assertEquals(599, counts["ncm"])
        assertEquals(117, counts["flac"])
        assertEquals(54, counts["mp3"])
        assertEquals(576, ncmFlac)
        assertEquals(23, ncmMp3)
        assertEquals(599, ncmMusicId)
        assertEquals(599, ncmWithCover)
        assertEquals(732, parsedLrc)
    }

    private fun minimalFlac(sampleRate: Int, channels: Int, bits: Int, samples: Long): ByteArray {
        val streamInfo = ByteArray(34)
        val packed = (sampleRate.toLong() shl 44) or
            ((channels - 1).toLong() shl 41) or
            ((bits - 1).toLong() shl 36) or samples
        ByteBuffer.wrap(streamInfo, 10, 8).order(ByteOrder.BIG_ENDIAN).putLong(packed)
        return byteArrayOf(0x66, 0x4c, 0x61, 0x43, 0x80.toByte(), 0, 0, 34) + streamInfo
    }

    private inline fun <reified T : Throwable> assertFails(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return
            throw AssertionError("expected ${T::class.java.name}, got ${error::class.java.name}", error)
        }
        throw AssertionError("expected ${T::class.java.name}")
    }

    private data class Fixture(val bytes: ByteArray, val audio: ByteArray, val cover: ByteArray, val coverOffset: Int) {
        companion object {
            fun create(audio: ByteArray, metadata: String? = "default", cover: ByteArray, padding: Int = 0): Fixture {
                val musicKey = "fixture-key-1234".toByteArray(StandardCharsets.US_ASCII)
                val encryptedKey = NcmCoreTest.xor(NcmCoreTest.aesEncrypt(NcmCoreTest.pad("neteasecloudmusic".toByteArray(StandardCharsets.US_ASCII) + musicKey), NcmCoreTest.CORE_KEY), 0x64)
                val metadataBlock = if (metadata == null) ByteArray(0) else {
                    val json = "{\"musicId\":\"9001\",\"musicName\":\"中文_日本語_한국어\",\"artist\":[[\"歌手\",\"1\"]],\"album\":\"专辑\",\"format\":\"flac\"}"
                    val encrypted = NcmCoreTest.aesEncrypt(NcmCoreTest.pad("music:".toByteArray(StandardCharsets.US_ASCII) + json.toByteArray(StandardCharsets.UTF_8)), NcmCoreTest.META_KEY)
                    NcmCoreTest.xor("163 key(Don't modify):".toByteArray(StandardCharsets.US_ASCII) + Base64.getEncoder().encode(encrypted), 0x63)
                }
                val keyBox = NcmCoreTest.referenceKeyBox(musicKey)
                val encryptedAudio = ByteArray(audio.size) { index ->
                    (audio[index].toInt() xor NcmCoreTest.referenceKeyStream(keyBox, index.toLong())).toByte()
                }
                val output = ByteArrayOutputStream()
                output.write("CTENFDAM".toByteArray(StandardCharsets.US_ASCII))
                output.write(byteArrayOf(0x01, 0x70))
                NcmCoreTest.writeIntLe(output, encryptedKey.size)
                output.write(encryptedKey)
                NcmCoreTest.writeIntLe(output, metadataBlock.size)
                output.write(metadataBlock)
                output.write(byteArrayOf(0, 0, 0, 0))
                output.write(1)
                NcmCoreTest.writeIntLe(output, cover.size + padding)
                NcmCoreTest.writeIntLe(output, cover.size)
                val coverOffset = output.size()
                output.write(cover)
                output.write(ByteArray(padding))
                output.write(encryptedAudio)
                return Fixture(output.toByteArray(), audio, cover, coverOffset)
            }
        }
    }

    private fun referenceDecode(bytes: ByteArray, position: Int, count: Int): ByteArray {
        var cursor = 10
        val keyLength = readIntLe(bytes, cursor); cursor += 4
        val encryptedKey = bytes.copyOfRange(cursor, cursor + keyLength); cursor += keyLength
        val keyPlain = unpad(aesDecrypt(xor(encryptedKey, 0x64), CORE_KEY))
        val keyBox = referenceKeyBox(keyPlain.copyOfRange(17, keyPlain.size))
        val metadataLength = readIntLe(bytes, cursor); cursor += 4 + metadataLength
        cursor += 4 + 1
        val frameLength = readIntLe(bytes, cursor); cursor += 8 + frameLength
        return ByteArray(count) { index ->
            val absolute = position + index
            (bytes[cursor + absolute].toInt() xor referenceKeyStream(keyBox, absolute.toLong())).toByte()
        }
    }

    companion object {
        private fun referenceKeyBox(key: ByteArray): ByteArray {
        val box = ByteArray(256) { it.toByte() }
        var c = 0
        var last = 0
        var offset = 0
        repeat(256) { i ->
            val swap = box[i].toInt() and 0xff
            c = (swap + last + (key[offset].toInt() and 0xff)) and 0xff
            offset = (offset + 1) % key.size
            val temp = box[i]
            box[i] = box[c]
            box[c] = temp
            last = c
        }
        return box
    }

    private fun referenceKeyStream(box: ByteArray, position: Long): Int {
        val j = ((position + 1) and 0xff).toInt()
        val first = box[j].toInt() and 0xff
        return box[(first + (box[(first + j) and 0xff].toInt() and 0xff)) and 0xff].toInt() and 0xff
    }

        private fun aesEncrypt(data: ByteArray, key: ByteArray): ByteArray = aes(data, key, false)
    private fun aesDecrypt(data: ByteArray, key: ByteArray): ByteArray = aes(data, key, true)
    private fun aes(data: ByteArray, key: ByteArray, decrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun pad(data: ByteArray): ByteArray {
        val padding = 16 - (data.size % 16)
        return data + ByteArray(padding) { padding.toByte() }
    }

    private fun unpad(data: ByteArray): ByteArray {
        val padding = data.last().toInt() and 0xff
        return data.copyOf(data.size - padding)
    }

    private fun xor(data: ByteArray, value: Int): ByteArray = ByteArray(data.size) { i ->
        (data[i].toInt() xor value).toByte()
    }

    private fun writeIntLe(output: ByteArrayOutputStream, value: Int) {
        output.write(byteArrayOf(value.toByte(), (value ushr 8).toByte(), (value ushr 16).toByte(), (value ushr 24).toByte()))
    }

    private fun writeIntLe(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
        bytes[offset + 2] = (value ushr 16).toByte()
        bytes[offset + 3] = (value ushr 24).toByte()
    }

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

        private val CORE_KEY = byteArrayOf(
            0x68, 0x7A, 0x48, 0x52, 0x41, 0x6D, 0x73, 0x6F,
            0x35, 0x6B, 0x49, 0x6E, 0x62, 0x61, 0x78, 0x57
        )
        private val META_KEY = byteArrayOf(
            0x23, 0x31, 0x34, 0x6C, 0x6A, 0x6B, 0x5F, 0x21,
            0x5C, 0x5D, 0x26, 0x30, 0x55, 0x3C, 0x27, 0x28
        )
    }
}
