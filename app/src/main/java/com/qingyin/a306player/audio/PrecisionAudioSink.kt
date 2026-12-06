package com.qingyin.a306player.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Converts integer PCM directly to float; 16/24-bit samples are exactly representable.
 * Keeps the pending output until the delegate consumes it, including partial AudioTrack writes.
 *
 * With floatOutput=false the sink is a true pass-through: the delegate is configured with the
 * decoder's own PCM format and the app applies no EQ/conversion. This is the "integer" mode;
 * it is chosen at service start because AudioSink formats are fixed at configure() time. */
@UnstableApi
class PrecisionAudioSink(
    delegate: AudioSink,
    private val floatOutput: Boolean = true
) : ForwardingAudioSink(delegate) {
    private var format: Format? = null
    private var bytesPerSample = 0
    private var passthrough = false
    private var output = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)
    private var pendingInput: ByteBuffer? = null
    private var lastConfig: EqualizerConfig? = null
    private var chain: EqualizerDsp? = null
    private var previous: EqualizerDsp? = null
    private var fadeFrame = 0
    private var fadeFrames = 1

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        format = inputFormat
        bytesPerSample = when (inputFormat.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        clearState()
        passthrough = !floatOutput
        val outputFormat = if (floatOutput && bytesPerSample > 0) {
            inputFormat.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
        } else inputFormat
        super.configure(outputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val inputFormat = format ?: return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (bytesPerSample == 0 || passthrough) {
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (pendingInput == null) {
            val config = EqualizerRuntime.config
            if (config !== lastConfig) {
                previous = chain
                chain = EqualizerDsp(inputFormat.sampleRate, inputFormat.channelCount,
                    if (config.enabled) config.bandsMb else IntArray(10))
                lastConfig = config
                fadeFrame = 0
                fadeFrames = (inputFormat.sampleRate / 50).coerceAtLeast(1) // 20 ms change crossfade
            }
            val current = chain!!
            val samples = buffer.remaining() / bytesPerSample
            require(buffer.remaining() % (bytesPerSample * inputFormat.channelCount) == 0) { "Unaligned PCM buffer" }
            if (output.capacity() < samples * 4) output = ByteBuffer.allocateDirect(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
            output.clear()
            val input = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            for (index in 0 until samples) {
                val x = when (inputFormat.pcmEncoding) {
                    C.ENCODING_PCM_FLOAT -> input.float
                    C.ENCODING_PCM_16BIT -> input.short / 32768f
                    C.ENCODING_PCM_24BIT -> {
                        val value = (input.get().toInt() and 255) or ((input.get().toInt() and 255) shl 8) or (input.get().toInt() shl 16)
                        value / 8388608f
                    }
                    else -> (input.int / 2147483648.0).toFloat()
                }
                val channel = index % inputFormat.channelCount
                var y = current.process(x, channel)
                previous?.let { old ->
                    val ratio = fadeFrame.toFloat() / fadeFrames
                    y = old.process(x, channel) * (1 - ratio) + y * ratio
                    if (channel == inputFormat.channelCount - 1 && ++fadeFrame >= fadeFrames) previous = null
                }
                output.putFloat(y)
            }
            output.flip()
            pendingInput = buffer
        }
        check(pendingInput === buffer) { "Input buffer replaced before it was consumed" }
        val consumed = super.handleBuffer(output, presentationTimeUs, encodedAccessUnitCount)
        if (consumed) {
            buffer.position(buffer.limit())
            pendingInput = null
        }
        return consumed
    }

    private fun clearState() {
        pendingInput = null
        output.clear(); output.limit(0)
        chain = null; previous = null; lastConfig = null
    }
    override fun flush() { clearState(); super.flush() }
    override fun reset() { clearState(); super.reset() }
}

object EqualizerRuntime {
    @Volatile var config = EqualizerConfig(false, IntArray(10), "flat")
    /** True when the service chose the integer pass-through path; EQ is not applied. */
    @Volatile var integerMode = false
}
