package com.qingyin.a306player.ui.glass

import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioFormat
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.audio.EqualizerSettings
import com.qingyin.a306player.diagnostics.AudioCapabilities
import com.qingyin.a306player.diagnostics.AudioDiagnosticsRegistry
import com.qingyin.a306player.diagnostics.AudioDiagnosticsState
import com.qingyin.a306player.diagnostics.AudioDiagnosticsText
import com.qingyin.a306player.diagnostics.PcmFormatSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun DiagnosticsSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val state by AudioDiagnosticsRegistry.state.collectAsState()
    val raw = remember(state, context) { AudioDiagnosticsText.format(context, state) }
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(raw) }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "诊断已导出" else "诊断导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    FullFrostedDialog("音频诊断", dismiss) {
        Text(
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            color = p.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            "实时观测；播放、切歌或重启输出后会更新",
            color = p.secondary,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 3.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagAction("复制") {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("音频诊断", raw))
                Toast.makeText(context, "诊断已复制", Toast.LENGTH_SHORT).show()
            }
            DiagAction("导出") { export.launch("musik-audio-diagnostics.txt") }
        }

        DiagSection("当前输出")
        Metric("应用输出", format(state.audioTrackActual ?: state.audioTrackRequest))
        Metric("请求 / 实际", "${format(state.audioTrackRequest)} → ${format(state.audioTrackActual)}")
        Metric("系统混音建议", state.capabilities?.outputSampleRateHintHz?.let(::rate) ?: "未报告")
        Metric("活动路由", state.routeObservation ?: "尚未取得")
        Metric("最终硬件输出", "系统未公开，App 无法确认")

        DiagSection("判定")
        val tags = buildList {
            val sourceDepth = state.source?.bitDepth
            val sinkDepth = state.audioSinkInput?.encoding
            if (sourceDepth != null && sourceDepth > 16 && (sinkDepth == AudioFormat.ENCODING_PCM_16BIT ||
                    state.audioTrackActual?.encoding == AudioFormat.ENCODING_PCM_16BIT)) {
                add("平台降到 16-bit")
            }
            val sourceRate = state.source?.sampleRateHz
            val requestedRate = state.audioTrackRequest?.sampleRateHz
            if (sourceRate != null && requestedRate != null && sourceRate != requestedRate) add("应用层重采样")
            if (state.capabilities?.outputSampleRateHintHz != null && sourceRate != null &&
                state.capabilities?.outputSampleRateHintHz != sourceRate) add("系统混音可能重采样")
            val eq = EqualizerSettings.load(context)
            if (eq.enabled && eq.bandsMb.any { it != 0 }) add("EQ 已启用") else add("EQ 关闭")
            add(if (state.floatOutputRequested) "请求浮点输出" else "整数输出")
        }
        if (tags.isEmpty()) {
            Text("未发现明显的格式降级。", color = p.secondary, fontSize = 12.sp)
        } else {
            Text(tags.joinToString("  ·  "), color = p.accent, fontSize = 12.sp, lineHeight = 18.sp)
        }

        DiagSection("本曲")
        val source = state.source
        if (source == null) {
            Text("尚未开始播放；开始播放后这里会显示解码路径。", color = p.secondary, fontSize = 12.sp)
        } else {
            Text(source.title.ifBlank { "未知曲目" }, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(
                    source.format.takeIf { it.isNotBlank() },
                    source.sampleRateHz?.let(::rate),
                    source.bitDepth?.let { "$it bit" },
                    source.channelCount?.let { "$it ch" },
                    if (source.isNcm) "NCM" else null,
                ).joinToString(" · ").ifBlank { "格式未知" },
                color = p.secondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
            Metric("解码器", state.decoderName ?: "等待解码器初始化")
            Metric("解码输入", format(state.decoderInput))
            Metric("解码输出", format(state.audioSinkInput))
        }

        DiagSection("运行")
        Metric("计数", "underrun ${state.underrunCount} · 解码器初始化 ${state.decoderInitCount} · AudioTrack 创建 ${state.audioTrackCreateCount}")
        state.lastError?.let { Metric("最近错误", it) }

        DiagSection("系统能力")
        Capabilities(state.capabilities)

        Text(
            "以上是 Android 公开 API 的观测值；不同设备/厂商可能重采样或使用隐藏 DSP，不能据此确认最终 DAC 位深。",
            color = p.secondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun Metric(label: String, value: String) {
    val p = LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = p.secondary, fontSize = 12.sp, modifier = Modifier.width(92.dp))
        Text(value, color = p.text, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DiagSection(title: String) {
    Text(
        title,
        color = LocalGlassPalette.current.secondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun Capabilities(capabilities: AudioCapabilities?) {
    val p = LocalGlassPalette.current
    if (capabilities == null) {
        Text("系统能力尚未探测。", color = p.secondary, fontSize = 12.sp)
        return
    }
    Metric("采样率属性", capabilities.outputSampleRateHintHz?.let(::rate) ?: "未报告")
    Metric("每缓冲区帧数", capabilities.framesPerBuffer?.toString() ?: "未报告")
    val supported = capabilities.directPlayback.filter { it.supported }
    Metric(
        "公开直通",
        if (supported.isEmpty()) "未报告支持"
        else supported.joinToString(" · ") { "${rate(it.sampleRateHz)} ${shortEncoding(it.encodingName)}" },
    )
    if (capabilities.outputRoutes.isNotEmpty()) {
        Metric("可见输出设备", capabilities.outputRoutes.joinToString("、"))
    }
}

@Composable
private fun DiagAction(label: String, onClick: () -> Unit) {
    DialogAction(label,click=onClick)
}

private fun format(snapshot: PcmFormatSnapshot?): String {
    if (snapshot == null) return "尚未取得"
    return listOfNotNull(
        snapshot.sampleRateHz?.let(::rate),
        snapshot.channelCount?.let { "$it ch" },
        snapshot.encodingName,
    ).joinToString(" · ").ifBlank { "未知" }
}

private fun rate(hz: Int): String =
    if (hz >= 1000) String.format(Locale.ROOT, "%.1f kHz", hz / 1000.0) else "$hz Hz"

private fun shortEncoding(name: String): String = when (name) {
    "PCM_16BIT" -> "16-bit"
    "PCM_24BIT_PACKED" -> "24-bit"
    "PCM_FLOAT" -> "float"
    "PCM_32BIT" -> "32-bit"
    else -> name
}
