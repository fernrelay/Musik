package com.qingyin.a306player.diagnostics

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import android.os.Handler
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.metadata.MetadataOutput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
data class PcmFormatSnapshot(
    val sampleRateHz: Int? = null,
    val channelCount: Int? = null,
    val encoding: Int? = null
) {
    val encodingName: String
        get() = encodingName(encoding)

    companion object {
        fun fromFormat(format: Format): PcmFormatSnapshot = PcmFormatSnapshot(
            sampleRateHz = format.sampleRate.takeIf { it > 0 },
            channelCount = format.channelCount.takeIf { it > 0 },
            encoding = format.pcmEncoding.takeIf { it != C.ENCODING_INVALID && it != Format.NO_VALUE }
        )

        fun fromAudioTrack(track: AudioTrack): PcmFormatSnapshot = PcmFormatSnapshot(
            sampleRateHz = track.sampleRate.takeIf { it > 0 },
            channelCount = track.channelCount.takeIf { it > 0 },
            encoding = track.audioFormat.takeIf { it != AudioFormat.ENCODING_INVALID }
        )

        fun fromAudioTrackConfig(config: AudioSink.AudioTrackConfig): PcmFormatSnapshot = PcmFormatSnapshot(
            sampleRateHz = config.sampleRate.takeIf { it > 0 },
            channelCount = channelCountFromMask(config.channelConfig),
            encoding = config.encoding.takeIf { it != AudioFormat.ENCODING_INVALID }
        )

        fun encodingName(encoding: Int?): String = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> "PCM_8BIT"
            AudioFormat.ENCODING_PCM_16BIT -> "PCM_16BIT"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM_24BIT_PACKED"
            AudioFormat.ENCODING_PCM_32BIT -> "PCM_32BIT"
            AudioFormat.ENCODING_PCM_FLOAT -> "PCM_FLOAT"
            null -> "未知"
            else -> "encoding=$encoding"
        }

        private fun channelCountFromMask(mask: Int): Int? = when (mask) {
            AudioFormat.CHANNEL_OUT_MONO -> 1
            AudioFormat.CHANNEL_OUT_STEREO -> 2
            else -> null
        }
    }
}

data class AudioSourceSnapshot(
    val title: String,
    val format: String,
    val sampleRateHz: Int?,
    val bitDepth: Int?,
    val channelCount: Int?,
    val isNcm: Boolean
)

data class DirectPlaybackSupport(
    val sampleRateHz: Int,
    val encodingName: String,
    val supported: Boolean
)

