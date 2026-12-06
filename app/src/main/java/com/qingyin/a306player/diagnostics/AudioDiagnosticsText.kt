package com.qingyin.a306player.diagnostics

import android.content.Context
import android.media.AudioFormat
import android.os.Build
import com.qingyin.a306player.audio.EqualizerSettings

/** Human-readable diagnostics shared by the current Compose settings page. */
object AudioDiagnosticsText {
    fun format(context: Context, state: AudioDiagnosticsState): String {
        val sink = state.audioSinkInput
        val actual = state.audioTrackActual
        val source = state.source
        val capabilities = state.capabilities
        val eq = EqualizerSettings.load(context)
        val pcm16 = AudioFormat.ENCODING_PCM_16BIT
        val sourceBitDepth = source?.bitDepth
        val sourceRate = source?.sampleRateHz
        val verdicts = buildList {
            if (sourceBitDepth != null && sourceBitDepth > 16 && sink?.encoding == pcm16) {
                add("平台解码器已降到 16 bit（源 $sourceBitDepth bit）")
            }
            if (sourceBitDepth != null && sourceBitDepth > 16 && actual?.encoding == pcm16) {
                add("AudioTrack 实际收到 16 bit（源 $sourceBitDepth bit）")
            }
            if (sourceRate != null && state.audioTrackRequest?.sampleRateHz != null &&
                sourceRate != state.audioTrackRequest.sampleRateHz
            ) {
                add("应用层改变了采样率：源 $sourceRate Hz → 请求 ${state.audioTrackRequest.sampleRateHz} Hz")
            }
            if (sourceRate != null && capabilities?.outputSampleRateHintHz != null &&
                sourceRate != capabilities.outputSampleRateHintHz
            ) {
                add("系统混音 ${capabilities.outputSampleRateHintHz}Hz ≠ 源 ${sourceRate}Hz（可能重采样）")
            }
            add(if (eq.enabled && eq.bandsMb.any { it != 0 }) "EQ 已启用：浮点调音" else "EQ 关闭；应用层未施加增益")
            add(if (state.floatOutputRequested) "浮点输出（非 bit-perfect 证据）" else "整数输出模式：未启用浮点转换，均衡器不可用")
        }
        return buildString {
            appendLine("音频诊断（本地播放）")
            appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
            appendLine()
            appendLine("本曲判定：")
            verdicts.forEach { appendLine("· $it") }
            appendLine()
            appendLine("计数：underrun ${state.underrunCount} · 解码器初始化 ${state.decoderInitCount} · AudioTrack 创建 ${state.audioTrackCreateCount}")
            state.lastError?.let { appendLine("最近错误：$it") }
            appendLine()
            appendLine("本曲：${source?.describe() ?: "未知/未播放"}")
            appendLine("解码器：${state.decoderName ?: "未知/未初始化"}")
            appendLine("解码输入：${state.decoderInput.describe()}")
            appendLine("解码输出（= AudioSink 输入）：${sink.describe()}")
            appendLine("AudioTrack 请求：${state.audioTrackRequest.describe()}")
            appendLine("AudioTrack 实际：${actual.describe()}")
            appendLine("输出路由观测：${state.routeObservation ?: "未知/未初始化"}")
            appendLine("最终硬件输出：${state.finalHardwareOutput}")
            appendLine()
            appendLine("—— 能力与提示（不证明当前 DAC）——")
            appendLine("输出采样率属性：${capabilities?.outputSampleRateHintHz?.let { "$it Hz" } ?: "未知"}")
            appendLine("每缓冲区帧数：${capabilities?.framesPerBuffer ?: "未知"}")
            appendLine("可见输出设备：${capabilities?.outputRoutes?.joinToString("、").orEmpty().ifBlank { "未知" }}")
            capabilities?.directPlayback?.forEach { support ->
                appendLine("直通/卸载 ${support.sampleRateHz} Hz ${support.encodingName}：${if (support.supported) "公开 API 支持" else "公开 API 不支持"}")
            }
            appendLine()
            appendLine(state.note)
            appendLine("以上是 Android 公开 API 与当前会话的观测值；不同设备/厂商可能重采样或使用隐藏 DSP，不能据此确认最终 DAC 位深。")
        }
    }

    private fun PcmFormatSnapshot?.describe(): String = this?.let {
        listOfNotNull(
            it.sampleRateHz?.let { rate -> "$rate Hz" },
            it.channelCount?.let { channels -> "$channels ch" },
            it.encodingName,
        ).joinToString(" / ")
    } ?: "未知"

    private fun AudioSourceSnapshot.describe(): String =
        listOfNotNull(
            format.takeIf { it.isNotBlank() },
            sampleRateHz?.let { "$it Hz" },
            bitDepth?.let { "$it bit" },
            channelCount?.let { "$it ch" },
            if (isNcm) "NCM" else null,
        ).joinToString(" / ").let { "$title · ${it.ifBlank { "未知" }}" }
}
