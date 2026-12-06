package com.qingyin.a306player.ui.glass

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.kyant.backdrop.backdrops.*
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.UiAppearance
import kotlin.math.roundToInt

enum class GlassTreatment { Control, Navigation, SearchField, Panel }

internal object GlassOpacity {
    private const val key = "glass-tint-strength"
    private var initialized = false
    var strength by mutableFloatStateOf(.35f)
        private set
    fun initialize(context: Context) {
        if (!initialized) {
            strength = UiAppearance.prefs(context).getFloat(key, .35f).coerceIn(0f, 1f)
            initialized = true
        }
    }
    fun preview(value: Float) { strength = value.coerceIn(0f, 1f) }
    fun save(context: Context) { UiAppearance.prefs(context).edit().putFloat(key, strength).apply() }
    fun tint(base: Color, treatment: GlassTreatment = GlassTreatment.Control): Color {
        // The same slider controls different optical surfaces. Navigation transmits the
        // artwork. Reading surfaces must still support text over a pure white/black cover.
        val alpha = when (treatment) {
            GlassTreatment.Navigation -> (if (base.red > .7f) .23f else .07f) + .45f * strength
            GlassTreatment.SearchField -> .37f + .42f * strength
            GlassTreatment.Panel -> .79f + .17f * strength
            GlassTreatment.Control -> if (strength < .35f)
                base.alpha * (.45f + .55f * strength / .35f)
            else base.alpha + (.93f - base.alpha).coerceAtLeast(0f) * (strength - .35f) / .65f
        }
        return base.copy(alpha = alpha.coerceIn(0f, 1f))
    }
}

@Composable internal fun GlassOpacityDialog(close: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalGlassPalette.current
    DisposableEffect(context) { onDispose { GlassOpacity.save(context) } }
    FullFrostedDialog("液态玻璃透明度",close,maxBodyHeight=540.dp) {
        val scenery = rememberLayerBackdrop()
        Box(Modifier.fillMaxWidth().aspectRatio(1.10f).clip(RoundedCornerShape(24.dp))) {
            Image(painterResource(R.drawable.glass_park_preview),null,Modifier.matchParentSize().layerBackdrop(scenery),contentScale=ContentScale.Crop)
            CompositionLocalProvider(LocalPageBackdrop provides scenery) {
                Row(Modifier.align(Alignment.BottomCenter).padding(12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    LiquidGlassSurface(Modifier.size(44.dp),shape=CircleShape,treatment=GlassTreatment.Navigation) {
                        Icon(painterResource(R.drawable.ic_browse_sort),null,Modifier.size(21.dp).align(Alignment.Center),tint=palette.text)
                    }
                    LiquidGlassSurface(Modifier.weight(1f).height(44.dp),shape=CircleShape,surfaceColor=palette.searchTint,treatment=GlassTreatment.SearchField) {
                        Row(Modifier.fillMaxSize().padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_glass_search),null,Modifier.size(18.dp),tint=palette.text)
                            Text("搜索",Modifier.padding(start=8.dp),color=palette.text,fontSize=16.sp)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(palette.text.copy(alpha=.09f))
            .padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically) {
            TintEndpoint(false)
            val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
            Box(Modifier.weight(1f).height(48.dp).padding(horizontal=6.dp),contentAlignment=Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val center=size.height/2
                    val pad=10.dp.toPx()
                    val span=(size.width-2*pad).coerceAtLeast(0f)
                    val position=pad+span*(if(rtl) 1f-GlassOpacity.strength else GlassOpacity.strength)
                    drawRoundRect(palette.text.copy(alpha=.16f),Offset(pad,center-2.dp.toPx()),
                        Size(span,4.dp.toPx()),CornerRadius(2.dp.toPx()))
                    listOf(.08f,.5f,.92f).forEach {drawCircle(palette.secondary.copy(alpha=.34f),1.4.dp.toPx(),Offset(pad+it*span,center+8.dp.toPx()))}
                    drawRoundRect(palette.text,Offset(position-14.dp.toPx(),center-10.dp.toPx()),
                        Size(28.dp.toPx(),20.dp.toPx()),CornerRadius(10.dp.toPx()))
                }
                Slider(value=GlassOpacity.strength,onValueChange=GlassOpacity::preview,
                    onValueChangeFinished={GlassOpacity.save(context)},modifier=Modifier.fillMaxSize()
                        .semantics { contentDescription="玻璃色调"; stateDescription="${(GlassOpacity.strength*100).roundToInt()}%" },
                    colors=SliderDefaults.colors(thumbColor=Color.Transparent,activeTrackColor=Color.Transparent,inactiveTrackColor=Color.Transparent))
            }
            TintEndpoint(true)
        }
        Text("向左滑动可透出更多背景，向右滑动可提高文字和控件的对比度。",color=palette.secondary,fontSize=13.sp)
    }
}

@Composable private fun TintEndpoint(tinted:Boolean) {
    val color=LocalGlassPalette.current.secondary
    Canvas(Modifier.size(22.dp)) {
        val shape=Size(size.width*.68f,size.height*.5f)
        val r=CornerRadius(3.dp.toPx())
        drawRoundRect(color,Offset(1.dp.toPx(),size.height*.2f),shape,r,style=Stroke(1.4.dp.toPx()))
        val front=Offset(size.width*.28f,size.height*.36f)
        if(tinted) drawRoundRect(color,front,shape,r) else drawRoundRect(color,front,shape,r,style=Stroke(1.4.dp.toPx()))
    }
}