data class AudioCapabilities(
    val outputSampleRateHintHz: Int?,
    val framesPerBuffer: Int?,
    val outputRoutes: List<String>,
    val directPlayback: List<DirectPlaybackSupport>,
    val note: String = "公开 API 能力提示，不代表当前活动路由或最终硬件输出"
) {
    companion object {
        fun probe(context: Context): AudioCapabilities {
            val audioManager = context.getSystemService(AudioManager::class.java)
            val sampleRate = audioManager?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            val frames = audioManager?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
            val routes = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.map { device ->
                    val name = device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "未命名"
                    "${device.type}:$name"
                }
                .orEmpty()
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val formats = listOf(
                44100 to AudioFormat.ENCODING_PCM_16BIT,
                44100 to AudioFormat.ENCODING_PCM_24BIT_PACKED,
                44100 to AudioFormat.ENCODING_PCM_FLOAT,
                96000 to AudioFormat.ENCODING_PCM_24BIT_PACKED,
                96000 to AudioFormat.ENCODING_PCM_FLOAT,
                192000 to AudioFormat.ENCODING_PCM_24BIT_PACKED,
                192000 to AudioFormat.ENCODING_PCM_FLOAT
            )
            val direct = formats.map { (rate, encoding) ->
                val format = AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(encoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
                val supported = if (Build.VERSION.SDK_INT >= 33) {
                    AudioManager.getDirectPlaybackSupport(format, attributes) != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED
                } else {
                    @Suppress("DEPRECATION")
                    AudioTrack.isDirectPlaybackSupported(format, attributes)
                }
                DirectPlaybackSupport(rate, PcmFormatSnapshot.encodingName(encoding), supported)
            }
            return AudioCapabilities(sampleRate, frames, routes, direct)
        }
    }
}

data class AudioDiagnosticsState(
    val capabilities: AudioCapabilities? = null,
    val source: AudioSourceSnapshot? = null,
    val decoderName: String? = null,
    val decoderInput: PcmFormatSnapshot? = null,
    val decoderOutput: PcmFormatSnapshot? = null,
    val audioSinkInput: PcmFormatSnapshot? = null,
    val audioTrackRequest: PcmFormatSnapshot? = null,
    val audioTrackActual: PcmFormatSnapshot? = null,
    val routeObservation: String? = null,
    val finalHardwareOutput: String = "未知/待验证",
    val floatOutputRequested: Boolean = true,
    val underrunCount: Int = 0,
    val decoderInitCount: Int = 0,
    val audioTrackCreateCount: Int = 0,
    val lastError: String? = null,
    val note: String = "Media3 float 输出只表示请求偏好，不能证明 24 bit 或 bit-perfect。"
)

object AudioDiagnosticsRegistry {
    private val mutableState = MutableStateFlow(AudioDiagnosticsState())
    val state: StateFlow<AudioDiagnosticsState> = mutableState.asStateFlow()

    fun update(transform: (AudioDiagnosticsState) -> AudioDiagnosticsState) {
        mutableState.update(transform)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioDiagnosticsRecorder(private val context: Context) {
    init {
        AudioDiagnosticsRegistry.update { it.copy(capabilities = AudioCapabilities.probe(context)) }
    }

    fun setFloatOutputRequested(enabled: Boolean) {
        AudioDiagnosticsRegistry.update { it.copy(floatOutputRequested = enabled) }
    }

    fun onSource(mediaItem: MediaItem) {
        val extras = mediaItem.mediaMetadata.extras
        AudioDiagnosticsRegistry.update {
            it.copy(
                source = AudioSourceSnapshot(
                    title = mediaItem.mediaMetadata.title?.toString().orEmpty(),
                    format = extras?.getString(PlaybackExtras.SOURCE_FORMAT).orEmpty().ifBlank { mediaItem.localConfiguration?.mimeType.orEmpty() },
                    sampleRateHz = extras?.positiveInt(PlaybackExtras.SAMPLE_RATE),
                    bitDepth = extras?.positiveInt(PlaybackExtras.BIT_DEPTH),
                    channelCount = extras?.positiveInt(PlaybackExtras.CHANNELS),
                    isNcm = extras?.getBoolean(PlaybackExtras.IS_NCM, false) == true
                ),
                // Never let the previous item's decoder/sink values look like this item's.
                decoderName = null,
                decoderInput = null,
                decoderOutput = null,
                audioSinkInput = null,
                audioTrackRequest = null,
                audioTrackActual = null,
                routeObservation = null,
                lastError = null,
                finalHardwareOutput = "未知/待验证"
            )
        }
    }

    fun onDecoderInitialized(name: String) {
        AudioDiagnosticsRegistry.update { it.copy(decoderName = name, decoderInitCount = it.decoderInitCount + 1) }
    }

    fun onDecoderInputChanged(format: Format) {
        AudioDiagnosticsRegistry.update { it.copy(decoderInput = PcmFormatSnapshot.fromFormat(format)) }
    }

    fun onAudioSinkInput(format: Format) {
        android.util.Log.i("QingyinAudio", "Decoded PCM: rate=${format.sampleRate}, bits/encoding=${format.pcmEncoding}, channels=${format.channelCount}")
        AudioDiagnosticsRegistry.update {
            it.copy(audioSinkInput = PcmFormatSnapshot.fromFormat(format))
        }
    }

    fun onAudioTrackCreated(config: AudioSink.AudioTrackConfig, track: android.media.AudioTrack) {
        val request = PcmFormatSnapshot.fromAudioTrackConfig(config)
        val actual = PcmFormatSnapshot.fromAudioTrack(track)
        android.util.Log.i("QingyinAudio", "AudioTrack actual: $actual")
        fun updateRoute() {
            val device = track.routedDevice
            AudioDiagnosticsRegistry.update { it.copy(routeObservation = device?.let { "${it.type}: ${it.productName}" } ?: "等待活动路由") }
        }
        track.addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener { updateRoute() }, Handler(android.os.Looper.getMainLooper()))
        AudioDiagnosticsRegistry.update {
            it.copy(
                audioTrackRequest = request,
                audioTrackActual = actual,
                audioTrackCreateCount = it.audioTrackCreateCount + 1,
                routeObservation = track.routedDevice?.let { "${it.type}: ${it.productName}" } ?: "等待活动路由"
            )
        }
    }

    fun onError(message: String?) {
        AudioDiagnosticsRegistry.update { it.copy(lastError = message) }
    }

    private fun Bundle.positiveInt(key: String): Int? = getInt(key, -1).takeIf { it > 0 }
}

object PlaybackExtras {
    const val IS_NCM = "com.qingyin.a306player.extra.IS_NCM"
    const val SOURCE_FORMAT = "com.qingyin.a306player.extra.SOURCE_FORMAT"
    const val SAMPLE_RATE = "com.qingyin.a306player.extra.SAMPLE_RATE"
    const val BIT_DEPTH = "com.qingyin.a306player.extra.BIT_DEPTH"
    const val CHANNELS = "com.qingyin.a306player.extra.CHANNELS"
    const val LYRIC_URI = "com.qingyin.a306player.extra.LYRIC_URI"
    const val IS_QQ_ONLINE = "com.qingyin.a306player.extra.IS_QQ_ONLINE"
}

@androidx.annotation.OptIn(UnstableApi::class)
class DiagnosticRenderersFactory(
    context: Context,
    private val recorder: AudioDiagnosticsRecorder,
    private val floatOutput: Boolean = true
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val floatEnabled = enableFloatOutput && floatOutput
        val provider = object : DefaultAudioSink.AudioTrackProvider {
            override fun getAudioTrack(
                config: AudioSink.AudioTrackConfig,
                audioAttributes: androidx.media3.common.AudioAttributes,
                audioSessionId: Int
            ): android.media.AudioTrack {
                val track = DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, audioAttributes, audioSessionId)
                recorder.onAudioTrackCreated(config, track)
                return track
            }
        }
        val delegate = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(floatEnabled)
            .setEnableAudioTrackPlaybackParams(enableAudioOutputPlaybackParams)
            .setAudioTrackProvider(provider)
            .setAudioTrackBufferSizeProvider(androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                .setMinPcmBufferDurationUs(500_000).setMaxPcmBufferDurationUs(1_000_000).build())
            .build()
        return object : ForwardingAudioSink(com.qingyin.a306player.audio.PrecisionAudioSink(delegate, floatEnabled)) {
            override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                recorder.onAudioSinkInput(inputFormat)
                super.configure(inputFormat, specifiedBufferSize, outputChannels)
            }
        }
    }

    override fun createRenderers(
        eventHandler: Handler,
        videoRendererEventListener: VideoRendererEventListener,
        audioRendererEventListener: AudioRendererEventListener,
        textOutput: TextOutput,
        metadataOutput: MetadataOutput
    ): Array<Renderer> {
        val forwardingListener = object : AudioRendererEventListener {
            override fun onAudioDecoderInitialized(codecName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                recorder.onDecoderInitialized(codecName)
                audioRendererEventListener.onAudioDecoderInitialized(codecName, initializedTimestampMs, initializationDurationMs)
            }

            override fun onAudioInputFormatChanged(format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                recorder.onDecoderInputChanged(format)
                audioRendererEventListener.onAudioInputFormatChanged(format, decoderReuseEvaluation)
            }

            override fun onAudioEnabled(counters: DecoderCounters) = audioRendererEventListener.onAudioEnabled(counters)
            override fun onAudioPositionAdvancing(samplingTimeUs: Long) = audioRendererEventListener.onAudioPositionAdvancing(samplingTimeUs)
            override fun onAudioUnderrun(bufferSize: Int, bufferSizeMs: Long, lastFeedMs: Long) {
                android.util.Log.w("QingyinAudio", "Underrun: bufferMs=$bufferSizeMs lastFeedMs=$lastFeedMs")
                AudioDiagnosticsRegistry.update { it.copy(underrunCount = it.underrunCount + 1) }
                audioRendererEventListener.onAudioUnderrun(bufferSize, bufferSizeMs, lastFeedMs)
            }
            override fun onAudioDecoderReleased(codecName: String) = audioRendererEventListener.onAudioDecoderReleased(codecName)
            override fun onAudioDisabled(counters: DecoderCounters) = audioRendererEventListener.onAudioDisabled(counters)
            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) =
                audioRendererEventListener.onSkipSilenceEnabledChanged(skipSilenceEnabled)
            override fun onAudioCodecError(audioCodecError: Exception) {
                recorder.onError("codec: ${audioCodecError.javaClass.simpleName}")
                audioRendererEventListener.onAudioCodecError(audioCodecError)
            }
            override fun onAudioSinkError(audioSinkError: Exception) {
                recorder.onError("sink: ${audioSinkError.javaClass.simpleName}")
                audioRendererEventListener.onAudioSinkError(audioSinkError)
            }
            override fun onAudioTrackInitialized(audioTrackConfig: AudioSink.AudioTrackConfig) =
                audioRendererEventListener.onAudioTrackInitialized(audioTrackConfig)
            override fun onAudioTrackReleased(audioTrackConfig: AudioSink.AudioTrackConfig) =
                audioRendererEventListener.onAudioTrackReleased(audioTrackConfig)
        }
        return super.createRenderers(eventHandler, videoRendererEventListener, forwardingListener, textOutput, metadataOutput)
    }
}
