package com.qingyin.a306player.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.material.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy

/** A live, feathered header. Only the scrolling content and wallpaper feed its filter.
 * Foreground controls sample the finished frost, never themselves or sibling controls.
 * [topInset] includes the measured header (and status bar), but not its fading tail.
 */
@Composable
fun FrostedPage(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
    onTop: (() -> Unit)? = null,
    hideCompactHeader:Boolean=false,
    restingFrostOverlap:Dp=40.dp,
    compactHeader:(@Composable ()->Unit)?=null,
    compactActions: (@Composable () -> Unit)? = null,
    header: @Composable () -> Unit,
    content: @Composable (topInset: Dp) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val density = LocalDensity.current
    val wallpaper = LocalPageBackdrop.current
    val scrolling = rememberLayerBackdrop()
    val frost = rememberLayerBackdrop()
    val source = if (wallpaper != null) rememberCombinedBackdrop(wallpaper, scrolling) else scrolling
    val controlSource = rememberCombinedBackdrop(source, frost)
    val headerRange=remember {FloatArray(1)}
    val statusHeight=WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val compactHeight=statusHeight+if(hideCompactHeader) 0.dp else 56.dp
    var collapse by rememberSaveable {mutableFloatStateOf(0f)}
    var snap by remember {mutableStateOf<Job?>(null)}
    val scope=rememberCoroutineScope()
    val canCollapse by rememberUpdatedState(title!=null)
    fun expand() {
        onTop?.invoke();snap?.cancel()
        snap=scope.launch {animate(collapse,0f,animationSpec=tween(200, easing=FastOutSlowInEasing)) {value,_->collapse=value}}
    }
    val scroll=remember {
        object:NestedScrollConnection {
            override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset {
                if(!canCollapse || available.y>=0 || source!=NestedScrollSource.UserInput) return Offset.Zero
                snap?.cancel()
                val old=collapse;collapse=(collapse-available.y).coerceIn(0f,headerRange[0])
                return Offset(0f,old-collapse)
            }
            override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset {
                if(!canCollapse || available.y<=0 || source!=NestedScrollSource.UserInput) return Offset.Zero
                snap?.cancel()
                val old=collapse;collapse=(collapse-available.y).coerceIn(0f,headerRange[0])
                return Offset(0f,old-collapse)
            }
            override suspend fun onPreFling(available:Velocity):Velocity {
                if(canCollapse && collapse>0f && collapse<headerRange[0]) {
                    snap?.cancel()
                    val target=if(available.y< -100f || (available.y<=100f && collapse>headerRange[0]*.5f)) headerRange[0] else 0f
                    snap=scope.launch {animate(collapse,target,animationSpec=tween(180,easing=FastOutSlowInEasing)) {value,_->collapse=value}}
                }
                return Velocity.Zero
            }
        }
    }

    SubcomposeLayout(modifier.fillMaxSize().nestedScroll(scroll).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) { bounds ->
        val loose=bounds.copy(minHeight=0)
        val large=subcompose("large") {
            CompositionLocalProvider(LocalPageBackdrop provides controlSource) {
                Column(Modifier.fillMaxWidth().statusBarsPadding()){header()}
            }
        }.single().measure(loose)
        val fullHeight=large.height.toDp()
        val range=(fullHeight-compactHeight).toPx().coerceAtLeast(0f)
        headerRange[0]=range
        val offset=collapse.coerceIn(0f,range)
        val progress=if(range>0f) offset/range else 0f
        val shownHeight=fullHeight-offset.toDp()
        val feather=40.dp
        // Keep the full feather. The library starts its fade inside the header so the first row stays legible.
        val overhang=restingFrostOverlap+(feather-restingFrostOverlap)*progress
        val scene=subcompose("scene") {
        Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(scrolling)) { CompositionLocalProvider(LocalHeaderAtTop provides (offset < 1f)) { content(shownHeight) } }
        // Mask the entire optical/tint result, not the title or touch targets. No
        // opaque rectangle or separate fake-gradient strip at the bottom edge.
        Box(Modifier.fillMaxWidth().height(shownHeight + overhang)
            .layerBackdrop(frost)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val start = ((size.height - feather.toPx() - 8.dp.toPx()) / size.height).coerceIn(0f, .99f)
                drawRect(Brush.verticalGradient(
                    0f to Color.White, start to Color.White,
                    (start + (1f-start)*.45f) to Color.White.copy(alpha=.62f),
                    1f to Color.Transparent,
                ), blendMode=BlendMode.DstIn)
            }
            .drawBackdrop(
                backdrop=source, shape={RectangleShape},
                effects={vibrancy(); blur(28.dp.toPx())},
                highlight=null, shadow=null,
                onDrawSurface={
                    drawRect(Brush.verticalGradient(listOf(
                        GlassOpacity.tint(palette.background.copy(alpha=if(palette.dark) .58f else .70f)),
                        GlassOpacity.tint(palette.background.copy(alpha=if(palette.dark) .30f else .42f)),
                    )))
                },
            ))
        CompositionLocalProvider(LocalPageBackdrop provides controlSource) {
            Box(Modifier.fillMaxWidth().height(shownHeight).clipToBounds()) {
                if(title!=null && !hideCompactHeader && progress>.4f) {
                    if(compactHeader!=null) Box(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp)
                        .graphicsLayer {alpha=((progress-.4f)/.6f).coerceIn(0f,1f)},contentAlignment=Alignment.Center) {compactHeader()}
                    else Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp)
                        .graphicsLayer {alpha=((progress-.4f)/.6f).coerceIn(0f,1f)}
                        .clickable(interactionSource=remember {MutableInteractionSource()},indication=null){}
                        .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        GlassIconButton(R.drawable.ic_glass_back,if(onBack!=null) "返回上一级" else "返回顶部",{
                            if(onBack!=null) onBack() else expand()
                        })
                        Text(title,color=palette.text,fontSize=17.sp,fontWeight=FontWeight.SemiBold,
                            maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f).padding(horizontal=6.dp))
                        if(compactActions==null) Spacer(Modifier.width(48.dp))
                        compactActions?.invoke()
                    }
                }
            }
        }
        }
        }.single().measure(bounds)
        layout(bounds.maxWidth,bounds.maxHeight) {
            scene.place(0,0)
            if(progress<.4f) large.placeWithLayer(0,0) {
                alpha=(1f-progress*2.5f).coerceIn(0f,1f)
                translationY=-offset*.35f
            }
        }
    }
}
