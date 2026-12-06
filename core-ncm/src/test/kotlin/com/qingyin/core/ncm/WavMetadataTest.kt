package com.qingyin.core.ncm

import org.junit.Assert.assertEquals
import org.junit.Test

class WavMetadataTest {
    @Test
    fun parsesPcmWaveHeaderAndDuration() {
        val meta = AudioMetadataInspector.inspect(ByteArrayNcmSource(wav(44_100 * 2 * 2)), "track.wav")
        assertEquals(NcmPayloadFormat.WAV, meta.format)
        assertEquals(44_100, meta.sampleRate)
        assertEquals(16, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(1_000L, meta.durationMs)
        assertEquals("track", meta.title)
    }

    @Test
    fun truncatedWaveDoesNotReadOutsideFile() {
        val bytes = wav(1_024).copyOf(20)
        val meta = AudioMetadataInspector.inspect(ByteArrayNcmSource(bytes), "cut.wav")
        assertEquals(NcmPayloadFormat.WAV, meta.format)
        assertEquals(null, meta.durationMs)
    }

    private fun wav(pcmBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun le16(value: Int) {
            out.write(value and 0xff)
            out.write((value ushr 8) and 0xff)
        }
        fun le32(value: Int) {
            out.write(value and 0xff)
            out.write((value ushr 8) and 0xff)
            out.write((value ushr 16) and 0xff)
            out.write((value ushr 24) and 0xff)
        }
        out.write("RIFF".toByteArray(Charsets.US_ASCII)); le32(36 + pcmBytes)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII)); le32(16); le16(1); le16(2)
        le32(44_100); le32(44_100 * 4); le16(4); le16(16)
        out.write("data".toByteArray(Charsets.US_ASCII)); le32(pcmBytes)
        repeat(pcmBytes) { out.write(0) }
        return out.toByteArray()
    }
}
