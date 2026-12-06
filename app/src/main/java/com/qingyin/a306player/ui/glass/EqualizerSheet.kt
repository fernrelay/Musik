package com.qingyin.a306player.ui.glass

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.audio.AudioOutputSettings
import com.qingyin.a306player.audio.EqualizerSettings
import java.util.Locale
import kotlin.math.roundToInt

private val eqLabels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

@Composable
internal fun EqualizerSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val initial = remember { EqualizerSettings.load(context) }
    val bands = remember { mutableStateListOf<Int>().apply { addAll(initial.bandsMb.toList()) } }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var preset by remember { mutableStateOf(initial.activePreset) }
    var selected by remember { mutableIntStateOf(0) }
    val integerMode = remember { !AudioOutputSettings.isFloat(context) }

    fun applyState() {
        EqualizerSettings.setEnabled(context, enabled)
        preset = EqualizerSettings.load(context).activePreset
    }

    fun persistBand(index: Int) {
        EqualizerSettings.setBand(context, index, bands[index])
        enabled = true
        EqualizerSettings.setEnabled(context, true)
        preset = EqualizerSettings.PRESET_CUSTOM
    }

    fun applyPreset(value: String) {
        when (value) {
            EqualizerSettings.PRESET_FLAT -> EqualizerSettings.applyPreset(context, EqualizerSettings.FLAT_MB)
            EqualizerSettings.PRESET_IE300 -> EqualizerSettings.applyPreset(context, EqualizerSettings.IE300_REFERENCE_MB)
            else -> EqualizerSettings.applyCustom(context)
        }
        val config = EqualizerSettings.load(context)
        bands.clear(); bands.addAll(config.bandsMb.toList())
        enabled = config.enabled
        preset = config.activePreset
        selected = selected.coerceIn(0, EqualizerSettings.BAND_COUNT - 1)
    }

    FullFrostedDialog("均衡器", dismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("十段频段", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        integerMode -> "整数输出模式 · 均衡器暂不可用"
                        enabled -> "已开启 · 拖动频点调整"
                        else -> "已关闭 · 开启后生效"
                    },
                    color = if (integerMode) p.accent else p.secondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            EqPill(
                text = if (enabled) "开启" else "关闭",
                selected = enabled,
                enabled = !integerMode,
            ) {
                enabled = !enabled
                applyState()
            }
        }

        Text(
            "${eqLabels[selected]} Hz · ${formatDb(bands[selected])}",
            color = p.accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )

        val density = LocalDensity.current
        val padH = with(density) { 12.dp.toPx() }
        val padTop = with(density) { 12.dp.toPx() }
        val padBottom = with(density) { 30.dp.toPx() }
        val labelSize = with(density) { 9.sp.toPx() }

        Canvas(
            Modifier.fillMaxWidth().height(194.dp)
                .semantics { contentDescription = "均衡器曲线；上下拖动频点调整增益" }
                .pointerInput(integerMode) {
                    if (integerMode) return@pointerInput
                    var dragIndex = 0
                    fun indexFor(x: Float): Int {
                        val usable = (size.width - padH * 2).coerceAtLeast(1f)
                        val fraction = ((x - padH) / usable).coerceIn(0f, 1f)
                        return (fraction * (EqualizerSettings.BAND_COUNT - 1)).roundToInt()
                    }
                    fun mbFor(y: Float): Int {
                        val usable = (size.height - padTop - padBottom).coerceAtLeast(1f)
                        val fraction = ((y - padTop) / usable).coerceIn(0f, 1f)
                        return ((0.5f - fraction) * 2f * 1200f).roundToInt().coerceIn(-1200, 1200)
                    }
                    detectDragGestures(
                        onDragStart = { offset ->
                            dragIndex = indexFor(offset.x)
                            selected = dragIndex
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            selected = dragIndex
                            bands[dragIndex] = mbFor(change.position.y)
                        },
                        onDragEnd = { persistBand(dragIndex) },
                        onDragCancel = { persistBand(dragIndex) },
                    )
                },
        ) {
            val left = padH
            val right = size.width - padH
            val top = padTop
            val bottom = size.height - padBottom
            val mid = (top + bottom) / 2f
            val step = (right - left) / (EqualizerSettings.BAND_COUNT - 1)
            val accent = p.accent
            val grid = p.secondary.copy(alpha = .18f)

            for (level in -12..12 step 6) {
                val y = mid - (level / 12f) * (bottom - top) / 2f
                drawLine(if (level == 0) p.secondary.copy(alpha = .30f) else grid, Offset(left, y), Offset(right, y), 1.dp.toPx())
            }
            for (i in bands.indices) {
                val x = left + step * i
                drawLine(grid.copy(alpha = .10f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            }

            val points = bands.mapIndexed { index, value ->
                Offset(left + step * index, mid - (value / 1200f) * (bottom - top) / 2f)
            }
            val line = Path().apply {
                moveTo(points[0].x, points[0].y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(points.last().x, bottom)
                lineTo(points.first().x, bottom)
                close()
            }
            drawPath(
                fill,
                Brush.verticalGradient(
                    colors = listOf(accent.copy(alpha = .22f), Color.Transparent),
                    startY = top,
                    endY = bottom,
                ),
            )
            drawPath(line, accent.copy(alpha = if (enabled) 1f else .48f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            points.forEachIndexed { index, point ->
                val isSelected = index == selected
                drawCircle(
                    color = if (isSelected) Color.White else accent.copy(alpha = if (enabled) 1f else .55f),
                    radius = if (isSelected) 6.dp.toPx() else 3.dp.toPx(),
                    center = point,
                )
                if (isSelected) drawCircle(accent, 3.dp.toPx(), point)
            }

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.secondary.toArgb()
                textSize = labelSize
                textAlign = Paint.Align.CENTER
            }
            eqLabels.forEachIndexed { index, label ->
                val x = left + step * index
                drawContext.canvas.nativeCanvas.drawText(label, x, size.height - 5.dp.toPx(), labelPaint)
            }
            labelPaint.textAlign = Paint.Align.LEFT
            labelPaint.color = p.secondary.copy(alpha = .65f).toArgb()
            labelPaint.textSize = with(density) { 8.sp.toPx() }
            drawContext.canvas.nativeCanvas.drawText("+12", 0f, top + 2.dp.toPx(), labelPaint)
            drawContext.canvas.nativeCanvas.drawText("-12", 0f, bottom, labelPaint)
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EqPreset("原声", preset == EqualizerSettings.PRESET_FLAT, Modifier.weight(1f)) { applyPreset(EqualizerSettings.PRESET_FLAT) }
            EqPreset("IE300", preset == EqualizerSettings.PRESET_IE300, Modifier.weight(1f)) { applyPreset(EqualizerSettings.PRESET_IE300) }
            EqPreset("自定义", preset == EqualizerSettings.PRESET_CUSTOM, Modifier.weight(1f)) { applyPreset(EqualizerSettings.PRESET_CUSTOM) }
        }

        Text(
            if (integerMode) "切换到浮点输出后才能应用均衡器；可在“音频输出”中修改。"
            else "横向频段已标在曲线上；上下拖动圆点，松开即应用。",
            color = p.secondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

@Composable
private fun EqPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    expand: Boolean = false,
    onClick: () -> Unit,
) {
    DialogAction(text,modifier,selected=selected,enabled=enabled,click=onClick)
}

@Composable
private fun EqPreset(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    EqPill(label, selected, modifier, expand = true, onClick = onClick)
}

private fun formatDb(mb: Int): String = String.format(Locale.ROOT, "%+.1f dB", mb / 100.0)
