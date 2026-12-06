package com.qingyin.a306player.ui.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.PodMotion
import com.qingyin.a306player.ui.glass.liquid.LiquidSurface
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop

/**
 * The only backdrop a Compose page may hand to a liquid surface.  It records the
 * sharp background sibling in [AppScaffold], never a card, row, or its own text.
 */
val LocalPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun AppScaffold(
    background: ImageBitmap?,
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    miniPlayer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    GlassTheme {
        val pageBackdrop = rememberLayerBackdrop { drawContent() }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().layerBackdrop(pageBackdrop)) { GlassBackground(background) }
            Box(Modifier.fillMaxSize().blur(16.dp)) { GlassBackground(background) }
            CompositionLocalProvider(LocalPageBackdrop provides pageBackdrop) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                PageHeader(title = title, onBack = onBack, actions = actions)
                Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(Modifier.fillMaxSize().widthIn(max = 560.dp)) {
                        content()
                    }
                }
                if (miniPlayer != null) {
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.fillMaxWidth().widthIn(max = 560.dp)) {
                            miniPlayer()
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }
            }
            }
        }
    }
}

@Composable
fun PageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val backdrop = LocalPageBackdrop.current
    val content: @Composable BoxScope.() -> Unit = {
        PageHeaderContent(title = title, onBack = onBack, actions = actions)
    }
    if (backdrop != null) {
        // The title and buttons live above the filter.  The reference component
        // samples only GlassBackground through LocalPageBackdrop.
        GlassSurface(
            modifier = modifier.fillMaxWidth().height(GlassTokens.HeaderHeightDp.dp),
            shape = RoundedCornerShape(50),
            panelColor = LocalGlassPalette.current.glassTint.copy(alpha = .55f),
            content = content,
        )
    } else {
        Box(modifier.fillMaxWidth().height(GlassTokens.HeaderHeightDp.dp), content = content)
    }
}

@Composable
private fun PageHeaderContent(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val palette = LocalGlassPalette.current
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = R.drawable.ic_glass_back,
            contentDescription = "返回",
            onClick = onBack,
        )
        Text(
            title,
            color = palette.text,
            fontSize = GlassTokens.title18,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(GlassTokens.CardRadiusDp.dp),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    panelColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalGlassPalette.current
    val panel = panelColor ?: palette.glassTint.copy(alpha = .22f)
    Box(
        modifier
            .background(panel, shape),
    ) {
        Box(Modifier.padding(contentPadding), content = content)
    }
}

/**
 * A quiet flat glass control that only grows the liquid lens while pressed.
 * The close button keeps the permanent liquid surface; this is for action rows.
 */
@Composable
fun PressGlassSurface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(18.dp),
    surfaceColor: Color = LocalGlassPalette.current.glassTint.copy(alpha = .22f),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick,
        ),
    ) {
        if (pressed) {
            LiquidGlassSurface(
                modifier = Modifier.matchParentSize(),
                shape = shape,
                surfaceColor = surfaceColor,
            ) {}
        } else {
            GlassSurface(
                modifier = Modifier.matchParentSize(),
                shape = shape,
                panelColor = GlassOpacity.tint(surfaceColor),
            ) {}
        }
        Box(Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Use one live material per meaningful Compose region (header, hero, mini player
 * or dialog), not one per Recycler/Lazy list row.  The fallback keeps pages safe
 * while a screen is being migrated or on a composition without AppScaffold.
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(50),
    surfaceColor: Color = LocalGlassPalette.current.glassTint.copy(alpha = .24f),
    interactionModifier: Modifier = Modifier,
    blurRadius: Dp = 2.dp,
    treatment: GlassTreatment = GlassTreatment.Control,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = LocalPageBackdrop.current
    if (backdrop == null) {
        GlassSurface(
            modifier = modifier,
            shape = shape,
            panelColor = GlassOpacity.tint(surfaceColor, treatment),
            content = content,
        )
        return
    }
    LiquidSurface(
        backdrop = backdrop,
        modifier = modifier,
        shape = shape,
        surfaceColor = surfaceColor,
        blurRadius = blurRadius,
        treatment = treatment,
        motionEnabled = PodMotion.enabled(LocalView.current),
        interactionModifier = interactionModifier,
        content = content,
    )
}

@Composable
fun GlassIconButton(
    icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 48.dp,
    surfaceSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    val palette = LocalGlassPalette.current
    Box(
        modifier.size(size).semantics { this.contentDescription = contentDescription }
            .mediaPress(enabled=enabled,shape=CircleShape,anchor=true,click=onClick),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(
            modifier = Modifier.size(surfaceSize),
            shape = CircleShape,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (enabled) palette.text else palette.secondary.copy(alpha = .45f),
                modifier = Modifier.align(Alignment.Center).size(iconSize),
            )
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val palette = LocalGlassPalette.current
    Text(
        text,
        color = palette.secondary,
        fontSize = GlassTokens.status11,
        fontWeight = FontWeight.Medium,
        letterSpacing = .5.sp,
        modifier = modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
fun MenuRow(
    title: String,
    detail: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accessory: String? = null,
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GlassTokens.RowRadiusDp.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .semantics { contentDescription = if (detail.isBlank()) title else "$title，$detail" }
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    title,
                    color = palette.text,
                    fontSize = GlassTokens.row14,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        color = palette.secondary,
                        fontSize = GlassTokens.auxiliary12,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            if (accessory != null) {
                Text(
                    accessory,
                    color = palette.secondary,
                    fontSize = GlassTokens.auxiliary12,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_glass_forward),
                    contentDescription = null,
                    tint = palette.secondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
fun TrackRow(
    title: String,
    subtitle: String,
    cover: ImageBitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GlassTokens.RowRadiusDp.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                    .background(palette.glassBorder),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Image(
                        painter = BitmapPainter(cover),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_glass_album),
                        contentDescription = null,
                        tint = palette.secondary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    title,
                    color = palette.text,
                    fontSize = GlassTokens.row14,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    color = palette.secondary,
                    fontSize = GlassTokens.auxiliary12,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onMore != null) {
                GlassIconButton(
                    icon = R.drawable.ic_glass_more,
                    contentDescription = "更多",
                    onClick = onMore,
                    size = 48.dp,
                )
            }
        }
    }
}

@Composable
fun MiniPlayer(
    title: String,
    artist: String,
    cover: ImageBitmap?,
    playing: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(50),
        interactionModifier = Modifier.semantics {
            contentDescription = if (artist.isBlank()) title else "$title，$artist"
        }.clickable(interactionSource = interaction, indication = null, onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().height(GlassTokens.MiniPlayerHeightDp.dp)
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                    .background(palette.glassBorder),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Image(
                        painter = BitmapPainter(cover),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_glass_album),
                        contentDescription = null,
                        tint = palette.secondary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    title,
                    color = palette.text,
                    fontSize = GlassTokens.row14,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    artist,
                    color = palette.secondary,
                    fontSize = GlassTokens.auxiliary12,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GlassIconButton(
                icon = if (playing) R.drawable.ic_glass_pause else R.drawable.ic_glass_play,
                contentDescription = if (playing) "暂停" else "播放",
                onClick = onToggle,
            )
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    detail: String,
    icon: Int,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(48.dp),
        )
        Text(
            title,
            color = palette.text,
            fontSize = GlassTokens.title18,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            detail,
            color = palette.secondary,
            fontSize = GlassTokens.auxiliary12,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (actionLabel != null && onAction != null) {
            Box(
                Modifier.padding(top = 16.dp).heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.accent)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(actionLabel, color = palette.background, fontSize = GlassTokens.row14,
                    fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
