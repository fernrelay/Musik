package com.qingyin.a306player.ui.glass

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val wheelColors = listOf(
    Color.Red, Color.Magenta, Color.Blue, Color.Cyan, Color.Green, Color.Yellow, Color.Red,
)

/** The Windows Paint-style swatch board from the supplied palette image. */
private val presetColors = listOf(
    Color(0xFFFFC000), Color(0xFFFFA000), Color(0xFFFF6D00), Color(0xFFD2691E), Color(0xFFCC3A00),
    Color(0xFFF4776A), Color(0xFFD33030), Color(0xFFFF3B30), Color(0xFFFF5A5F),
    Color(0xFFE81123), Color(0xFFE3008C), Color(0xFFC2185B), Color(0xFFD500F9), Color(0xFFC77DFF),
    Color(0xFF8E44AD), Color(0xFF6A1B9A), Color(0xFF0078D7), Color(0xFF00A4EF),
    Color(0xFF8E9BFF), Color(0xFF5B6CF9), Color(0xFF6B4EFF), Color(0xFF9B59B6), Color(0xFFA55EEA),
    Color(0xFF6C3483), Color(0xFF00B7C3), Color(0xFF009B9B), Color(0xFF00C7B7),
    Color(0xFF008B8B), Color(0xFF009E60), Color(0xFF00D26A), Color(0xFF00A300), Color(0xFF1E7B34),
    Color(0xFF808080), Color(0xFF5A5A5A), Color(0xFF6B7A8F), Color(0xFF4F6D7A),
    Color(0xFF4F8A8B), Color(0xFF6B8E7A), Color(0xFF7A9A01), Color(0xFF4C6B1F), Color(0xFF7F7F7F),
    Color(0xFF4D4D4D), Color(0xFF9E9E9E), Color(0xFF455A64), Color(0xFF6D8B74),
    Color(0xFF6F7F5A), Color(0xFF9A8F5A), Color(0xFFC2A878),
)

@Composable
internal fun ColorSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(pageCount = { 2 })
    val initialHsv = remember {
        FloatArray(3).also { AndroidColor.colorToHSV(p.accent.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var brightness by remember { mutableFloatStateOf(initialHsv[2]) }
    var recents by remember {
        mutableStateOf(AccentColor.recents(context).ifEmpty { listOf(p.accent.toArgb()) })
    }
    val preview = Color(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness)))

    fun commit(color: Color) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(color.toArgb(), hsv)
        hue = hsv[0]
        saturation = hsv[1]
        brightness = hsv[2]
        AccentColor.set(context, color)
        recents = AccentColor.recents(context)
    }

    FullFrostedDialog("颜色", dismiss) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ColorTab("色盘", pager.currentPage == 0) { scope.launch { pager.animateScrollToPage(0) } }
            ColorTab("色板", pager.currentPage == 1) { scope.launch { pager.animateScrollToPage(1) } }
            Spacer(Modifier.weight(1f))
            Text("${pager.currentPage + 1} / 2", color = p.secondary, fontSize = 11.sp)
        }

        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            userScrollEnabled = true,
        ) { page ->
            if (page == 0) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    ColorWheel(
                        hue = hue,
                        saturation = saturation,
                        preview = preview,
                        modifier = Modifier.size(190.dp),
                        onPick = { h, s -> hue = h; saturation = s },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).background(preview)
                            .border(1.dp, p.glassBorder, RoundedCornerShape(9.dp)))
                        Text(
                            "#${String.format(Locale.ROOT, "%06X", preview.toArgb() and 0xFFFFFF)}",
                            color = p.text,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 8.dp).weight(1f),
                        )
                        Text("亮度", color = p.secondary, fontSize = 11.sp)
                    }
                    Slider(
                        value = brightness,
                        onValueChange = { brightness = it },
                        valueRange = .25f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = preview,
                            activeTrackColor = preview,
                            inactiveTrackColor = p.glassTint.copy(alpha = .35f),
                        ),
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                    )
                    Text(
                        "最近使用的颜色",
                        color = p.secondary,
                        fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().padding(top = 1.dp, bottom = 5.dp),
                    )
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        recents.take(8).forEach { argb ->
                            ColorSwatch(
                                color = Color(argb),
                                selected = (argb and 0xFFFFFF) == (p.accent.toArgb() and 0xFFFFFF),
                                modifier = Modifier.size(29.dp),
                                onClick = { commit(Color(argb)) },
                            )
                        }
                    }
                    DialogAction("应用颜色",Modifier.fillMaxWidth().padding(top=8.dp),selected=true){commit(preview)}
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        "选择后会应用到应用内强调色",
                        color = p.secondary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    presetColors.chunked(9).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { color ->
                                ColorSwatch(
                                    color = color,
                                    selected = (color.toArgb() and 0xFFFFFF) == (p.accent.toArgb() and 0xFFFFFF),
                                    modifier = Modifier.weight(1f).aspectRatio(1f),
                                    onClick = { commit(color) },
                                )
                            }
                            repeat(9 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorWheel(
    hue: Float,
    saturation: Float,
    preview: Color,
    modifier: Modifier,
    onPick: (Float, Float) -> Unit,
) {
    Canvas(
        modifier.pointerInput(Unit) {
            fun pick(offset: Offset) {
                val radius = minOf(size.width, size.height) / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val dx = offset.x - center.x
                val dy = offset.y - center.y
                val h = (Math.toDegrees(atan2(-dy, dx).toDouble()).toFloat() + 360f) % 360f
                val s = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
                onPick(h, s)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pick(down.position)
                do {
                    val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    pick(point.position)
                    point.consume()
                } while (point.pressed)
            }
        },
    ) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Brush.sweepGradient(wheelColors, center), radius, center)
        drawCircle(
            Brush.radialGradient(listOf(Color.White, Color.Transparent), center, radius),
            radius,
            center,
        )
        drawCircle(Color.White.copy(alpha = .18f), radius, center, style = Stroke(1.dp.toPx()))
        val angle = Math.toRadians(hue.toDouble())
        val point = Offset(
            center.x + cos(angle).toFloat() * radius * saturation,
            center.y - sin(angle).toFloat() * radius * saturation,
        )
        drawCircle(Color.White, 7.dp.toPx(), point, style = Stroke(2.dp.toPx()))
        drawCircle(preview, 5.dp.toPx(), point)
    }
}

// Select the stronger of black and white text contrast for any custom opaque accent.
internal fun Color.contrastingText(): Color = if (luminance() > .179f) Color.Black else Color.White

@Composable
private fun ColorSwatch(
    color: Color,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(color)
            .then(if (selected) Modifier.border(2.dp, color.contrastingText().copy(alpha = .9f), RoundedCornerShape(6.dp)) else Modifier)
            .semantics { contentDescription = String.format(Locale.ROOT, "#%06X", color.toArgb() and 0xFFFFFF) }
            .selectable(selected=selected, role=Role.RadioButton, onClick=onClick),
    ) {
        if (selected) {
            Text(
                "✓",
                color = color.contrastingText(),
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun ColorTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    Text(
        label,
        color = if (selected) p.accent else p.secondary,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clickable(onClick = onClick).padding(end = 18.dp, top = 4.dp, bottom = 4.dp),
    )
}
