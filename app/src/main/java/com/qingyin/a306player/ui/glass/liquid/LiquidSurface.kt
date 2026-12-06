/*
 * Adapted from Kyant0/AndroidLiquidGlass 1.0.0 LiquidButton.kt (Apache-2.0).
 * Commit eada9a8600142c1bd6a5c5fc143d06f599cdfaef. See assets/licenses/backdrop-NOTICE.txt.
 * Changes: reusable content surface, bounded tint, Android rounded capsule, and motion opt-out.
 */
package com.qingyin.a306player.ui.glass.liquid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import kotlin.math.abs
import com.qingyin.a306player.ui.glass.GlassTreatment
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Reference material. Record ONLY the unfiltered background using layerBackdrop;
 * draw this as its sibling, never inside the recorded subtree. Text stays unfiltered.
 * No bitmap readback, polling, infinite animation, or additional full-screen blur.
 */
@Composable
fun LiquidSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(50),
    surfaceColor: Color = Color.Black.copy(alpha = .14f),
    motionEnabled: Boolean = true,
    interactionModifier: Modifier = Modifier,
    // Useful for the independent device A/B check; production leaves this enabled.
    refractionEnabled: Boolean = true,
    blurRadius: androidx.compose.ui.unit.Dp = 2.dp,
    treatment: GlassTreatment = GlassTreatment.Control,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val highlight = remember(scope) { InteractiveHighlight(scope) }
    Box(
        modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                val dock = treatment == GlassTreatment.Navigation
                blur((if (dock) (.45f + 1.6f * com.qingyin.a306player.ui.glass.GlassOpacity.strength).dp else blurRadius).toPx())
                if (refractionEnabled) lens((if (dock) 10.dp else 12.dp).toPx(), (if (dock) 16.dp else 24.dp).toPx())
            },
            // Upstream's 24dp soft shadow creates an oversized offscreen layer on A306.
            // Keep the exact lens/highlight pipeline; the album already provides separation.
            shadow = null,
            layerBlock = if (motionEnabled) {
                {
                    // Same bounded displacement and elastic scale as upstream LiquidButton.
                    val width = size.width
                    val height = size.height
                    val progress = highlight.pressProgress
                    val scale = lerp(1f, 1f + 4.dp.toPx() / height, progress)
                    val offset = highlight.offset
                    val maxOffset = size.minDimension
                    translationX = maxOffset * tanh(.05f * offset.x / maxOffset)
                    translationY = maxOffset * tanh(.05f * offset.y / maxOffset)
                    val dragScale = 4.dp.toPx() / height
                    val angle = atan2(offset.y, offset.x)
                    scaleX = scale + dragScale * abs(cos(angle) * offset.x / size.maxDimension) *
                        (width / height).coerceAtMost(1f)
                    scaleY = scale + dragScale * abs(sin(angle) * offset.y / size.maxDimension) *
                        (height / width).coerceAtMost(1f)
                }
            } else null,
            onDrawSurface = { drawRect(com.qingyin.a306player.ui.glass.GlassOpacity.tint(surfaceColor, treatment)) },
        ).then(interactionModifier).then(
            if (motionEnabled) Modifier.clip(shape).then(highlight.modifier).then(highlight.gestureModifier) else Modifier,
        ),
        content = content,
    )
}
