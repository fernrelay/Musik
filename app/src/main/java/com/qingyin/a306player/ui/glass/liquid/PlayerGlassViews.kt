package com.qingyin.a306player.ui.glass.liquid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.PodMotion
import com.qingyin.a306player.ui.glass.GlassTheme
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import com.qingyin.a306player.ui.glass.AmbientArtwork
import com.qingyin.a306player.ui.glass.ArtworkCorner
import com.qingyin.a306player.ui.glass.artworkHasLightCaption
import kotlin.math.roundToInt

/** Sharp cover and its floating caption use the SAME optical contract as HomeMediaCard.
 * Native labels are siblings above this view, never part of the recorded image. */
class PlayerArtworkView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AbstractComposeView(context, attrs) {
    private var artwork by mutableStateOf<Bitmap?>(null)
    var coverGesture:android.view.View.OnTouchListener?=null
    override fun dispatchTouchEvent(event:MotionEvent):Boolean =
        coverGesture?.onTouch(this,event) ?: super.dispatchTouchEvent(event)
    var standalone by mutableStateOf(false)
    private var captionHeight by mutableStateOf(84f)
    private var light by mutableStateOf(false)
    var onInkChanged: ((Int) -> Unit)? = null
    fun setCaptionHeight(px: Int) { captionHeight = px / resources.displayMetrics.density }
    fun setImageResource(resource: Int) { setImageBitmap(null) }
    fun setImageBitmap(bitmap: Bitmap?) {
        artwork = bitmap
        updateInk()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {super.onSizeChanged(w,h,oldw,oldh);updateInk()}
    private fun updateInk() {
        light = artworkHasLightCaption(artwork,width,height)
        onInkChanged?.invoke(if (light) 0xff18212b.toInt() else 0xfff5f7fa.toInt())
    }
    @Composable override fun Content() {
        val backdrop = rememberLayerBackdrop { drawContent() }
        val image=remember(artwork){artwork?.asImageBitmap()}
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            if(standalone) {
                androidx.compose.animation.Crossfade(image,animationSpec=tween(if(PodMotion.enabled(this@PlayerArtworkView)) 330 else 0),label="player sleeve") { cover->
                    Image(cover?.let {BitmapPainter(it)} ?: painterResource(R.drawable.album_placeholder),null,
                        Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)
                }
            } else {
            AmbientArtwork(image,backdrop,Modifier.fillMaxSize())
            LiquidSurface(backdrop, Modifier.align(Alignment.BottomCenter).padding(12.dp)
                .fillMaxWidth().height(captionHeight.dp),
                shape=RoundedCornerShape(ArtworkCorner),
                surfaceColor = if (light) Color.White.copy(alpha = .36f) else Color.Black.copy(alpha = .28f),
                // This is an information surface, not a second draggable transport control.
                motionEnabled = false) {}
            }
        }
    }
}

/** Native seeking semantics (keyboard/TalkBack/cancel) with a true refracting thumb.
 * Only a 40x28dp lens moves. The sharp page + track are recorded without the thumb.
 * The invisible native SeekBar owns gestures; shader/content never intercept input. */
class LiquidSeekBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private var fraction by mutableFloatStateOf(0f)
    private var tracking by mutableStateOf(false)
    private var available by mutableStateOf(true)
    private var sourceProvider by mutableStateOf<() -> Backdrop?>({ null })
    private var listener: SeekBar.OnSeekBarChangeListener? = null
    private var cancelling = false
    private val d = resources.displayMetrics.density
    private val native = object : SeekBar(context) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && isEnabled) parent.requestDisallowInterceptTouchEvent(true)
            // Cancellation must roll back the preview, not commit an accidental seek.
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                cancelling = true
                super.onTouchEvent(event)
                cancelling = false
                tracking = false
                progress = beforeDrag
                onCancelled?.invoke()
                parent.requestDisallowInterceptTouchEvent(false)
                // Absorb cancellation after resetting the native pressed state.
                isPressed = false
                return true
            }
            val result = super.onTouchEvent(event)
            if (tracking && isEnabled && width > paddingLeft + paddingRight) {
                val position = ((event.x - paddingLeft) / (width - paddingLeft - paddingRight)).coerceIn(0f, 1f)
                fraction = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f - position else position
            } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                fraction = progress.toFloat() / max.coerceAtLeast(1)
            }
            return result
        }
    }
    val isTracking: Boolean get() = tracking
    private var beforeDrag = 0
    var onCancelled: (() -> Unit)? = null
    var progress: Int
        get() = native.progress
        set(value) { native.progress = value.coerceIn(0, native.max) }
    var rangeMax: Int
        get() = native.max
        set(value) {
            native.max = value.coerceAtLeast(1)
            fraction = native.progress.toFloat() / native.max
        }
    fun setBackdrop(provider: () -> Backdrop?) { sourceProvider = provider }
    fun setOnSeekBarChangeListener(value: SeekBar.OnSeekBarChangeListener) { listener = value }
    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        native.isEnabled = enabled
        available = enabled
        if (!enabled && tracking) { tracking = false; onCancelled?.invoke() }
    }
    override fun setStateDescription(description: CharSequence?) {
        super.setStateDescription(description)
        native.stateDescription = description
    }
    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(ComposeView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setContent { GlassTheme(dark = true) { ThumbTrack() } }
        }, LayoutParams(-1, -1))
        native.apply {
            max = 1000
            background = null
            progressDrawable = ColorDrawable(android.graphics.Color.TRANSPARENT)
            thumb = ShapeDrawable(OvalShape()).apply {
                paint.color = android.graphics.Color.TRANSPARENT
                intrinsicWidth = (40 * d).roundToInt(); intrinsicHeight = (28 * d).roundToInt()
            }
            thumbOffset = (20 * d).roundToInt()
            splitTrack = false
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
            contentDescription = this@LiquidSeekBar.contentDescription ?: "播放进度"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) {
                    beforeDrag = bar.progress; tracking = true; listener?.onStartTrackingTouch(bar)
                }
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    fraction = value.toFloat() / bar.max.coerceAtLeast(1)
                    listener?.onProgressChanged(bar, value, fromUser)
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    tracking = false; parent.requestDisallowInterceptTouchEvent(false)
                    if (!cancelling) listener?.onStopTrackingTouch(bar)
                }
            })
        }
        addView(native, LayoutParams(-1, -1))
    }
    @Composable private fun ThumbTrack() {
        val palette = LocalGlassPalette.current
        val track = rememberLayerBackdrop { drawContent() }
        val page = sourceProvider()
        val combined = if (page != null) rememberCombinedBackdrop(page, track) else track
        val expanded = tracking && PodMotion.enabled(this)
        // Never animate measured size: it remeasures the View/Compose host and
        // invalidates every sibling backdrop. Only the thumb's render layer scales.
        val press by animateFloatAsState(if (expanded) 1f else 0f, tween(120), label = "seek press")
        val visibility by animateFloatAsState(if(tracking && available) 1f else 0f,tween(160),label="seek visibility")
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val rtl = LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
            Canvas(Modifier.fillMaxSize().layerBackdrop(track)) {
                val visualFraction = if (rtl) 1f - fraction else fraction
                val left = 4.dp.toPx(); val right = size.width - left
                val y = size.height / 2
                drawLine(palette.text.copy(alpha = .16f), Offset(left, y), Offset(right, y), 5.dp.toPx(), StrokeCap.Round)
                if (available) drawLine(palette.text.copy(alpha = .78f),
                    Offset(if (rtl) right else left, y), Offset(left + (right - left) * visualFraction, y),
                    5.dp.toPx(), StrokeCap.Round)
            }
            LiquidSurface(combined,
                Modifier.align(Alignment.CenterStart).offset {
                    // absolute placement keeps optical/native positions equal, including RTL.
                    IntOffset(((4.dp + (maxWidth - 8.dp) * fraction - 20.dp).toPx()).roundToInt(), 0)
                }.size(40.dp,28.dp).graphicsLayer {
                    alpha=visibility
                    scaleX = 1f + .1f * press
                    scaleY = 1f + (4f / 28f) * press
                },
                surfaceColor = palette.glassTint.copy(alpha = if (available) .18f else .35f),
                motionEnabled = false) {}
        }
    }
}
