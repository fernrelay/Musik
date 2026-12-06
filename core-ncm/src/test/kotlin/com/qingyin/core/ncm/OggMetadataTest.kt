package com.qingyin.core.ncm

import org.junit.Assert.assertEquals
import org.junit.Test

class OggMetadataTest {
    @Test
    fun parsesOpusIdentificationPacket() {
        val packet = ByteArray(19).apply {
            "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(this)
            this[8] = 1                  // version
            this[9] = 2                  // channels
            this[10] = 0x38; this[11] = 0x01 // pre-skip 312
            this[12] = 0x80.toByte(); this[13] = 0xBB.toByte(); this[14] = 0x00; this[15] = 0x00 // 48 kHz
        }
        val meta = AudioMetadataInspector.inspect(ByteArrayNcmSource(ogg(packet)), "voice.opus")
        assertEquals(NcmPayloadFormat.OPUS, meta.format)
        assertEquals(48_000, meta.sampleRate)
        assertEquals(2, meta.channels)
        assertEquals("voice", meta.title)
    }

    @Test
    fun parsesVorbisIdentificationPacket() {
        val packet = ByteArray(30).apply {
            this[0] = 1
            "vorbis".toByteArray(Charsets.US_ASCII).copyInto(this, 1)
            this[11] = 2                 // channels
            this[12] = 0x44; this[13] = 0xAC.toByte(); this[14] = 0x00; this[15] = 0x00 // 44100
        }
        val meta = AudioMetadataInspector.inspect(ByteArrayNcmSource(ogg(packet)), "track.ogg")
        assertEquals(NcmPayloadFormat.VORBIS, meta.format)
        assertEquals(44_100, meta.sampleRate)
        assertEquals(2, meta.channels)
    }

    private fun ogg(packet: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("OggS".toByteArray(Charsets.US_ASCII))
        out.write(0); out.write(2) // version, header type (BOS)
        repeat(8) { out.write(0) } // granule
        repeat(8) { out.write(0) } // serial + sequence
        repeat(4) { out.write(0) } // crc
        out.write(1)               // one segment
        out.write(packet.size and 0xff)
        out.write(packet)
        return out.toByteArray()
    }
}
