package com.qingyin.a306player.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PrecisionAudioSinkTest {
    @Test fun preserves24BitValuesAcrossPartialWritesAndFlush() {
        EqualizerRuntime.config=EqualizerConfig(false,IntArray(10),"flat")
        val received=mutableListOf<Float>()
        var calls=0
        val delegate=Proxy.newProxyInstance(AudioSink::class.java.classLoader,arrayOf(AudioSink::class.java)) { _,method,args ->
            when(method.name) {
                "configure" -> { assertEquals(C.ENCODING_PCM_FLOAT,(args!![0] as Format).pcmEncoding);null }
                "handleBuffer" -> {
                    val output=args!![0] as ByteBuffer
                    if(calls++==0) { received+=output.float;false }
                    else { while(output.hasRemaining()) received+=output.float;true }
                }
                else -> when(method.returnType) { java.lang.Boolean.TYPE -> false; java.lang.Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as AudioSink
        val sink=PrecisionAudioSink(delegate)
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(192000).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_24BIT).build(),0,null)
        val values=intArrayOf(-8388608,-1,0,1,1234567,8388607)
        fun pcm()=ByteBuffer.allocateDirect(values.size*3).order(ByteOrder.LITTLE_ENDIAN).apply {
            values.forEach { put(it.toByte());put((it shr 8).toByte());put((it shr 16).toByte()) };flip()
        }
        val input=pcm()
        assertFalse(sink.handleBuffer(input,0,1));assertEquals(0,input.position())
        assertTrue(sink.handleBuffer(input,0,1));assertFalse(input.hasRemaining())
        assertArrayEquals(values.map { it/8388608f }.toFloatArray(),received.toFloatArray(),0f)
        sink.flush();received.clear();calls=1
        assertTrue(sink.handleBuffer(pcm(),1000000,1))
        assertArrayEquals(values.map { it/8388608f }.toFloatArray(),received.toFloatArray(),0f)
    }

    @Test fun integerModePassesTheOriginalEncodingAndBuffer() {
        EqualizerRuntime.config=EqualizerConfig(false,IntArray(10),"flat")
        var configuredEncoding=-1
        var received: ByteBuffer?=null
        val delegate=Proxy.newProxyInstance(AudioSink::class.java.classLoader,arrayOf(AudioSink::class.java)) { _,method,args ->
            when(method.name) {
                "configure" -> { configuredEncoding=(args!![0] as Format).pcmEncoding; null }
                "handleBuffer" -> { received=args!![0] as ByteBuffer; true }
                else -> when(method.returnType) { java.lang.Boolean.TYPE -> false; java.lang.Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as AudioSink
        val sink=PrecisionAudioSink(delegate,floatOutput=false)
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(44100).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_16BIT).build(),0,null)
        assertEquals(C.ENCODING_PCM_16BIT,configuredEncoding)
        val input=ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN).apply { putShort(1);putShort(2);putShort(3);putShort(4);flip() }
        assertTrue(sink.handleBuffer(input,0,1))
        assertSame(input,received)
        EqualizerRuntime.config=EqualizerConfig(false,IntArray(10),"flat")
    }

    @Test fun benchmarkIe300At192KhzStereo() {
        val dsp=EqualizerDsp(192000,2,EqualizerSettings.IE300_REFERENCE_MB)
        var sum=0f
        repeat(192000) { i -> sum+=dsp.process((i%100)/100f,0);sum+=dsp.process((i%100)/100f,1) }
        val start=System.nanoTime()
        repeat(192000*5) { i -> sum+=dsp.process((i%100)/100f,0);sum+=dsp.process((i%100)/100f,1) }
        val ms=(System.nanoTime()-start)/1_000_000
        android.util.Log.i("QingyinTest","IE300 DSP 5 s stereo192k: ${ms} ms, checksum=$sum")
        assertTrue("DSP must run faster than real time",ms<5000)
    }
}
