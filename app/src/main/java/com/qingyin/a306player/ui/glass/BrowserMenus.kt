package com.qingyin.a306player.ui.glass

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.qingyin.a306player.LocalBrowserPageActive
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.PodMotion
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt

internal data class MenuOrigin(val bounds: Rect, val preview: Boolean)
internal class BrowserMenuHost { var origin: MenuOrigin? = null }
internal val LocalBrowserMenus = staticCompositionLocalOf<BrowserMenuHost?> { null }
internal val LocalExpandDock = staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalHeaderAtTop = compositionLocalOf { true }

/** Coordinates belong to the visible popover; recycled or dismissed actions unregister. */
private class MenuDrag {
    class Target(var coordinates:LayoutCoordinates?=null, val run:()->Unit)
    val targets=mutableSetOf<Target>()
    var hovered by mutableStateOf<Target?>(null)
    var panel:LayoutCoordinates?=null
    fun hit(point:androidx.compose.ui.geometry.Offset):Target? {
        val location=panel?.takeIf {it.isAttached}?.localToWindow(point) ?: return null
        return targets.firstOrNull {it.coordinates?.takeIf {c->c.isAttached}?.boundsInWindow()?.contains(location)==true}
    }
}
private val LocalMenuPerform=staticCompositionLocalOf<((()->Unit)->Unit)?> {null}
private val LocalMenuDrag=staticCompositionLocalOf<MenuDrag?> {null}

@Composable internal fun ObserveDockTop(scroll: ScrollableState) {
    val active = LocalBrowserPageActive.current
    val expand = LocalExpandDock.current
    val header = rememberUpdatedState(LocalHeaderAtTop.current)
    LaunchedEffect(scroll, active) {
        if (active) snapshotFlow { !scroll.canScrollBackward && header.value }.drop(1).collect { if (it) expand() }
    }
}

/** Store the bounds at activation, so recycling a row cannot move its open menu. */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.mediaPress(enabled: Boolean = true, shape: Shape = RoundedCornerShape(14.dp),
    hold: (() -> Unit)? = null, anchor: Boolean = false, click: () -> Unit): Modifier = composed {
    val host = LocalBrowserMenus.current
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val interaction = remember { MutableInteractionSource() }
    val down by interaction.collectIsPressedAsState()
    val drag=LocalMenuDrag.current
    val perform=LocalMenuPerform.current
    val latestClick=rememberUpdatedState<()->Unit> {if(perform!=null) perform(click) else click()}
    val target=remember(drag){if(drag!=null) MenuDrag.Target {latestClick.value()} else null}
    DisposableEffect(drag,target,enabled) {
        if(enabled && target!=null) drag?.targets?.add(target)
        onDispose {if(target!=null) drag?.targets?.remove(target)}
    }
    val active=down || (target!=null && drag?.hovered===target)
    val strength by animateFloatAsState(if (active) 1f else 0f, tween(if (active) 65 else 150), label = "菜单按压")
    val ink = LocalGlassPalette.current.text
    fun invoke(preview: Boolean, action: () -> Unit) {
        if (anchor) coordinates[0]?.takeIf { it.isAttached }?.let { host?.origin = MenuOrigin(it.boundsInWindow(), preview) }
        action()
    }
    this.then(if (anchor || target!=null) Modifier.onGloballyPositioned { coordinates[0] = it;target?.coordinates=it } else Modifier)
        .graphicsLayer { scaleX = 1f - strength * .018f; scaleY = scaleX }
        .clip(shape).background(ink.copy(alpha = strength * .115f))
        .combinedClickable(interactionSource = interaction, indication = null, enabled = enabled,
            onLongClick = hold?.let { { invoke(true, it) } }, onClick = { invoke(false, latestClick.value) })
}

