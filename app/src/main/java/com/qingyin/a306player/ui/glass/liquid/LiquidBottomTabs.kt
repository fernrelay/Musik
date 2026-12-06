/* Copyright 2025 Kyant. Apache-2.0.
 * Source: AndroidLiquidGlass eada9a8600142c1bd6a5c5fc143d06f599cdfaef.
 * Musik adaptations: relocated package; RoundedCornerShape capsule, clipped press highlight.
 * See assets/licenses/backdrop-NOTICE.txt. Optical and elastic drag equations retained.
 */
package com.qingyin.a306player.ui.glass.liquid

import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.qingyin.a306player.ui.glass.liquid.DampedDragAnimation
import com.qingyin.a306player.ui.glass.liquid.InteractiveHighlight
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import androidx.compose.foundation.shape.RoundedCornerShape
import com.qingyin.a306player.ui.glass.GlassTreatment
import kotlin.math.abs

@Composable
fun LiquidBottomTabs(
    selectedTabIndex: () -> Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    modifier: Modifier = Modifier,
    height: Dp = 64.dp,
    treatment: GlassTreatment = GlassTreatment.Control,
    surfaceFinish: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val palette = com.qingyin.a306player.ui.glass.LocalGlassPalette.current
    val isLightTheme = !palette.dark
    val accentColor = palette.accent
    val containerColor =
        if (isLightTheme) Color(0xFFFAFAFA).copy(0.4f)
        else if (treatment == GlassTreatment.Navigation) Color(0xFF515156)
        else Color(0xFF121212).copy(0.4f)

    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier,
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val selected = androidx.compose.runtime.rememberUpdatedState(selectedTabIndex)
        val commit = androidx.compose.runtime.rememberUpdatedState(onTabSelected)
        val dampedDragAnimation = remember(tabsCount) {
            DampedDragAnimation(selected.value(), tabsCount - 1, animationScope)
        }
        val selectedIndex = selectedTabIndex()
        LaunchedEffect(selectedIndex) { dampedDragAnimation.select(selectedIndex) }
        val lift by androidx.compose.animation.core.animateFloatAsState(
            if (dampedDragAnimation.pressed) 1f else 0f,
            spring(.72f, 520f), label = "lens lift")
        val interactiveHighlight = remember(animationScope, tabWidth, isLtr, dampedDragAnimation) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, offset ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidth
                        else size.width - (dampedDragAnimation.value + 0.5f) * tabWidth,
                        size.height / 2f
                    )
                }
            )
        }

        Box(Modifier.fillMaxWidth().then(dampedDragAnimation.gesture(tabWidth, isLtr,
            { selected.value() }, { commit.value(it) })), contentAlignment = Alignment.CenterStart) {
            Row(
                Modifier
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { RoundedCornerShape(50) },
                        effects = {
                            vibrancy()
                            blur((if (treatment == GlassTreatment.Navigation) (.45f + 1.6f * com.qingyin.a306player.ui.glass.GlassOpacity.strength).dp else 8.dp).toPx())
                            lens(13.dp.toPx(), 19.dp.toPx())
                        },
                        layerBlock = {
                            val progress = lift.coerceIn(0f, 1f)
                            val scale = lerp(1f, 1f + 16f.dp.toPx() / size.width, progress)
                            scaleX = scale
                            scaleY = scale
                        },
                        onDrawSurface = { drawRect(com.qingyin.a306player.ui.glass.GlassOpacity.tint(containerColor, treatment)) }
                    )
                    .then(surfaceFinish)
                    .clip(RoundedCornerShape(50))
                    .then(interactiveHighlight.modifier)
                    .height(height)
                    .fillMaxWidth()
                    .padding(4f.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )

            CompositionLocalProvider(
                LocalLiquidBottomTabScale provides {
                    lerp(1f, 1.12f, lift.coerceIn(0f, 1f))
                }
            ) {
                Row(
                    Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { RoundedCornerShape(50) },
                            effects = {
                                val progress = lift.coerceIn(0f, 1f)
                                vibrancy()
                                blur((if (treatment == GlassTreatment.Navigation) (.45f + 1.6f * com.qingyin.a306player.ui.glass.GlassOpacity.strength).dp else 8.dp).toPx())
                                lens(
                                    24f.dp.toPx() * progress,
                                    24f.dp.toPx() * progress
                                )
                            },
                            highlight = {
                                val progress = lift.coerceIn(0f, 1f)
                                Highlight.Default.copy(alpha = progress)
                            },
                            onDrawSurface = {
                                drawRect(com.qingyin.a306player.ui.glass.GlassOpacity.tint(containerColor, treatment))
                                if (treatment == GlassTreatment.Navigation) {
                                    val plate = if (isLightTheme) Color.White.copy(alpha=.39f) else Color.Black.copy(alpha=.32f)
                                    drawRect(plate, alpha=1f - .48f * lift.coerceIn(0f, 1f))
                                }
                            }
                        )
                        .clip(RoundedCornerShape(50))
                    .then(interactiveHighlight.modifier)
                        .height(height - 8.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 4f.dp)
                        .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }

            Box(
                Modifier
                    .padding(horizontal = 4f.dp)
                    .graphicsLayer {
                        translationX =
                            if (isLtr) dampedDragAnimation.value * tabWidth
                            else -dampedDragAnimation.value * tabWidth
                    }
                    .then(interactiveHighlight.gestureModifier)
                    .drawBackdrop(
                        backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                        shape = { RoundedCornerShape(50) },
                        effects = {
                            val progress = lift.coerceIn(0f, 1f)
                            lens(
                                (5f + 7f * progress).dp.toPx(),
                                (6f + 11f * progress).dp.toPx(),
                                chromaticAberration = true
                            )
                        },
                        highlight = {
                            val progress = lift.coerceIn(0f, 1f)
                            Highlight.Default.copy(alpha = progress)
                        },
                        shadow = {
                            val progress = lift.coerceIn(0f, 1f)
                            Shadow(alpha = progress * .4f)
                        },
                        innerShadow = {
                            val progress = lift.coerceIn(0f, 1f)
                            InnerShadow(
                                radius = 8f.dp * progress,
                                alpha = progress
                            )
                        },
                        layerBlock = {
                            val speed = (abs(dampedDragAnimation.velocity) / 13f).coerceIn(0f, 1f)
                            scaleX = 1f + .105f * lift + .13f * speed
                            scaleY = 1f + .12f * lift - .075f * speed
                        },
                        onDrawBehind = {
                            drawRect(Color.Red, blendMode = BlendMode.Clear)
                        },
                        onDrawSurface = {
                            val progress = lift.coerceIn(0f, 1f)
                            drawRect(
                                if (isLightTheme) Color.Black.copy(0.1f)
                                else Color.White.copy(0.1f),
                                alpha = if (treatment == GlassTreatment.Navigation) 0f else 1f - progress
                            )
                            drawRect(Color.Black.copy(alpha = 0.03f * progress))
                        }
                    )
                    .then(surfaceFinish)
                    .height(height - 8.dp)
                    .fillMaxWidth(1f / tabsCount)
            )
        }
    }
}
