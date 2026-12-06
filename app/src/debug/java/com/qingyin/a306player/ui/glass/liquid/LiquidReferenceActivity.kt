package com.qingyin.a306player.ui.glass.liquid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.qingyin.a306player.ui.UiAppearance

/** Debug-only optical test chart. No player, credentials, library, or network access. */
class LiquidReferenceActivity : ComponentActivity() {
    var refract by mutableStateOf(true)
    var shift by mutableFloatStateOf(0f)
    var motion by mutableStateOf(true)
    var light by mutableStateOf(false)
    var clicks = 0
    var glassBounds = Rect.Zero

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val backdrop = rememberLayerBackdrop { drawContent() }
            Box(Modifier.fillMaxSize().background(Color(0xff182437))) {
                // The state is read in draw, not in composition: tests verify real layer updates.
                Canvas(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                    drawRect(if (light) Color(0xffdfe9ec) else Color(0xff182437))
                    val step = 24.dp.toPx()
                    for (col in -2..(size.width / step).toInt() + 2) {
                        val x = col * step + shift
                        drawRect(if (col % 2 == 0) Color(0xffee8d53) else Color(0xff22aebb),
                            Offset(x, 0f), Size(step * .38f, size.height))
                    }
                    for (row in 0..(size.height / step).toInt()) {
                        drawLine(Color.White.copy(alpha = .8f), Offset(0f, row * step),
                            Offset(size.width, row * step), 1.dp.toPx())
                    }
                }
                Text("光学测试图 · 非音乐界面", color = Color.White, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp))
                LiquidSurface(
                    backdrop = backdrop,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp)
                        .fillMaxWidth().height(88.dp).onGloballyPositioned { glassBounds = it.boundsInWindow() },
                    refractionEnabled = refract,
                    motionEnabled = motion,
                    surfaceColor = if (light) Color.White.copy(alpha = .18f) else Color.Black.copy(alpha = .14f),
                    interactionModifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                    ) { clicks++ },
                ) {
                    Text("Musik", color = if (light) Color.Black else Color.White, fontSize = 20.sp,
                        modifier = Modifier.align(Alignment.Center))
                }
            }
        }
        UiAppearance.window(this, window.decorView, horizontalDp = 0)
    }
}
