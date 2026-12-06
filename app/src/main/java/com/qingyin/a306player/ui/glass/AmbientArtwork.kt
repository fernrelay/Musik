package com.qingyin.a306player.ui.glass

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.PodMotion

val ArtworkCorner = 24.dp

/** Contrast is evaluated against the caption's actual cropped lower region. */
fun artworkHasLightCaption(bitmap: Bitmap?, viewportWidth: Int, viewportHeight: Int): Boolean {
    if(bitmap==null || bitmap.isRecycled) return false
    val scale=maxOf(viewportWidth.coerceAtLeast(1).toFloat()/bitmap.width,viewportHeight.coerceAtLeast(1).toFloat()/bitmap.height)
    val cropX=(bitmap.width-viewportWidth/scale)/2f
    val cropY=(bitmap.height-viewportHeight/scale)/2f
    var luminance=0f
    for(y in 0..7) for(x in 0..7) {
        val px=(cropX+viewportWidth*(.12f+x*.108f)/scale).toInt().coerceIn(0,bitmap.width-1)
        val py=(cropY+viewportHeight*(.72f+y*.032f)/scale).toInt().coerceIn(0,bitmap.height-1)
        luminance+=Color(bitmap.getPixel(px,py)).luminance()
    }
    return luminance/64f>.22f
}

/** Gaussian halo + feathered sharp image. Only sharp pixels enter the glass backdrop. */
@Composable fun AmbientArtwork(image: ImageBitmap?, backdrop: LayerBackdrop? = null, modifier: Modifier = Modifier) {
    val motion=PodMotion.enabled(LocalView.current)
    Box(modifier) {
        Crossfade(image,animationSpec=tween(if(motion) 440 else 0),label="ambient cover",
            // Feather the blurred result INSIDE its bounds too. An Android View
            // host may clip overflow even when its immediate parent does not.
            // Zero alpha at this edge makes both Compose and View hosts seamless.
            modifier=Modifier.fillMaxSize().graphicsLayer {alpha=.55f;compositingStrategy=CompositingStrategy.Offscreen}
                .drawWithCache {
                    val fadeX=Brush.horizontalGradient(0f to Color.Transparent,.12f to Color.Black,.88f to Color.Black,1f to Color.Transparent)
                    val fadeY=Brush.verticalGradient(0f to Color.Transparent,.12f to Color.Black,.88f to Color.Black,1f to Color.Transparent)
                    onDrawWithContent {drawContent();drawRect(fadeX,blendMode=BlendMode.DstIn);drawRect(fadeY,blendMode=BlendMode.DstIn)}
                }.blur(28.dp,BlurredEdgeTreatment.Unbounded)) { value ->
            Image(value?.let {BitmapPainter(it)} ?: painterResource(R.drawable.album_placeholder),null,
                Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        }
        val source=if(backdrop!=null) Modifier.layerBackdrop(backdrop) else Modifier
        Crossfade(image,animationSpec=tween(if(motion) 440 else 0),label="sharp cover",
            modifier=Modifier.fillMaxSize().then(source).clip(RoundedCornerShape(ArtworkCorner))
                .graphicsLayer {compositingStrategy=CompositingStrategy.Offscreen}
                .drawWithCache {
                    val fadeX=Brush.horizontalGradient(0f to Color.Transparent,.055f to Color.Black,.945f to Color.Black,1f to Color.Transparent)
                    val fadeY=Brush.verticalGradient(0f to Color.Transparent,.055f to Color.Black,.945f to Color.Black,1f to Color.Transparent)
                    onDrawWithContent {drawContent();drawRect(fadeX,blendMode=BlendMode.DstIn);drawRect(fadeY,blendMode=BlendMode.DstIn)}
                }) { value ->
            Image(value?.let {BitmapPainter(it)} ?: painterResource(R.drawable.album_placeholder),null,
                Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        }
    }
}
