package com.qingyin.a306player.ui.glass.liquid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

/** Position is expressed in tab widths. A new drag inherits the lens's actual spring velocity. */
internal class DampedDragAnimation(initial: Int, val lastIndex: Int, private val scope: CoroutineScope) {
    private val position = Animatable(initial.toFloat(), .001f)
    val value get() = position.value
    val velocity get() = position.velocity
    var pressed by mutableStateOf(false)
        private set
    private var tracking = false
    private var target = initial.toFloat()

    private fun move(to: Float, dragging: Boolean) {
        if (target == to && dragging == tracking) return
        target = to
        tracking = dragging
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            position.animateTo(to, spring(if (dragging) .94f else .63f, if (dragging) 1700f else 580f, .001f))
        }
    }

    fun select(index: Int) { if (!pressed) move(index.toFloat(), false) }

    fun gesture(width: Float, ltr: Boolean, selected: () -> Int, commit: (Int) -> Unit): Modifier =
        Modifier.pointerInput(this, width, ltr) {
            if (width <= 0f) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val relative = (if (ltr) down.position.x else size.width - down.position.x) - 4.dp.toPx()
                val fingerTab = (relative / width).toInt().coerceIn(0, lastIndex)
                val origin = if (fingerTab == selected()) value else fingerTab.toFloat()
                var dragged = false
                var destination = origin
                pressed = true
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val point = event.changes.firstOrNull { it.id == down.id } ?: break
                        val delta = point.position - down.position
                        if (!dragged && abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) break
                        if (!dragged && abs(delta.x) > viewConfiguration.touchSlop) dragged = true
                        if (dragged) {
                            point.consume()
                            destination = origin + (if (ltr) delta.x else -delta.x) / width
                            val edge = destination.coerceIn(0f, lastIndex.toFloat())
                            move(edge + .14f * tanh((destination - edge) * 2f), true)
                        }
                        if (!point.pressed) {
                            if (dragged) {
                                val index = destination.roundToInt().coerceIn(0, lastIndex)
                                pressed = false
                                move(index.toFloat(), false)
                                commit(index)
                            }
                            break
                        }
                    } while (true)
                } finally {
                    if (pressed) {
                        pressed = false
                        if (dragged) move(selected().toFloat(), false)
                    }
                }
            }
        }
}
