package com.qingyin.a306player.ui.glass

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class GlassPalette(
    val dark: Boolean,
    val background: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val error: Color,
    val glassTint: Color,
    val glassTopHighlight: Color,
    val glassBorder: Color,
    val statusScrim: Color,
    val statusFallback: Color,
    val shadow: Color,
)

object GlassTokens {
    const val StatusHeightDp = 32f
    const val HeaderHeightDp = 48f
    const val MiniPlayerHeightDp = 56f
    const val TouchMinDp = 48f
    const val CardRadiusDp = 20f
    const val RowRadiusDp = 12f
    const val IconRadiusDp = 16f
    const val MotionForwardMs = 190
    const val MotionBackMs = 170
    const val MotionFocusMs = 130
    const val PressMs = 70
    const val ReleaseMs = 120

    val space4 = 4.dp
    val space8 = 8.dp
    val space12 = 12.dp
    val space16 = 16.dp
    val space24 = 24.dp

    // Legacy property names retained for existing screens; A306 readable defaults.
    val title18 = 20.sp
    val row14 = 16.sp
    val auxiliary12 = 14.sp
    val status11 = 13.sp

    val Night = GlassPalette(
        dark = true,
        background = Color(0xFF000000),
        text = Color(0xFFFFFFFF),
        secondary = Color(0xFF99989E),
        accent = Color(0xFF32ACFF),
        error = Color(0xFFFF9999),
        glassTint = Color(0xCC2A292C),
        glassTopHighlight = Color(0x29FFFFFF),
        glassBorder = Color(0x1AFFFFFF),
        statusScrim = Color(0x8F000000),
        statusFallback = Color(0xF21D2731),
        shadow = Color(0x38000000),
    )

    val Day = GlassPalette(
        dark = false,
        background = Color(0xFFEEF1F5),
        text = Color(0xFF18212B),
        secondary = Color(0xFF414C58),
        accent = Color(0xFF9A410F),
        error = Color(0xFFC64141),
        glassTint = Color(0xE0FFFFFF),
        glassTopHighlight = Color(0x66FFFFFF),
        glassBorder = Color(0x1A526170),
        statusScrim = Color(0xC2FFFFFF),
        statusFallback = Color(0xEBFFFFFF),
        shadow = Color(0x1F000000),
    )

    fun isDark(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    fun palette(context: Context): GlassPalette {
        val base = if (isDark(context)) Night else Day
        val accent = CustomBackground.themeColor(context, base.dark) ?: AccentColor.saved(context)?.let { CustomBackground.readable(it, base.dark) } ?: return base
        return base.copy(accent = Color(accent))
    }

    @Composable
    fun rememberPalette(): GlassPalette = if (isSystemInDarkTheme()) Night else Day

    fun statusScrimArgb(context: Context): Int = palette(context).statusScrim.toArgb()
    fun statusFallbackArgb(context: Context): Int = palette(context).statusFallback.toArgb()
    fun statusHairlineArgb(context: Context): Int =
        if (isDark(context)) Color(0x46FFFFFF).toArgb() else Color(0x33526170).toArgb()

    fun glassTintArgb(context: Context): Int = palette(context).glassTint.toArgb()
    fun glassBorderArgb(context: Context): Int = palette(context).glassBorder.toArgb()
    fun glassTopHighlightArgb(context: Context): Int = palette(context).glassTopHighlight.toArgb()
    fun textPrimaryArgb(context: Context): Int = palette(context).text.toArgb()
    fun textSecondaryArgb(context: Context): Int = palette(context).secondary.toArgb()
    fun accentArgb(context: Context): Int = palette(context).accent.toArgb()
}

val LocalGlassPalette = staticCompositionLocalOf { GlassTokens.Night }

internal val GlassPalette.searchTint: Color
    get() = if (dark) Color(0xFF38383B) else Color(0xFFDADCE0)

@Composable
fun GlassTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    remember(context) { GlassOpacity.initialize(context); WallpaperOpacity.load(context) }
    val saved by AccentColor.state.collectAsState()
    LaunchedEffect(Unit) { AccentColor.initialize(context) }
    val base = if (dark) GlassTokens.Night else GlassTokens.Day
    val wallpaperColor by CustomBackground.bingColor.collectAsState()
    val accent = (wallpaperColor?.let { CustomBackground.readable(it, dark) } ?: (saved ?: AccentColor.saved(context))?.let { CustomBackground.readable(it, dark) })?.let { Color(it) } ?: base.accent
    CompositionLocalProvider(
        LocalGlassPalette provides base.copy(accent = accent),
        content = content,
    )
}
