package com.qingyin.a306player.ui
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.qingyin.a306player.ui.glass.*
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.view.doOnPreDraw
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.qingyin.a306player.R
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.a306player.ui.glass.PodGlassView
import com.qingyin.a306player.ui.glass.liquid.LegacyLiquidChrome
import com.qingyin.a306player.playback.PlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class PlaybackActivity : ComponentActivity() {
    private var resumed=false
    private var launchingPage=false
    private var shell:FrameLayout?=null
    private var display:FrameLayout?=null
    private var page:View?=null
    private var overlay:View?=null
    private var overlayPanel:View?=null
    private data class OverlayPage(val title:String,val body:View)
    private var overlayPage:OverlayPage?=null
    private val overlayHistory=java.util.ArrayDeque<OverlayPage>()
    private var pendingTransition:androidx.core.view.OneShotPreDrawListener?=null
    private var transitionTarget:View?=null
    private var closingOverlay:View?=null
    private var firstResume=true
    private var returningFromPage=false
    private var liquidArtwork: ImageBitmap? by mutableStateOf(null)
    private var sharedLiquidBackdrop: com.kyant.backdrop.Backdrop? by mutableStateOf(null)
    protected fun playerGlassBackdrop(): com.kyant.backdrop.Backdrop? = sharedLiquidBackdrop
    private val liquidScope=CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var liquidArtworkJob:Job?=null
    private var liquidArtworkKey:String?=null
    private var liquidListenerAttached=false
    private val liquidArtworkListener=object:Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason:Int) {
            refreshLegacyLiquidArtwork()
        }
        override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
            refreshLegacyLiquidArtwork()
        }
    }
    /** One controller per page; subclasses must not create their own MediaController. */
    protected var controller:MediaController?=null
    private var controllerFuture:ListenableFuture<MediaController>?=null
    private val controllerReady=mutableListOf<(MediaController)->Unit>()
    protected val podRoot:View get()=(if(useLegacyLiquidChrome()) display else shell) ?: window.decorView
    override fun onCreate(state:Bundle?) {
        window.requestFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)
        super.onCreate(state); volumeControlStream=AudioManager.STREAM_MUSIC
        val pending=MediaController.Builder(this,SessionToken(this,ComponentName(this,PlaybackService::class.java))).buildAsync()
        controllerFuture=pending
        pending.addListener({
            if(controllerFuture!==pending || isDestroyed) return@addListener
            runCatching { pending.get() }
                .onSuccess { connected ->
                    controller=connected
                    attachLegacyLiquidListener()
                    val actions=controllerReady.toList()
                    controllerReady.clear()
                    actions.forEach { it(connected) }
                }
                .onFailure { onControllerConnectionFailed(it) }
        },ContextCompat.getMainExecutor(this))
    }

    /** Runs immediately once the shared MediaController is ready, otherwise after connection. */
    protected fun withController(action:(MediaController)->Unit) {
        val current=controller
        if(current!=null) action(current) else controllerReady.add(action)
    }

    internal fun stopQqPlayback(account: Long) {
        withController { player ->
            if (player.currentMediaItem?.mediaId?.startsWith("qq:$account:") == true) player.stop()
        }
    }

    protected open fun onControllerConnectionFailed(error:Throwable) = Unit
    /** Compose-first pages already own their backdrop and must opt out of this View bridge. */
    protected open fun useLegacyLiquidChrome()=true

    /** Supplies bounded artwork to the View-based liquid header. */
    protected fun setLiquidBackdrop(bitmap:Bitmap?) {
        liquidArtwork=bitmap?.asImageBitmap()
    }

    /**
     * View pages get a single, bounded live header material.  It uses the
     * active item's artwork and never polls or decodes while
     * the Activity is not visible.  Compose-first pages opt out and own their
     * own backdrop capture.
     */
    private fun attachLegacyLiquidListener() {
        if (!resumed || !useLegacyLiquidChrome() || liquidListenerAttached || this is com.qingyin.a306player.NowPlayingActivity) return
        controller?.addListener(liquidArtworkListener) ?: return
        liquidListenerAttached=true
        refreshLegacyLiquidArtwork()
    }

    private fun detachLegacyLiquidListener() {
        if (liquidListenerAttached) controller?.removeListener(liquidArtworkListener)
        liquidListenerAttached=false
        liquidArtworkJob?.cancel()
        liquidArtworkJob=null
        liquidArtworkKey=null
    }

    private fun refreshLegacyLiquidArtwork() {
        if (!resumed || !useLegacyLiquidChrome()) return
        val item=controller?.currentMediaItem
        val key=item?.let { "${it.mediaId}|${it.mediaMetadata.artworkUri}" }
        if (key==liquidArtworkKey) return
        liquidArtworkKey=key
        liquidArtworkJob?.cancel()
        if (item==null) {setLiquidBackdrop(null);return}
        liquidArtworkJob=liquidScope.launch {
            val bitmap=try {
                val extras=item.mediaMetadata.extras
                withContext(Dispatchers.IO) {
                    val parts=item.mediaId.split(":",limit=3)
                    if(parts.size==3 && parts.first()=="qq") com.qingyin.a306player.qq.QqPresentation.artwork(this@PlaybackActivity,parts[1].toLong(),extras?.getString("qqAlbumMid").orEmpty()) else ArtworkLoader.load(
                        this@PlaybackActivity,
                        item.localConfiguration?.uri ?: Uri.parse(item.mediaId),
                        extras?.getBoolean(PlaybackExtras.IS_NCM) == true,
                        640,
                    )
                }
            } catch (error:CancellationException) {
                throw error
            } catch (_:Exception) {
                null
            }
            ensureActive()
            if (resumed && liquidArtworkKey==key) setLiquidBackdrop(bitmap)
        }
    }

    override fun setContentView(view:View?) {
        if(view==null) { super.setContentView(view); return }
        val root=FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.background))
            // Fade controls individually. Treating this background-bearing
            // ancestor as one transition group would hide the excluded wallpaper.
            isTransitionGroup=false
            tag="pod-shell"
        }
        view.tag="pod-page"
        // The shared backdrop and lens sit behind legacy content. Individual rows
        // still use the existing cached View treatment rather than live filters.
        view.setBackgroundColor(Color.TRANSPARENT)
        (view as? ViewGroup)?.isTransitionGroup=false
        val frame=FrameLayout(this).apply { clipChildren=true; clipToPadding=true;isTransitionGroup=false }
        if(useLegacyLiquidChrome()) {
            // Wallpaper draws behind cutouts and the gesture area. Only the
            // interactive foreground receives safe-area padding.
            root.addView(ComposeView(this).apply {
                transitionName="musik-wallpaper"
                isTransitionGroup=true
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
                setContent { LegacyLiquidChrome(liquidArtwork,this@PlaybackActivity is com.qingyin.a306player.NowPlayingActivity) { sharedLiquidBackdrop=it } }
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isClickable=false
            },FrameLayout.LayoutParams(-1,-1))
        }
        frame.addView(view,FrameLayout.LayoutParams(-1,-1))
        // The user requested an uninterrupted artwork canvas, without the old
        // imitation status strip. System cutout/gesture safety still uses insets.
        root.addView(frame,FrameLayout.LayoutParams(-1,-1))
        shell=root; display=frame; page=view
        super.setContentView(root)
        if(useLegacyLiquidChrome()) root.viewTreeObserver.addOnGlobalLayoutListener {
            com.qingyin.a306player.ui.glass.liquid.LiquidViewControls.install(frame) { sharedLiquidBackdrop }
        }
        UiAppearance.window(this,if(useLegacyLiquidChrome()) frame else root,horizontalDp=0,applyInsets=useLegacyLiquidChrome())
    }
    protected open fun displayForTransition():View?=page
    protected fun animatePodDisplay(direction:Int=1) {
        if(!resumed) return // Initial binding is followed by exactly one resume transition.
        val target=displayForTransition() ?: return
        pendingTransition?.removeListener()
        transitionTarget=target
        pendingTransition=target.doOnPreDraw {
            pendingTransition=null
            if(resumed && !isFinishing && !isDestroyed) PodMotion.enter(target,direction)
        }
        target.invalidate()
    }

    override fun startActivity(intent:Intent?) {
        if(intent==null) { super.startActivity(intent); return }
        if(launchingPage) return
        launchingPage=true
        returningFromPage=true
        // Leave the source fully drawn until Android has the destination window ready.
        try { super.startActivity(intent) } catch(error:RuntimeException) {
            launchingPage=false; returningFromPage=false; throw error
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0,0)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0,0)
    }
    override fun onResume() {
        super.onResume()
        resumed=true; launchingPage=false
        attachLegacyLiquidListener()
        if(firstResume || returningFromPage) animatePodDisplay(if(returningFromPage) -1 else 1)
        firstResume=false; returningFromPage=false
    }
    override fun onPause() {
        resumed=false
        detachLegacyLiquidListener()
        pendingTransition?.removeListener(); pendingTransition=null
        transitionTarget?.let(PodMotion::reset)
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) {
            if (this is com.qingyin.a306player.PodHomeActivity || this is com.qingyin.a306player.NowPlayingActivity) {
                UiAppearance.showStatusBar(this, podRoot, darkCanvas = this is com.qingyin.a306player.NowPlayingActivity)
            } else {
                UiAppearance.hideSystemBars(this, podRoot)
            }
            // A Compose Dialog has its own window. If it is dismissed by the
            // system before its composition disposes, restore the page sharpness.
            GlassDialogBlur.clear()
        }
    }
    protected open fun onBackToHome() { finish() }
    protected fun showPodOverlay(title:String, body:View) {
        val frame=display ?: return
        pendingTransition?.removeListener(); pendingTransition=null
        transitionTarget?.let(PodMotion::reset)
        closingOverlay?.let { PodMotion.reset(it); frame.removeView(it) }; closingOverlay=null
        overlayPanel?.let(PodMotion::reset)
        overlay?.let { PodMotion.reset(it); frame.removeView(it) }
        overlayPanel=null
        (body.parent as? ViewGroup)?.removeView(body)
        val layer=ComposeView(this)
        layer.isClickable=true
        layer.setContent {
            GlassTheme {
                CompositionLocalProvider(LocalPageBackdrop provides playerGlassBackdrop()) {
                    FullFrostedDialog(title,{backPodOverlay()},scrollContent=false) {
                        AndroidView(factory={body},modifier=Modifier.fillMaxWidth().heightIn(max=420.dp))
                    }
                }
            }
        }
        overlay=layer
        overlayPanel=layer
        overlayPage=OverlayPage(title,body)
        frame.addView(layer,FrameLayout.LayoutParams(-1,-1))
        page?.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(10f,10f,android.graphics.Shader.TileMode.CLAMP))
        page?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        layer.announceForAccessibility(title)
    }

    protected fun dismissPodOverlay() {
        val layer=overlay ?: return
        val panel=overlayPanel
        overlayPage=null; overlayHistory.clear()
        overlay=null; overlayPanel=null
        page?.setRenderEffect(null)
        (layer as? ViewGroup)?.descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
        layer.isEnabled=false
        page?.visibility=View.VISIBLE
        page?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        // Cancel the entrance before reversing; quick MENU presses must not leave scaled panes.
        layer.animate().cancel(); panel?.animate()?.cancel()
        val animations=resumed && PodMotion.enabled(layer)
        if(animations && panel!=null) {
            val density=resources.displayMetrics.density
            closingOverlay=layer
            panel.animate().alpha(0f).translationY(6f*density).setDuration(PodMotion.FADE_MS)
                .setInterpolator(PodMotion.easing).withLayer().withEndAction {
                display?.removeView(layer)
                if(closingOverlay===layer) {
                    closingOverlay=null
                    if(overlay==null) page?.visibility=View.VISIBLE
                }
            }.start()
        } else {
            display?.removeView(layer)
            page?.visibility=View.VISIBLE
        }
    }
    private fun backPodOverlay() {
        val previous=if(overlayHistory.isEmpty()) null else overlayHistory.removeLast()
        val history=overlayHistory.toList()
        dismissPodOverlay()
        if(previous!=null) {
            showPodOverlay(previous.title,previous.body)
            overlayHistory.addAll(history)
        }
    }
    protected fun showPodChoices(title:String,choices:List<String>,selected:Int=-1,restoreParentAfterChoice:Boolean=true,onChoice:(Int)->Unit) {
        val parentForBack = if (!restoreParentAfterChoice) overlayPage else null
        val list=ComposeView(this)
        list.setContent {
            GlassTheme {
                val state=androidx.compose.foundation.lazy.rememberLazyListState(selected.coerceIn(0,choices.lastIndex.coerceAtLeast(0)))
                androidx.compose.foundation.lazy.LazyColumn(state=state,modifier=Modifier.fillMaxWidth().heightIn(max=420.dp)) {
                    items(choices.size) {index->
                        ChoiceButton(choices[index],index==selected) {
                            val backPath=overlayHistory.toList()+listOfNotNull(overlayPage)
                            dismissPodOverlay();onChoice(index)
                            if(overlay!=null && restoreParentAfterChoice) overlayHistory.addAll(backPath)
                        }
                    }
                }
            }
        }
        showPodOverlay(title,list)
        if (parentForBack != null) overlayHistory.addLast(parentForBack)
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        val mediaKeys=setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_HEADSETHOOK)
        if(event.keyCode in mediaKeys) {
            if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) withController { player ->
                when(event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_NEXT -> player.seekToNextMediaItem()
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> player.seekToPreviousMediaItem()
                    KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
                    else -> if(player.isPlaying) player.pause() else player.play()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    protected fun consumePodBack():Boolean {
        if(overlay==null) return false
        backPodOverlay(); return true
    }
    @Deprecated("Activity back compatibility")
    override fun onBackPressed() {
        // Compose pages can register a back callback (for example the in-window
        // diagnostics sheet). Preserve the legacy View overlay path when none
        // is registered.
        if (onBackPressedDispatcher.hasEnabledCallbacks()) {
            onBackPressedDispatcher.onBackPressed()
            return
        }
        if(!consumePodBack()) onBackToHome()
    }
    override fun onDestroy() {
        pendingTransition?.removeListener(); pendingTransition=null
        transitionTarget?.let(PodMotion::reset)
        overlayPanel?.let(PodMotion::reset); overlay?.let(PodMotion::reset)
        closingOverlay?.let(PodMotion::reset); closingOverlay=null
        controllerFuture?.let(MediaController::releaseFuture); controllerFuture=null
        controller=null; controllerReady.clear()
        liquidScope.cancel()
        super.onDestroy()
    }
}
