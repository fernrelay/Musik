package com.qingyin.a306player.ui.glass.liquid

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.graphics.Color
import com.kyant.backdrop.Backdrop
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.PodMotion
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import com.qingyin.a306player.ui.glass.GlassTheme

/** Keeps existing controls, IDs, listeners, focus and accessibility. Only their
 * background is replaced. All surfaces reuse ONE sharp page recording; rows,
 * WebViews and Compose-owned trees are excluded. No screenshots or UI polling. */
object LiquidViewControls {
    fun install(root: View, backdrop: () -> Backdrop?) {
        if (root is ControlFrame) {
            if (root.visibility != root.control.visibility) root.visibility = root.control.visibility
            root.control.background = null
            root.control.backgroundTintList = null
            return
        }
        if (root is androidx.recyclerview.widget.RecyclerView || root is androidx.compose.ui.platform.AbstractComposeView ||
            root is android.webkit.WebView) return
        if (root !is ViewGroup) return
        val children = (0 until root.childCount).map(root::getChildAt)
        children.forEach { child ->
            val control = child is Button || child is ImageButton || child.getTag(R.id.liquid_control) == true
            if (child.tag == "player-glyph") return@forEach
            if (control) {
                // The reference press expands by a few dp. Do not rectangularly
                // cut that silhouette at its row's original child bounds.
                root.clipChildren = false
                root.clipToPadding = false
                val index = root.indexOfChild(child)
                val outer = child.layoutParams
                root.removeViewAt(index)
                val frame = ControlFrame(child, backdrop)
                root.addView(frame, index, outer)
            } else install(child, backdrop)
        }
    }

    private class ControlFrame(val control: View, backdrop: () -> Backdrop?) : FrameLayout(control.context) {
        private val glass = ComposeView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setContent {
                GlassTheme {
                    val source = backdrop()
                    if (source != null) LiquidSurface(
                        backdrop = source,
                        modifier = Modifier.fillMaxSize(),
                        surfaceColor = LocalGlassPalette.current.glassTint.copy(alpha = .22f),
                        motionEnabled = PodMotion.enabled(LocalView.current),
                    ) {}
                }
            }
        }
        init {
            clipChildren = false
            clipToPadding = false
            visibility = control.visibility
            val wrapHeight = control.layoutParams.height == ViewGroup.LayoutParams.WRAP_CONTENT
            control.background = null
            control.backgroundTintList = null
            addView(glass, LayoutParams(-1, -1))
            addView(control, LayoutParams(-1, if (wrapHeight) -2 else -1))
        }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (control.isEnabled) glass.dispatchTouchEvent(event)
            return super.dispatchTouchEvent(event)
        }
    }
}
