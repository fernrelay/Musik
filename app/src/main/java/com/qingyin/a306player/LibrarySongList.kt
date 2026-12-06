package com.qingyin.a306player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.ui.glass.*
import kotlin.math.abs
import kotlin.math.roundToInt

private val rowShape = RoundedCornerShape(18.dp)
private data class DropAnchor(val moved: String, val destination: Int, val first: Int, val offset: Int)

private suspend fun AwaitPointerEventScope.awaitMotion(down: PointerInputChange): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.first { it.id == down.id }
        if (event.changes.size > 1 || change.isConsumed || !change.pressed ||
            (change.position - down.position).getDistance() >= viewConfiguration.touchSlop) return change
    }
}

/** Gesture ownership stays with the list when recycled rows leave the viewport. */
@Composable
internal fun LibrarySongList(
    tracks: List<LocalTrackEntity>, topInset: Dp, play: (LocalTrackEntity) -> Unit,
    next: (LocalTrackEntity) -> Unit, options: (LocalTrackEntity) -> Unit, dismissOptions: () -> Unit,
    move: (String,String) -> Unit,
) {
    val state = rememberLazyListState()
    ObserveDockTop(state)
    val host=LocalBrowserMenus.current
    val listOrigin=remember {arrayOf(androidx.compose.ui.geometry.Offset.Zero)}
    val palette = LocalGlassPalette.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val currentNext by rememberUpdatedState(next)
    val currentOptions by rememberUpdatedState(options)
    val currentDismiss by rememberUpdatedState(dismissOptions)
    val currentMove by rememberUpdatedState(move)
    var held by remember { mutableStateOf<LocalTrackEntity?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var grabOffset by remember { mutableFloatStateOf(0f) }
    var swipeUri by remember { mutableStateOf<String?>(null) }
    var swipeX by remember { mutableFloatStateOf(0f) }
    var menuShown by remember { mutableStateOf(false) }
    LaunchedEffect(held, dragging) {
        val pressed = held ?: return@LaunchedEffect
        if (!dragging) {
            // Let a deliberate vertical drag start without flashing a menu.
            kotlinx.coroutines.delay(180)
            menuShown = true
            currentOptions(pressed)
        }
    }
    val heldIndex = remember(tracks, held) { held?.let(tracks::indexOf) ?: -1 }
    val headerPx = with(density) { topInset.toPx() }
    val dockPx = with(density) { 88.dp.toPx() }
    val edgePx = with(density) { 42.dp.toPx() }
    fun target(): LazyListItemInfo? {
        val layout = state.layoutInfo
        val localY = fingerY + layout.viewportStartOffset
        return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - localY) }
    }
    val targetKey by remember(state) { derivedStateOf { if (dragging) target()?.key else null } }
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (dragging) {
            val now = withFrameNanos { it }
            val bottom = state.layoutInfo.viewportSize.height - dockPx
            val speed = when {
                fingerY < headerPx + edgePx -> -(headerPx + edgePx - fingerY) / edgePx
                fingerY > bottom - edgePx -> (fingerY - bottom + edgePx) / edgePx
                else -> 0f
            }.coerceIn(-1f, 1f)
            if (speed != 0f) state.scrollBy(speed * edgePx * 12 * ((now-last)/1e9f).coerceAtMost(.05f))
            last = now
        }
    }
    var anchor by remember { mutableStateOf<DropAnchor?>(null) }
    LaunchedEffect(tracks) {
        val drop = anchor ?: return@LaunchedEffect
        if (tracks.getOrNull(drop.destination)?.documentUri == drop.moved) {
            // LazyColumn normally follows the first visible key. After a manual
            // reorder keep the viewport in place instead of following that song.
            state.requestScrollToItem(drop.first.coerceIn(tracks.indices), drop.offset)
        }
        anchor = null
    }
    val gestures = Modifier.pointerInput(tracks, topInset) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed=false, pass=PointerEventPass.Initial)
            if (down.position.y !in headerPx..(size.height - dockPx)) return@awaitEachGesture
            val layout = state.layoutInfo
            val y = down.position.y + layout.viewportStartOffset
            val hit = layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset+it.size } ?: return@awaitEachGesture
            val track = tracks.getOrNull(hit.index)?.takeIf { it.documentUri == hit.key } ?: return@awaitEachGesture
            var keepMenu = false
            try {
                val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitMotion(down) }
                if (early != null) {
                    val delta = early.position-down.position
                    if (!early.pressed || early.isConsumed || currentEvent.changes.size != 1 ||
                        delta.x <= abs(delta.y)*1.25f || !track.readable) return@awaitEachGesture
                    val threshold = 72.dp.toPx()
                    early.consume()
                    swipeUri = track.documentUri
                    swipeX = delta.x.coerceIn(0f,threshold*1.5f)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull()?.takeIf { it.id==down.id && !it.isConsumed } ?: break
                        swipeX=(change.position.x-down.position.x).coerceIn(0f,threshold*1.5f)
                        change.consume()
                        if (!change.pressed) {
                            if (swipeX >= threshold) currentNext(track)
                            break
                        }
                    }
                } else {
                    val touch=listOrigin[0]+down.position
                    host?.origin=MenuOrigin(androidx.compose.ui.geometry.Rect(touch,touch),true)
                    held = track
                    fingerY = down.position.y
                    grabOffset = y-hit.offset
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull()?.takeIf { it.id==down.id && !it.isConsumed } ?: break
                        fingerY = change.position.y
                        if (!dragging && abs(fingerY-down.position.y) > viewConfiguration.touchSlop) {
                            dragging = true
                            if (menuShown) { currentDismiss(); menuShown = false }
                        }
                        change.consume()
                        if (!change.pressed) {
                            if (!dragging) {
                                keepMenu = true
                                if (!menuShown) currentOptions(track)
                            }
                            else target()?.takeIf { it.key != track.documentUri }?.let { target ->
                                anchor = DropAnchor(track.documentUri, target.index, state.firstVisibleItemIndex,
                                    state.firstVisibleItemScrollOffset)
                                currentMove(track.documentUri, target.key as String)
                            }
                            break
                        }
                    }
                }
            } finally {
                if (menuShown && !keepMenu) currentDismiss()
                menuShown=false; held=null; dragging=false; swipeUri=null; swipeX=0f
            }
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned {listOrigin[0]=it.positionInWindow()}.then(gestures).clipToBounds()) {
        LazyColumn(Modifier.fillMaxSize(),state=state,
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=topInset+8.dp,bottom=172.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            itemsIndexed(tracks,key={_,track->track.documentUri}) { index,track ->
                val id=track.documentUri
                val active=held?.documentUri==id
                val offset=if(swipeUri==id) swipeX else 0f
                Box(Modifier.fillMaxWidth().animateItem().clip(rowShape)) {
                    if(offset>0f) Box(Modifier.width(with(density){offset.toDp()}).fillMaxHeight()
                        .align(Alignment.CenterStart).clipToBounds()) {
                        Text("下一首",color=palette.accent,fontSize=14.sp,
                            modifier=Modifier.align(Alignment.Center),maxLines=1,softWrap=false)
                    }
                    TrackCard(track,Modifier.fillMaxWidth().graphicsLayer {
                        translationX=offset
                        alpha=if(dragging && active) .25f else 1f
                    }.mediaPress(enabled=track.readable) { play(track) }.semantics {
                        onLongClick("歌曲选项") { options(track);true }
                        customActions=buildList {
                            if(track.readable) add(CustomAccessibilityAction("下一首播放") {next(track);true})
                            if(index>0) add(CustomAccessibilityAction("上移") {move(id,tracks[index-1].documentUri);true})
                            if(index<tracks.lastIndex) add(CustomAccessibilityAction("下移") {move(id,tracks[index+1].documentUri);true})
                        }
                    },active)
                    if(targetKey==id && !active) {
                        val before = index < heldIndex
                        Spacer(Modifier.align(if(before) Alignment.TopCenter else Alignment.BottomCenter)
                            .fillMaxWidth().height(3.dp).background(palette.accent))
                    }
                }
            }
        }
        val floating=held
        if(dragging && floating!=null) TrackCard(floating,Modifier.offset { IntOffset(0,(fingerY-grabOffset).roundToInt()) }
            .padding(horizontal=16.dp).fillMaxWidth().clearAndSetSemantics {},true)
    }
}

@Composable
private fun TrackCard(track:LocalTrackEntity, modifier:Modifier, active:Boolean) {
    val p=LocalGlassPalette.current
    GlassSurface(modifier,shape=rowShape,panelColor=if(active) p.background.copy(alpha=.97f) else null) {
        Row(Modifier.padding(12.dp).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
            LocalCover(track,Modifier.size(52.dp))
            Column(Modifier.weight(1f).padding(start=12.dp,end=6.dp)) {
                Text(track.title,color=p.text,fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(track.artist.ifBlank { "未知艺术家" },color=p.secondary,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=4.dp))
            }
            Icon(painterResource(R.drawable.ic_glass_play),"播放 ${track.title}",tint=p.secondary,modifier=Modifier.size(18.dp))
        }
    }
}
