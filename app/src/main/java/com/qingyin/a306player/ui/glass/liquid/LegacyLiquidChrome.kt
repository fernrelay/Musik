package com.qingyin.a306player.ui.glass.liquid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.SideEffect
import com.kyant.backdrop.Backdrop
import androidx.compose.ui.draw.blur
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.qingyin.a306player.ui.glass.GlassBackground
import com.qingyin.a306player.ui.glass.GlassTheme
import com.qingyin.a306player.ui.glass.GlassTokens
import com.qingyin.a306player.ui.glass.LocalGlassPalette

/**
 * Real liquid material underneath the legacy View pages' transparent header.
 *
 * This is deliberately one small live surface. View lists retain their cached
 * PodGlassView rows, so scrolling does not create one backdrop capture per row.
 * The background is recorded first and the lens is rendered as a sibling.
 */
@Composable
fun LegacyLiquidChrome(artwork: ImageBitmap?, player:Boolean=false, onBackdrop: (Backdrop) -> Unit) {
    GlassTheme {
        val backdrop = rememberLayerBackdrop { drawContent() }
        SideEffect { onBackdrop(backdrop) }
        Box(Modifier.fillMaxSize()) {
            if(player) Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(Color(0xff28333a))) {
                val context=androidx.compose.ui.platform.LocalContext.current
                val atmosphere=remember(artwork) {
                    val small=artwork?.let {android.graphics.Bitmap.createScaledBitmap(it.asAndroidBitmap(),32,32,true)}
                        ?: context.getDrawable(com.qingyin.a306player.R.drawable.album_placeholder)!!.toBitmap(32,32)
                    com.qingyin.a306player.ui.GaussianBlur.blur(small,8).asImageBitmap()
                }
                androidx.compose.animation.Crossfade(atmosphere,animationSpec=androidx.compose.animation.core.tween(420),label="album atmosphere") { cover->
                    androidx.compose.foundation.Image(cover,null,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
                }
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
                    Color.Black.copy(alpha=.48f),Color.Black.copy(alpha=.56f),Color.Black.copy(alpha=.68f)))))
            } else {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                GlassBackground(image = artwork)
            }
            // Menus see a simplified frosted backdrop. Buttons sample the sharp
            // sibling above through the shared Backdrop, across Compose owners.
            Box(Modifier.fillMaxSize().blur(16.dp)) { GlassBackground(image = artwork) }
            }
        }
    }
}
