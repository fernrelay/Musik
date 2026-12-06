package com.qingyin.a306player.automation

import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import java.util.Locale

@Composable
internal fun DailyTimeWheel(hour: Int, minute: Int, setHour: (Int) -> Unit, setMinute: (Int) -> Unit) {
    val palette = LocalGlassPalette.current
    Box(Modifier.fillMaxWidth().height(176.dp), contentAlignment = Alignment.Center) {
        Spacer(Modifier.fillMaxWidth().height(48.dp).background(palette.text.copy(alpha = .09f), RoundedCornerShape(24.dp)))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            WheelColumn(hour, 23, "小时", Modifier.weight(1f), setHour)
            WheelColumn(minute, 59, "分钟", Modifier.weight(1f), setMinute)
        }
    }
}

@Composable
private fun WheelColumn(value: Int, max: Int, unit: String, modifier: Modifier, change: (Int) -> Unit) {
    val color = LocalGlassPalette.current.text.toArgb()
    val onChange by rememberUpdatedState(change)
    val density = LocalDensity.current
    Row(modifier.fillMaxHeight(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        AndroidView(modifier = Modifier.width(60.dp).fillMaxHeight(), factory = { context ->
            NumberPicker(context).apply {
                minValue = 0
                maxValue = max
                wrapSelectorWheel = true
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                selectionDividerHeight = 0
                displayedValues = Array(max + 1) { String.format(Locale.getDefault(), "%02d", it) }
                setOnValueChangedListener { _, _, selected -> onChange(selected) }
            }
        }, update = {
            it.contentDescription = "$value $unit"
            it.textColor = color
            it.textSize = with(density) { 23.sp.toPx() }
            if (it.value != value) it.value = value
        })
        Text(unit, color = LocalGlassPalette.current.text, fontSize = 18.sp)
    }
}