@Composable internal fun BrowserPopover(
    dismiss: () -> Unit, title: String? = null, preview: (@Composable () -> Unit)? = null,
    scrollContent: Boolean = true, content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalBrowserMenus.current
    val origin = remember(host) { host?.origin }
    val motion = PodMotion.enabled(LocalView.current)
    var closing by remember { mutableStateOf(false) }
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    val latestDismiss by rememberUpdatedState(dismiss)
    var pending by remember {mutableStateOf<(() -> Unit)?>(null)}
    val perform:(() -> Unit)->Unit={action->if(!closing && pending==null) pending=action}
    LaunchedEffect(closing,pending) {
        val exiting=closing || pending!=null
        progress.animateTo(if (exiting) 0f else 1f, tween(if (!motion) 0 else if (exiting) 150 else 235,
            easing = FastOutSlowInEasing))
        if (closing) latestDismiss() else pending?.let {action->action();pending=null}
    }
    BackHandler { closing = true }
    val density = LocalDensity.current
    var windowOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { windowOrigin = it.positionInWindow() }) {
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp
        val bottom = maxOf(WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding(),WindowInsets.ime.asPaddingValues().calculateBottomPadding()) + 8.dp
        val width = minOf(maxWidth - 24.dp, 260.dp)
        val availableHeight = (maxHeight - top - bottom).coerceAtLeast(1.dp)
        val bounds = origin?.bounds?.translate(-windowOrigin)
        Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha = progress.value *
            (if (preview == null) .07f else .23f))).semantics { contentDescription = if(title==null) "关闭" else "收起菜单" }
            .clickable(remember { MutableInteractionSource() }, indication = null) { closing = true })
        val fullWidth = constraints.maxWidth
        val fullHeight = constraints.maxHeight
        var pivot by remember { mutableStateOf(TransformOrigin(.85f, .12f)) }
        Column(Modifier.layout { measurable, constraints ->
            val child = measurable.measure(constraints.copy(minWidth=0,minHeight=0))
            val side = 12.dp.roundToPx()
            val safeTop = top.roundToPx()
            val safeEnd = (fullHeight - bottom.roundToPx() - child.height).coerceAtLeast(safeTop)
            val x = if (bounds == null) (fullWidth - child.width)/2 else
                (if (bounds.center.x > fullWidth/2) bounds.right.roundToInt()-child.width else bounds.left.roundToInt())
            val left = x.coerceIn(side, (fullWidth-child.width-side).coerceAtLeast(side))
            val y = bounds?.let {
                val below=it.bottom.roundToInt()+4.dp.roundToPx()
                val above=it.top.roundToInt()-child.height-4.dp.roundToPx()
                when { below<=safeEnd -> below; above>=safeTop -> above
                    it.center.y<fullHeight*.52f -> it.top.roundToInt(); else -> it.bottom.roundToInt()-child.height }
            }
                ?: (fullHeight-child.height)/2
            val yPos = y.coerceIn(safeTop,safeEnd)
            pivot = TransformOrigin(((bounds?.center?.x ?: fullWidth*.5f)-left).div(child.width.coerceAtLeast(1)).coerceIn(0f,1f),
                ((bounds?.center?.y ?: fullHeight*.5f)-yPos).div(child.height.coerceAtLeast(1)).coerceIn(0f,1f))
            layout(fullWidth,fullHeight) { child.place(left,yPos) }
        }.width(width).heightIn(max = availableHeight).graphicsLayer {
            val f = progress.value
            transformOrigin = pivot; alpha = (f*2).coerceAtMost(1f)
            scaleX = .35f+.65f*f; scaleY = .17f+.83f*f
        }, verticalArrangement=Arrangement.spacedBy(7.dp)) {
            if (preview != null) ReadableGlassPanel(Modifier.fillMaxWidth()) { Box(Modifier.padding(12.dp)) { preview() } }
            val drag=remember {MenuDrag()}
            val scroll=rememberScrollState()
            CompositionLocalProvider(LocalMenuDrag provides drag,LocalMenuPerform provides (if(title==null) perform else null)) {
            ReadableGlassPanel(Modifier.fillMaxWidth().semantics { paneTitle = title ?: "操作菜单" }) {
                Column(Modifier.fillMaxWidth().onGloballyPositioned {drag.panel=it}
                    .pointerInput(drag,scroll) {
                        awaitEachGesture {
                            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                            if(drag.hit(down.position)==null) return@awaitEachGesture
                            var sliding=false
                            try {
                                do {
                                    val event=awaitPointerEvent(PointerEventPass.Initial)
                                    val change=event.changes.singleOrNull()?.takeIf {it.id==down.id && !it.isConsumed} ?: break
                                    if(!sliding && (change.position-down.position).getDistance()>viewConfiguration.touchSlop) {
                                        if(scroll.maxValue>0 && change.uptimeMillis-down.uptimeMillis<200) break
                                        sliding=true
                                    }
                                    if(sliding) {
                                        drag.hovered=drag.hit(change.position)
                                        change.consume()
                                        if(!change.pressed) drag.hovered?.run?.invoke()
                                    }
                                } while(change.pressed)
                            } finally {drag.hovered=null}
                        }
                    }.clip(RoundedCornerShape(28.dp))
                    .pointerInput(Unit) { /* Hit-test the panel independently of the dismissal backdrop. */ }
                    .then(if(scrollContent) Modifier.verticalScroll(scroll) else Modifier)
                    .padding(horizontal=10.dp,vertical=8.dp)) {
                    content()
                }
            }
            }
        }
    }
}
