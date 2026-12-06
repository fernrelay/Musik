package com.qingyin.a306player

import android.content.Context
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.qingyin.a306player.ui.glass.LocalBrowserMenus
import com.qingyin.a306player.ui.glass.MenuOrigin
import org.json.JSONArray
import kotlin.math.abs

internal class PlaylistOrdering(context: Context) {
    private val prefs = context.getSharedPreferences("playlist-display", Context.MODE_PRIVATE)
    var order by mutableStateOf(runCatching {
        val a = JSONArray(prefs.getString("order","[]"))
        List(a.length()) { a.getString(it) }
    }.getOrDefault(emptyList()))
        private set
    var hidden by mutableStateOf(prefs.getStringSet("hidden", emptySet()).orEmpty().toSet())
        private set
    fun hide(key: String) = persistHidden(hidden + key)
    fun restore(keys: Set<String>) = persistHidden(hidden - keys)
    private fun persistHidden(keys: Set<String>) {
        hidden = keys
        prefs.edit().putStringSet("hidden",keys).apply()
    }
    fun move(visible: List<String>, from: String, to: String) {
        if (from == to || from !in visible || to !in visible) return
        val next = visible.toMutableList().apply { remove(from); add(visible.indexOf(to), from) }
        val keys = visible.toSet()
        val iter = next.iterator()
        order = buildList {
            order.forEach { add(if (it in keys) iter.next() else it) }
            iter.forEachRemaining { add(it) }
        }
        prefs.edit().putString("order",JSONArray(order).toString()).apply()
    }
    fun forget(key: String) {
        order = order - key
        prefs.edit().putString("order",JSONArray(order).toString()).apply()
    }
}

internal class PlaylistDrag {
    var key by mutableStateOf<String?>(null)
    var target by mutableStateOf<String?>(null)
    var y by mutableFloatStateOf(0f)
    var grab by mutableFloatStateOf(0f)
    var moving by mutableStateOf(false)
    fun clear() { key=null; target=null; moving=false }
}

/** Keep the pointer on the list while the dragged row scrolls off screen. A stationary hold opens its menu on release. */
@Composable internal fun playlistGestures(state: LazyListState, drag: PlaylistDrag, keys: List<String>,
    openMenu: (String)->Unit, move: (String,String)->Unit): Modifier {
    val currentKeys by rememberUpdatedState(keys)
    val menu by rememberUpdatedState(openMenu)
    val drop by rememberUpdatedState(move)
    val host = LocalBrowserMenus.current
    val haptics = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    fun target(y: Float) = state.layoutInfo.let { info ->
        info.visibleItemsInfo.filter { it.key in currentKeys }.minByOrNull {
            abs(it.offset + info.beforeContentPadding + it.size / 2f - y)
        }?.key as? String
    }
    LaunchedEffect(drag.moving) {
        if (drag.moving) {
            val margin = 60 * state.layoutInfo.viewportSize.width.coerceAtLeast(1) / 390f
            while (true) {
                withFrameMillis { }
                val info = state.layoutInfo
                val bottom = info.viewportSize.height - info.afterContentPadding
                val top = info.beforeContentPadding.toFloat()
                val dy = when {
                    drag.y < top + margin -> -(top + margin - drag.y)
                    drag.y > bottom - margin -> drag.y - bottom + margin
                    else -> 0f
                }
                if (dy != 0f && state.scrollBy(dy.coerceIn(-margin,margin)*.2f) != 0f) drag.target=target(drag.y)
            }
        }
    }
    return Modifier.onGloballyPositioned { bounds=it.boundsInWindow() }.pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed=false)
            val info = state.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull {
                val top = it.offset + info.beforeContentPadding
                down.position.y >= top && down.position.y < top + it.size && it.key in currentKeys
            } ?: return@awaitEachGesture
            val key = row.key as String
            val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val top = row.offset + info.beforeContentPadding
            drag.key=key
            drag.grab=down.position.y-top
            drag.y=down.position.y
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                while(true) {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    val touch=event.changes.firstOrNull { it.id==hold.id } ?: break
                    if (touch.isConsumed || event.changes.count { it.pressed }>1) break
                    drag.y=touch.position.y
                    if (abs(drag.y-down.position.y)>viewConfiguration.touchSlop) drag.moving=true
                    touch.consume()
                    if (drag.moving) drag.target=target(drag.y)
                    if (!touch.pressed) {
                        if (drag.moving) drag.target?.let { drop(key,it) }
                        else {
                            host?.origin=MenuOrigin(Rect(bounds.left,bounds.top+top,bounds.right,bounds.top+top+row.size),true)
                            menu(key)
                        }
                        break
                    }
                }
            } finally { drag.clear() }
        }
    }
}
