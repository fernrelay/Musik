package com.qingyin.a306player.ui.glass

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlin.math.roundToInt
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.UiAppearance

internal object WallpaperOpacity {
    private const val KEY = "wallpaper-image-alpha"
    private var initialized = false
    var amount by mutableFloatStateOf(.67f)
        private set
    fun load(c: Context) {
        if (!initialized) {
            amount = UiAppearance.prefs(c).getFloat(KEY, .67f).coerceIn(0f, 1f)
            initialized = true
        }
    }
    fun preview(value: Float) { amount = value.coerceIn(0f, 1f) }
    fun save(c: Context) { UiAppearance.prefs(c).edit().putFloat(KEY, amount).apply() }
}

@Composable
fun GlassBackground(image: ImageBitmap?, modifier: Modifier = Modifier) {
    val custom = rememberCustomBackground()
    val palette = LocalGlassPalette.current
    val motion = com.qingyin.a306player.ui.PodMotion.enabled(androidx.compose.ui.platform.LocalView.current)
    Box(modifier.fillMaxSize().background(palette.background)) {
        androidx.compose.animation.Crossfade(custom ?: image, animationSpec=androidx.compose.animation.core.tween(if(motion) 500 else 0),
            label="wallpaper dissolve") { cover ->
            Image(cover?.let { BitmapPainter(it) } ?: painterResource(R.drawable.album_placeholder),
                null,Modifier.fillMaxSize(),alpha=WallpaperOpacity.amount,contentScale=ContentScale.Crop)
        }
        val veil = if (palette.dark) listOf(Color.Black.copy(alpha=.18f),Color.Black.copy(alpha=.31f))
            else listOf(Color.White.copy(alpha=.33f),Color.White.copy(alpha=.45f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(veil)))
    }
}

@Composable internal fun WallpaperOpacityDialog(close: () -> Unit) {
    val c = LocalContext.current
    val palette = LocalGlassPalette.current
    DisposableEffect(c) { onDispose { WallpaperOpacity.save(c) } }
    FullFrostedDialog("背景图不透明度", close) {
        Box(Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(16.dp))) {
            GlassBackground(rememberCustomBackground() ?: ImageBitmap.imageResource(R.drawable.glass_park_preview))
        }
        Text("图片可见度  ${(WallpaperOpacity.amount * 100).roundToInt()}%", color=palette.text)
        Slider(value=WallpaperOpacity.amount, onValueChange=WallpaperOpacity::preview,
            onValueChangeFinished={ WallpaperOpacity.save(c) }, modifier=Modifier.fillMaxWidth().semantics {
                contentDescription="背景图不透明度"
            }, colors=androidx.compose.material.SliderDefaults.colors(thumbColor=palette.accent,activeTrackColor=palette.accent))
    }
}
