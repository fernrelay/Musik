package com.qingyin.a306player

import com.qingyin.a306player.ai.lyricCacheKey

import androidx.core.view.doOnPreDraw
import com.qingyin.a306player.ai.*
import com.musik.deepseek.LyricChoices
import com.musik.deepseek.AiFailure
import android.app.Activity
import android.content.ComponentName
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.qingyin.a306player.databinding.ActivityNowPlayingBinding
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.a306player.playback.PlaybackMode
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.a306player.ui.ArtworkLoader
import com.qingyin.a306player.ui.UiAppearance
import com.qingyin.a306player.ui.glass.PodGlassView
import com.qingyin.core.ncm.LrcDocument
import com.qingyin.core.ncm.LrcParser
import kotlinx.coroutines.*

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NowPlayingActivity : com.qingyin.a306player.ui.PlaybackActivity() {
    private var sleeveMotion:com.qingyin.a306player.ui.SleeveMotion?=null
    private val coverTransition get()=intent.getBooleanExtra(com.qingyin.a306player.ui.CoverTransition.EXTRA,false)
    override fun displayForTransition():View?=if(coverTransition)null else super.displayForTransition()
    override fun finish() {
        val motion=sleeveMotion
        if ((lyricsVisible || inlineQueueVisible) && lyricPresentation != null) {
            lyricsVisible = false
            lyricPresentation?.show(false, true) { if (motion == null) super.finish() else motion.close() }
        } else if (motion == null) super.finish() else motion.close()
    }
    private var trackMenu:View?=null
    private fun closeTrackMenu() {
        trackMenu?.let {(it.parent as? ViewGroup)?.removeView(it)}
        trackMenu=null
        binding.root.setRenderEffect(null)
        binding.root.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private lateinit var binding: ActivityNowPlayingBinding
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val collection by lazy { com.qingyin.a306player.collection.MusicCollection(applicationContext) }
    private var likedObserver: Job? = null
    private val research by lazy { PlayerResearch(applicationContext) }
    private var versions: LyricChoices? = null
    private var selectedLyricUrl = ""
    private var lookupJob: Job? = null
    private var notesView: View? = null
    private var loadJob: Job? = null
    private var document: LrcDocument? = null
    private var displayedId: String? = ""
    private var dragging = false
    private var resumed = false
    private var lyricPresentation: com.qingyin.a306player.ui.LyricPresentation? = null
    private var lyricsVisible = false
    private var lyricsUserScrolling = false
    private var lyricFollow: Button? = null
    private var inlineQueueVisible = false
    private var restoreInlineQueue = false
    private var queuePanel: com.qingyin.a306player.ui.glass.PlayerQueuePanel? = null
    private val lyrics = LinesAdapter { index -> document?.lines?.getOrNull(index)?.let { controller?.seekTo(it.timestampMs.coerceAtLeast(0)) } }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { if(resumed) render() }
        override fun onPlayerError(error: PlaybackException) {
            if(!resumed) return
            binding.playingSource.text = playError(error)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if(!resumed) return
            renderProgress()
            // Do not keep a 1s UI tick alive while paused; resume on the next play event.
            if (controller?.isPlaying == true) handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The artwork canvas has a permanent dark scrim, even when app menus use daylight colors.
        val canvasContext = android.view.ContextThemeWrapper(this, R.style.Theme_Qingyin).apply {
            applyOverrideConfiguration(android.content.res.Configuration().apply {
                uiMode = (this@NowPlayingActivity.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or android.content.res.Configuration.UI_MODE_NIGHT_YES
            })
        }
        binding = ActivityNowPlayingBinding.inflate(layoutInflater.cloneInContext(canvasContext))
        setContentView(binding.root)
        val sleeve=binding.albumArt
        sleeve.transitionName=com.qingyin.a306player.ui.CoverTransition.NAME
        com.qingyin.a306player.ui.CoverTransition.artwork(intent.getStringExtra("sleeveId"))?.let {
            sleeve.setImageBitmap(it);setLiquidBackdrop(it)
        }

        binding.positionSeekBar.setBackdrop { playerGlassBackdrop() }
        binding.positionSeekBar.onCancelled = { dragging=false; renderProgress() }
        binding.researchSong.setOnClickListener {
            val item = controller?.currentMediaItem ?: return@setOnClickListener
            val view = listeningNotesView(this, item.trackQuery(controller?.duration ?: 0), research)
            notesView = view
            showPodOverlay("AI 音乐手记", view)
        }
        val portrait=binding.closeButton.tag=="player-glyph"
        binding.albumArt.standalone=portrait
        if (portrait) {
            binding.lyricsStage.visibility = View.INVISIBLE
            lyricPresentation = com.qingyin.a306player.ui.LyricPresentation(binding)
        }
        if(portrait) {
            binding.coverStage.addOnLayoutChangeListener {stage,_,_,_,_,_,_,_,_->
                val edge=minOf(stage.width,(stage.height-resources.displayMetrics.density*12).toInt()).coerceAtLeast(1)
                val lp=sleeve.layoutParams as android.widget.FrameLayout.LayoutParams
                if(lp.width!=edge || lp.height!=edge) {
                    lp.width=edge;lp.height=edge;lp.gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;lp.topMargin=minOf((resources.displayMetrics.density*8).toInt(),(stage.height-edge).coerceAtLeast(0));sleeve.layoutParams=lp
                }
            }
            findViewById<ImageButton>(R.id.pinSong)?.setOnClickListener { button ->
                val item=controller?.currentMediaItem ?: return@setOnClickListener
                button.isEnabled=false
                scope.launch {
                    try { collection.toggleLiked(item) }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { android.widget.Toast.makeText(this@NowPlayingActivity,e.message ?: "收藏失败",android.widget.Toast.LENGTH_SHORT).show() }
                    finally { if(displayedId==item.mediaId) button.isEnabled=true }
                }
            }
            findViewById<android.widget.ImageButton>(R.id.songMore)?.setOnClickListener {
                val item=controller?.currentMediaItem
                if(item!=null && trackMenu==null) {
                    trackMenu=showPlayerMenu(this,binding.root,it,item,binding.playingSource.text.toString(),
                        mode={binding.modeButton.performClick()},
                        dismiss={closeTrackMenu()})
                } else if(item==null) android.widget.Toast.makeText(this,"请先选择歌曲",0).show()
            }
            findViewById<android.widget.ImageButton>(R.id.audioRoute)?.setOnClickListener {
                val shown=android.os.Build.VERSION.SDK_INT>=34 && android.media.MediaRouter2.getInstance(this).showSystemOutputSwitcher()
                if(!shown) {
                    val router=getSystemService(android.media.MediaRouter::class.java)
                    val routes=(0 until router.routeCount).map(router::getRouteAt).filter {it.isEnabled && it.supportedTypes and android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO!=0}
                    showPodChoices("音频输出",routes.map {it.name.toString()},restoreParentAfterChoice=false){index->
                        routes.getOrNull(index)?.let {router.selectRoute(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO,it)}
                    }
                }
            }
        }
        binding.albumArt.onInkChanged = { sampled ->
            val ink=if(portrait) android.graphics.Color.WHITE else sampled
            binding.playingTitle.setTextColor(ink)
            binding.playingArtist.setTextColor(androidx.core.graphics.ColorUtils.setAlphaComponent(ink, 220))
            // Match the reference caption's subtle opposing shadow on busy artwork.
            val shadow = if(ink == 0xff18212b.toInt()) 0x99ffffff.toInt() else 0xbf000000.toInt()
            binding.playingTitle.setShadowLayer(3f,0f,0f,shadow)
            binding.playingArtist.setShadowLayer(3f,0f,0f,shadow)
        }
        binding.captionLabels.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            binding.albumArt.setCaptionHeight(bottom - top)
        }
        binding.lyricsStage.background = null
        binding.coverStage.clipChildren=false
        findViewById<com.qingyin.a306player.ui.glass.liquid.LiquidSeekBar>(R.id.musicVolume)?.let {volume->
            val audio=getSystemService(android.media.AudioManager::class.java)
            val stream=android.media.AudioManager.STREAM_MUSIC
            volumeControlStream=stream
            volume.setBackdrop { playerGlassBackdrop() }
            volume.rangeMax=audio.getStreamMaxVolume(stream)
            volume.progress=audio.getStreamVolume(stream)
            volume.isEnabled=!audio.isVolumeFixed
            volume.onCancelled = { audio.setStreamVolume(stream, volume.progress, 0) }
            volume.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(bar:SeekBar,value:Int,fromUser:Boolean){if(fromUser) audio.setStreamVolume(stream,value,0)}
                override fun onStartTrackingTouch(bar:SeekBar){}
                override fun onStopTrackingTouch(bar:SeekBar){}
            })
        }
        binding.lyricEmpty.minimumHeight = (48 * resources.displayMetrics.density).toInt()
        restoreInlineQueue = portrait && savedInstanceState?.getBoolean("queue") == true
        lyricsVisible=savedInstanceState?.getBoolean("lyrics",false) ?: false
        val shell=window.decorView.findViewWithTag<ViewGroup>("pod-shell")
        val wallpaper=shell?.getChildAt(0)
        if(shell!=null && wallpaper!=null) {
            shell.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            val controls = if (portrait) {
                val stack = requireNotNull(binding.transportStack)
                listOf(binding.root.getChildAt(0)) + (0 until stack.childCount).map(stack::getChildAt).filter { it !== binding.coverStage }
            } else (0 until binding.root.childCount).map(binding.root::getChildAt).filter {it !== binding.coverStage} +
                listOf(binding.lyricsStage, binding.captionLabels)
            sleeve.doOnPreDraw {
                val source=intent.getParcelableExtra<android.graphics.Rect>("sleeveBounds")
                val h=shell.height
                val edge=(32*resources.displayMetrics.density).toInt()
                val bounds=source?.takeUnless {it.isEmpty} ?: android.graphics.Rect(edge,h-edge*3,edge*2,h-edge*2)
                val motion=com.qingyin.a306player.ui.SleeveMotion(sleeve,wallpaper,controls,bounds,shell) {
                    sleeveMotion=null
                    if(!isFinishing) super.finish()
                }
                sleeveMotion=motion
                motion.open(coverTransition && savedInstanceState==null && com.qingyin.a306player.ui.PodMotion.enabled(sleeve))
                if (lyricsVisible) lyricPresentation?.show(true, false)
                val slop=android.view.ViewConfiguration.get(this).scaledTouchSlop
                var downY=0f
                var downX=0f
                var draggingSheet=false
                var velocity:android.view.VelocityTracker?=null
                val gesture=View.OnTouchListener {view,event->
                    if ((lyricsVisible || inlineQueueVisible) && view === sleeve) {
                        if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                            if (inlineQueueVisible) closeInlineQueue() else binding.lyricsButton.performClick()
                        }
                        return@OnTouchListener true
                    }
                    when(event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN->{
                            downY=event.rawY;downX=event.rawX;draggingSheet=false
                            velocity?.recycle();velocity=android.view.VelocityTracker.obtain()
                        }
                        android.view.MotionEvent.ACTION_MOVE->{
                            val dy=event.rawY-downY
                            if(!lyricsVisible && !inlineQueueVisible && (draggingSheet || (dy>slop && dy>kotlin.math.abs(event.rawX-downX)))) {
                                draggingSheet=true;motion.drag(dy/shell.height.coerceAtLeast(1))
                            }
                        }
                    }
                    val global=android.view.MotionEvent.obtain(event)
                    global.offsetLocation(event.rawX-event.x,event.rawY-event.y)
                    velocity?.addMovement(global);global.recycle()
                    if(event.actionMasked==android.view.MotionEvent.ACTION_UP || event.actionMasked==android.view.MotionEvent.ACTION_CANCEL) {
                        velocity?.computeCurrentVelocity(1000)
                        if(draggingSheet) motion.release(event.actionMasked==android.view.MotionEvent.ACTION_CANCEL,velocity?.yVelocity ?: 0f)
                        else if(view===binding.closeButton && event.actionMasked==android.view.MotionEvent.ACTION_UP) view.performClick()
                        velocity?.recycle();velocity=null;draggingSheet=false
                    }
                    true
                }
                sleeve.coverGesture=gesture
                binding.closeButton.setOnTouchListener(gesture)
            }
        }
        applyFullscreen()
        binding.lyricList.layoutManager=LinearLayoutManager(this)
        binding.lyricList.addOnLayoutChangeListener { v, _, _, _, bottom, _, oldTop, _, oldBottom ->
            if (v.height > 0 && bottom != oldBottom) {
                val top = (v.height * .11f).toInt()
                v.setPadding(0, top, 0, (v.height * .78f).toInt())
            }
        }
        binding.lyricList.adapter=lyrics; binding.lyricList.itemAnimator=null
        binding.lyricList.isVerticalFadingEdgeEnabled=true
        binding.lyricList.setFadingEdgeLength((36*resources.displayMetrics.density).toInt())
        lyricFollow = findViewById(R.id.lyricFollow)
        lyricFollow?.apply {
            background = PodGlassView.panelStates(context)
            setTextColor(binding.root.context.getColor(R.color.text_primary))
            setOnClickListener {
                lyricsUserScrolling = false
                updateLyricFollow()
                scrollToLyric()
            }
        }
        binding.lyricList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    lyricsUserScrolling = true
                    updateLyricFollow()
                }
            }
        })
        PodGlassView.styleHeaderButton(binding.closeButton, R.drawable.ic_glass_back, "返回")
        PodGlassView.styleHeaderButton(binding.queueButton, R.drawable.ic_glass_queue, "播放队列")
        binding.closeButton.setOnClickListener { finish() }
        binding.lyricsButton.background = PodGlassView.panelStates(this)
        binding.lyricsButton.minHeight = (48 * resources.displayMetrics.density).toInt()
        binding.modeButton.background = PodGlassView.panelStates(this)
        binding.modeButton.minHeight = (48 * resources.displayMetrics.density).toInt()
        binding.playPauseButton.background = PodGlassView.accentButtonStates(this)
        binding.playPauseButton.imageTintList = ColorStateList.valueOf(binding.root.context.getColor(R.color.text_primary))
        binding.previousButton.imageTintList = ColorStateList.valueOf(binding.root.context.getColor(R.color.text_primary))
        binding.nextButton.imageTintList = ColorStateList.valueOf(binding.root.context.getColor(R.color.text_primary))
        binding.previousButton.setOnClickListener { controller?.seekToPreviousMediaItem() }
        if(portrait) {
            binding.closeButton.setCompoundDrawables(null,null,null,null)
            binding.closeButton.text=""
            centerGlyph(binding.queueButton,R.drawable.ic_glass_queue)
            binding.playingTitle.setTextColor(android.graphics.Color.WHITE)
            binding.playingArtist.setTextColor(0xbbffffff.toInt())
            listOf(binding.closeButton,binding.previousButton,binding.playPauseButton,binding.nextButton,binding.queueButton,
                binding.lyricsButton,binding.modeButton).forEach {it.background=null}
        }
        binding.nextButton.setOnClickListener { controller?.seekToNextMediaItem() }
        binding.playPauseButton.setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState==Player.STATE_IDLE) it.prepare(); if (it.playbackState==Player.STATE_ENDED) it.seekToDefaultPosition(); it.play() } } }
        binding.modeButton.setOnClickListener { controller?.let { PlaybackMode.apply(PlaybackMode.next(PlaybackMode.from(it)),it) } }
        binding.lyricsButton.setOnClickListener {
            if (inlineQueueVisible) {
                closeInlineQueue(toLyrics = true)
                return@setOnClickListener
            }
            if (!lyricsVisible) {
                queuePanel?.let { panel ->
                    if (panel.parent === binding.lyricList.parent) (panel.parent as ViewGroup).removeView(panel)
                }
            }
            lyricsVisible=!lyricsVisible
            if(lyricsVisible) { lyricsUserScrolling=false; updateLyricFollow() }
            sleeveMotion?.finishOpening()
            showLyrics(animate = true)
            if(lyricsVisible) scrollToLyric()
            refreshLyricClock()
        }
        binding.queueButton.setOnClickListener { showQueue() }
        binding.positionSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) { dragging=true }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) { binding.positionText.text=time((controller?.duration ?: 0).coerceAtLeast(0)*progress/1000)
                    if (!dragging) seek(progress) // accessibility / keyboard adjustment
                }
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) { seek(seekBar.progress); dragging=false }
        })
        showLyrics()
        withController { connected ->
            if(resumed) { connected.addListener(listener); render() }
            if (restoreInlineQueue) { restoreInlineQueue = false; showQueue() }
        }
    }

    override fun onControllerConnectionFailed(error: Throwable) {
        if (::binding.isInitialized) binding.playingSource.text = "播放器连接失败，请返回重试"
    }
    private fun centerGlyph(button:TextView,icon:Int) {
        button.setCompoundDrawables(null,null,null,null)
        val size=(24*resources.displayMetrics.density).toInt()
        button.foreground=android.graphics.drawable.LayerDrawable(arrayOf(button.context.getDrawable(icon)!!.mutate())).apply {
            setLayerGravity(0,Gravity.CENTER)
            setLayerSize(0,size,size)
        }
    }
    private fun observeLiked(id:String?) {
        likedObserver?.cancel()
        val button=findViewById<ImageButton>(R.id.pinSong) ?: return
        button.isEnabled=false
        button.setImageResource(R.drawable.ic_player_star)
        button.contentDescription="加入我喜欢"
        if(id!=null) likedObserver=scope.launch {
            collection.dao.observeMembership(com.qingyin.a306player.collection.LIKED_PLAYLIST_ID,id)
                .collect { liked ->
                    button.isEnabled=true
                    button.setImageResource(if(liked) R.drawable.ic_player_star_filled else R.drawable.ic_player_star)
                    button.contentDescription=if(liked) "从我喜欢移除" else "加入我喜欢"
                }
        }
    }

    private fun seek(progress: Int) { controller?.let { if (it.duration>0) it.seekTo(it.duration*progress/1000) } }
    private fun applyFullscreen() { UiAppearance.window(this,podRoot,false,horizontalDp=0) }
    private fun render() {
        val player=controller ?: return
        queuePanel?.takeIf { it.isAttachedToWindow }?.bind(player)
        val item=player.currentMediaItem
        binding.playPauseButton.setImageResource(if(player.isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play)
        binding.playPauseButton.contentDescription=if(player.isPlaying) "暂停" else "播放"
        binding.modeButton.text=when(PlaybackMode.from(player)) { PlaybackMode.ORDER -> "顺序"; PlaybackMode.SHUFFLE -> "随机"; PlaybackMode.REPEAT_ONE -> "单曲" }
        binding.modeButton.contentDescription="播放模式：${binding.modeButton.text}"
        binding.queueButton.contentDescription="播放队列，共 ${player.mediaItemCount} 首"
        binding.previousButton.isEnabled=player.hasPreviousMediaItem()
        binding.nextButton.isEnabled=player.hasNextMediaItem()
        binding.previousButton.alpha=if(binding.previousButton.isEnabled) 1f else 0.35f
        binding.nextButton.alpha=if(binding.nextButton.isEnabled) 1f else 0.35f
        binding.researchSong.isEnabled=item!=null
        binding.playPauseButton.isEnabled=item!=null
        binding.playPauseButton.alpha=if(item!=null) 1f else 0.35f
        // Keep the transport glyphs in sync with the real playback state.
        lyricPresentation?.playback(resumed && player.isPlaying, lyricsVisible && lyrics.itemCount > 0)
        refreshLyricClock()
        if (player.isPlaying) { if (!handler.hasCallbacks(tick)) handler.post(tick) } else handler.removeCallbacks(tick)
        if (item?.mediaId != displayedId) {
            closeTrackMenu()
            displayedId=item?.mediaId
            observeLiked(displayedId)
            binding.playingTitle.text=item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() } ?: "选择音乐"
            binding.playingArtist.text=item?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() } ?: if (item == null) "从音乐库选择一首音乐" else "本地音乐 · 随身聆听"
            val extras=item?.mediaMetadata?.extras
            if (item == null) {
                binding.playingSource.text="尚未选择曲目"
            } else {
                val ncm=extras?.getBoolean(PlaybackExtras.IS_NCM)==true
                val format=extras?.getString(PlaybackExtras.SOURCE_FORMAT).orEmpty()
                val source=buildList {
                    add(when { item.mediaId.startsWith("kugou:") -> "酷狗音乐"; extras?.getBoolean(PlaybackExtras.IS_QQ_ONLINE)==true -> "QQ 音乐"; else -> "本地" })
                    if(format.isNotBlank()) add(if(ncm) "NCM 内 $format" else format)
                }.joinToString(" · ")
                val specs=listOfNotNull(
                    extras?.getInt(PlaybackExtras.SAMPLE_RATE)?.takeIf { it>0 }?.let { "${it/1000.0} kHz" },
                    extras?.getInt(PlaybackExtras.BIT_DEPTH)?.takeIf { it>0 }?.let { "$it bit" }
                ).joinToString(" / ")
                binding.playingSource.text=if(specs.isBlank()) source else "$source\n$specs"
            }
            load(item)
        }
        binding.playingSource.maxLines = if (player.playerError != null) 3 else 2
        if(player.playerError!=null) binding.playingSource.visibility=View.VISIBLE
        if(player.playerError!=null) binding.playingSource.text=if(item?.mediaId?.startsWith("qq:")==true) com.qingyin.a306player.qq.qqPlaybackMessage(player.playerError!!) else playError(player.playerError!!)
        renderProgress()
    }
    private fun load(item: MediaItem?) {
        lookupJob?.cancel()
        versions=null
        selectedLyricUrl=""
        if (notesView?.isAttachedToWindow == true) dismissPodOverlay()
        notesView = null
        binding.lyricLookupStatus.text = ""
        binding.lyricLookupStatus.visibility = View.GONE
        loadJob?.cancel(); document=null; lyrics.setLines(emptyList())
        binding.lyricEmpty.setOnClickListener(null)
        binding.lyricEmpty.text=if (item == null) "请先选择歌曲" else "正在读取歌词…"; showLyrics()
        if(item==null) {binding.albumArt.setImageBitmap(null);return}
        loadJob=scope.launch {
            val extras=item.mediaMetadata.extras
            val parts=item.mediaId.split(":",limit=3)
            val owner=parts.takeIf {it.size==3 && it[0]=="qq"}?.get(1)?.toLongOrNull()
            val art=com.qingyin.a306player.ui.CoverTransition.artwork(item.mediaId) ?: withContext(Dispatchers.IO) {
                runCatching {
                    if (item.mediaId.startsWith("kugou:")) item.mediaMetadata.artworkUri?.let { com.qingyin.a306player.qq.QqPresentation.catalogArtwork(this@NowPlayingActivity, it.toString(), 512) }
                    else if(owner!=null) com.qingyin.a306player.qq.QqPresentation.artwork(this@NowPlayingActivity,owner,extras?.getString("qqAlbumMid").orEmpty())
                    else ArtworkLoader.load(this@NowPlayingActivity,item.localConfiguration?.uri ?: Uri.parse(item.mediaId),extras?.getBoolean(PlaybackExtras.IS_NCM)==true,maxEdge=900)
                }.getOrNull()
            }
            ensureActive()
            if(displayedId!=item.mediaId) return@launch
            binding.albumArt.setImageBitmap(art)
            setLiquidBackdrop(art)
            com.qingyin.a306player.ui.CoverTransition.rememberArtwork(item.mediaId,art)
            val lyric=withContext(Dispatchers.IO) {
                runCatching {
                    if(owner!=null) {
                        val text=com.qingyin.a306player.qq.QqPresentation.lyrics(this@NowPlayingActivity,owner,parts[2],extras?.getLong("qqSongId")?.takeIf {it>0}).original
                        LrcParser.parse(text.toByteArray())
                    } else extras?.getString(PlaybackExtras.LYRIC_URI)?.let { uri ->
                        contentResolver.openInputStream(Uri.parse(uri))?.use {stream->
                            val output=java.io.ByteArrayOutputStream()
                            val buffer=ByteArray(8192)
                            while(output.size()<=1024*1024) {
                                val count=stream.read(buffer)
                                if(count<0) break
                                output.write(buffer,0,count)
                            }
                            require(output.size()<=1024*1024)
                            LrcParser.parse(output.toByteArray())
                        }
                    }
                }.getOrNull()
            }
            ensureActive()
            if(displayedId!=item.mediaId) return@launch
            document=lyric
            lyrics.setLines(document?.lines?.map { it.text.ifBlank { "♪" } }.orEmpty())
            if (lyrics.itemCount == 0) {
                val cache = research.cached(item.lyricCacheKey())
                if (cache != null) displayLookup(item, cache) else lyricAction(item, "暂无歌词 · 联网查找并翻译")
                val settings = AiPreferences(this@NowPlayingActivity)
                val track = item.trackQuery(controller?.duration ?: 0)
                if (research.hasPendingSelection(item.lyricCacheKey())) {
                    lookupJob = scope.launch {
                        try {
                            research.resumeSelection(item.lyricCacheKey()) { displayLookup(item,it) }?.let { displayLookup(item,it) }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            if (displayedId == item.mediaId) lyricAction(item,"读取歌词失败 · 选择版本")
                        }
                    }
                } else if (cache == null && (research.knownChoices(track) || (settings.autoLyrics && settings.consent))) {
                    findVersions(item, interactive=false)
                }
            }
            showLyrics(); renderProgress()
        }
    }
    private fun lyricAction(item: MediaItem, label: String) {
        val action = if (lyrics.itemCount == 0) binding.lyricEmpty else binding.lyricLookupStatus
        action.visibility = View.VISIBLE
        action.text = label
        action.setOnClickListener {
            if (lookupJob?.isActive == true) return@setOnClickListener
            val choices = versions
            if (choices == null) findVersions(item, interactive=true)
            else chooseVersion(item, choices)
        }
    }

    private fun findVersions(item: MediaItem, interactive: Boolean, refresh:Boolean=false) {
        if (lookupJob?.isActive == true) return
        lyricAction(item,"正在联网比对歌词版本…")
        lookupJob = scope.launch {
            try {
                val result = research.candidates(item.trackQuery(controller?.duration ?: 0),refresh)
                if (displayedId != item.mediaId) return@launch
                versions=result
                lyricAction(item,"选择歌词版本 · ${result.candidates.size} 个候选")
                if(interactive) chooseVersion(item,result)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                if(displayedId==item.mediaId) lyricAction(item,((e as? AiFailure)?.userMessage ?: "查找歌词失败")+" · 重试")
            }
        }
    }

    private fun chooseVersion(item:MediaItem, choices:LyricChoices) {
        val view=lyricChoicesView(this,choices,selectedLyricUrl,refresh={
            dismissPodOverlay()
            findVersions(item,interactive=true,refresh=true)
        }) { candidate ->
            dismissPodOverlay()
            lookupJob?.cancel()
            lyricAction(item,"正在读取所选版本…")
            lookupJob=scope.launch {
                try {
                    val result=research.select(item.lyricCacheKey(),item.trackQuery(controller?.duration ?: 0),candidate) { original ->
                        displayLookup(item,original)
                        if (!original.found.instrumental && original.translated.isEmpty()) binding.lyricLookupStatus.text="正在逐行翻译…"
                    }
                    displayLookup(item,result)
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) {
                    if(displayedId==item.mediaId) lyricAction(item,((e as? AiFailure)?.userMessage ?: "读取失败")+" · 选择版本")
                }
            }
        }
        notesView=view
        showPodOverlay("选择歌词版本",view)
    }

    private fun displayLookup(item: MediaItem, result: PlayerLyrics) {
        if (displayedId != item.mediaId) return
        document = result.timing
        selectedLyricUrl = result.url
        lyrics.setLines(result.display, plain = document == null)
        val label=when {
            result.found.instrumental -> "纯音乐"
            result.translated.isEmpty() -> "原文"
            else -> "AI 中文翻译"
        }
        lyricAction(item,"${result.source} · $label · 更换版本")
        showLyrics()
        renderProgress()
    }
    private fun showLyrics(animate: Boolean = false) {
        val showArt = !lyricsVisible
        if (lyricPresentation != null) {
            lyricPresentation?.show(lyricsVisible || inlineQueueVisible, animate)
        } else {
            binding.albumArt.visibility=if(showArt) View.VISIBLE else View.GONE
            binding.captionLabels.visibility=if(showArt) View.VISIBLE else View.GONE
            binding.lyricsStage.visibility=if(lyricsVisible) View.VISIBLE else View.GONE
            binding.playingTitle.visibility=if(showArt) View.VISIBLE else View.GONE
            binding.playingArtist.visibility=if(showArt) View.VISIBLE else View.GONE
        }
        binding.playingSource.visibility=if(binding.albumArt.standalone && controller?.playerError==null) View.GONE else View.VISIBLE
        binding.lyricList.visibility=if(!inlineQueueVisible && (lyricsVisible || lyricPresentation != null)) View.VISIBLE else View.GONE
        binding.lyricEmpty.visibility=if(!inlineQueueVisible && (lyricsVisible || lyricPresentation != null) && lyrics.itemCount == 0) View.VISIBLE else View.GONE
        binding.lyricLookupStatus.visibility = if (!inlineQueueVisible && lyrics.itemCount > 0 && binding.lyricLookupStatus.text.isNotBlank()) View.VISIBLE else View.GONE
        binding.lyricsButton.isSelected=lyricsVisible
        lyricPresentation?.playback(resumed && controller?.isPlaying == true, lyricsVisible && lyrics.itemCount > 0)
        refreshLyricClock()
        if(binding.albumArt.standalone) {
            PodGlassView.styleHeaderButton(binding.lyricsButton,R.drawable.ic_player_lyrics,if(lyricsVisible) "显示封面" else "显示歌词")
            centerGlyph(binding.lyricsButton,R.drawable.ic_player_lyrics)
            binding.lyricsButton.background = if (lyricsVisible) android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 24 * resources.displayMetrics.density
                setColor(0x36ffffff)
            } else null
        } else binding.lyricsButton.text=if(lyricsVisible) "封面" else "歌词"
        updateLyricFollow()
    }

    private fun updateLyricFollow() {
        lyricFollow?.visibility = if (lyricsVisible && lyricsUserScrolling && document != null) View.VISIBLE else View.GONE
    }

    private fun scrollToLyric() {
        lyricsUserScrolling = false
        updateLyricFollow()
        val index=document?.lineIndexAt(controller?.currentPosition ?: 0) ?: -1
        if(index>=0) binding.lyricList.post {
            smoothLyricTo(index)
        }
    }
    private fun renderProgress() {
        val player=controller ?: return
        val duration=player.duration; val position=player.currentPosition.coerceAtLeast(0)
        binding.positionSeekBar.isEnabled=duration>0 && player.isCurrentMediaItemSeekable
        val elapsed = time(position)
        if (!dragging) {
            binding.positionSeekBar.progress = if (duration > 0) (position * 1000 / duration).toInt().coerceIn(0, 1000) else 0
            if (!android.text.TextUtils.equals(binding.positionText.text, elapsed)) binding.positionText.text = elapsed
        }
        val remaining = if (duration > 0) "−" + time((duration - position).coerceAtLeast(0)) else "--:--"
        if (!android.text.TextUtils.equals(binding.durationText.text, remaining)) binding.durationText.text = remaining
        val description = if (duration > 0) "$elapsed / ${time(duration)}" else "时长未知"
        if (!android.text.TextUtils.equals(binding.positionSeekBar.stateDescription, description)) {
            binding.positionSeekBar.stateDescription = description
        }
        updateLyricPosition(position, duration)
    }

    private val lyricClock = object : Runnable {
        override fun run() {
            val player = controller ?: return
            if (!resumed || !lyricsVisible || document?.lines.isNullOrEmpty() || !player.isPlaying) return
            updateLyricPosition(player.currentPosition, player.duration)
            handler.postDelayed(this, 32)
        }
    }

    private fun refreshLyricClock() {
        if (!resumed || !lyricsVisible || controller?.isPlaying != true || document?.lines.isNullOrEmpty())
            handler.removeCallbacks(lyricClock)
        else if (!handler.hasCallbacks(lyricClock)) handler.post(lyricClock)
    }

    private fun updateLyricPosition(position: Long, duration: Long) {
        val doc = document ?: return
        val index = doc.lineIndexAt(position)
        if(lyrics.highlight(index) && lyricsVisible && !lyricsUserScrolling && binding.lyricList.scrollState != RecyclerView.SCROLL_STATE_DRAGGING && index>=0)
            smoothLyricTo(index)
        if (lyricsVisible && index >= 0) {
            val start = doc.lines[index].timestampMs
            val end = doc.lines.getOrNull(index + 1)?.timestampMs ?: duration.takeIf { it > start } ?: (start + 4000)
            lyrics.updateFill(index, doc.lines[index].sungFraction(position, end))
        }
    }
    private fun smoothLyricTo(index:Int) {
        val layout=binding.lyricList.layoutManager as LinearLayoutManager
        if(!com.qingyin.a306player.ui.PodMotion.enabled(binding.lyricList)) {
            layout.scrollToPositionWithOffset(index,0);return
        }
        val scroller=object:androidx.recyclerview.widget.LinearSmoothScroller(this) {
            override fun calculateDyToMakeVisible(view:View,snapPreference:Int):Int = binding.lyricList.paddingTop-view.top
            override fun calculateTimeForScrolling(dx:Int):Int = super.calculateTimeForScrolling(dx).coerceIn(160,420)
        }
        scroller.targetPosition=index;layout.startSmoothScroll(scroller)
    }
    override fun onBackToHome() {
        if (inlineQueueVisible) closeInlineQueue() else super.onBackToHome()
    }

    private fun closeInlineQueue(toLyrics: Boolean = false) {
        val panel = queuePanel ?: return
        inlineQueueVisible = false
        lyricsVisible = toLyrics
        binding.queueButton.isSelected = false
        binding.queueButton.background = null
        if (toLyrics) {
            lyricsUserScrolling = false
            showLyrics()
            scrollToLyric()
            panel.animate().alpha(0f).setDuration(160).withEndAction {
                (panel.parent as? ViewGroup)?.removeView(panel)
            }.start()
        } else {
            lyricPresentation?.show(false, true) {
                (panel.parent as? ViewGroup)?.removeView(panel)
                showLyrics()
            }
        }
    }

    private fun showQueue() {
        if (inlineQueueVisible) { closeInlineQueue(); return }
        // A second tap can reverse the cover motion before the retiring panel is detached.
        queuePanel?.let { old ->
            if (old.parent === binding.lyricList.parent) {
                old.animate().cancel()
                (old.parent as? ViewGroup)?.removeView(old)
            }
        }
        val player = controller ?: return
        val panel = com.qingyin.a306player.ui.glass.PlayerQueuePanel(if (lyricPresentation != null) binding.root.context else this,
            onPick = { index ->
                if (index in 0 until player.mediaItemCount) {
                    player.seekTo(index, 0); player.prepare(); player.play()
                    if (!inlineQueueVisible) dismissPodOverlay()
                }
            },
            onMore = { index ->
                val expected = if(index in 0 until player.mediaItemCount) player.getMediaItemAt(index) else null
                showPodChoices("曲目操作", listOf("从队列移出", "取消"), restoreParentAfterChoice=false) { action ->
                    if (action == 0 && expected != null && index in 0 until player.mediaItemCount &&
                        player.getMediaItemAt(index) == expected) player.removeMediaItem(index)
                    if (lyricPresentation == null) showQueue() else queuePanel?.bind(player)
                }
            },
            onMode = {
                PlaybackMode.apply(PlaybackMode.next(PlaybackMode.from(player)), player)
                queuePanel?.bind(player)
            },
            onClear = {
                showPodChoices("清空队列？", listOf("清空队列", "取消"), restoreParentAfterChoice=false) { action ->
                    if(action == 0) player.clearMediaItems()
                    if (lyricPresentation == null) showQueue() else queuePanel?.bind(player)
                }
            },
        )
        queuePanel = panel
        panel.bind(player)
        if (lyricPresentation == null) {
            showPodOverlay("播放队列", panel)
        } else {
            inlineQueueVisible = true
            lyricsVisible = false
            sleeveMotion?.finishOpening()
            val host = binding.lyricList.parent as android.widget.FrameLayout
            val stack = requireNotNull(binding.transportStack)
            fun queueHeight(): Int {
                val transport = stack.getChildAt(stack.indexOfChild(binding.playingSource) + 1)
                return (transport.top - binding.lyricsStage.top - host.top).coerceAtLeast(0)
            }
            host.addView(panel, android.widget.FrameLayout.LayoutParams(-1, queueHeight()))
            panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val available = queueHeight()
                if (available > 0 && panel.layoutParams.height != available)
                    panel.layoutParams = panel.layoutParams.apply { height = available }
            }
            binding.queueButton.isSelected = true
            binding.queueButton.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 24 * resources.displayMetrics.density
                setColor(0x36ffffff)
            }
            showLyrics(animate = true)
        }
        panel.scrollToCurrent()
    }

    private inner class LinesAdapter(val click: (Int)->Unit) : RecyclerView.Adapter<LinesAdapter.Holder>() {
        private var lines: List<String> = emptyList(); private var active=-1
        private var fill = 0f
        fun updateFill(index: Int, value: Float) {
            fill = value
            (binding.lyricList.findViewHolderForAdapterPosition(index) as? Holder)?.text?.setSungFraction(value)
        }
        inner class Holder(val text: com.qingyin.a306player.ui.glass.AnimatedLyricLine) : RecyclerView.ViewHolder(text)
        private var plainText = false
        fun setLines(value: List<String>, plain: Boolean = false) { plainText=plain; lines=value; active=-1; notifyDataSetChanged() }
        fun highlight(index: Int): Boolean { if(index==active) return false; val old=active; active=index; fill=0f; if(old in lines.indices) notifyItemChanged(old,"active"); if(index in lines.indices) notifyItemChanged(index,"active"); return true }
        override fun getItemCount()=lines.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val d=resources.displayMetrics.density
            return Holder(com.qingyin.a306player.ui.glass.AnimatedLyricLine(parent.context).apply {
                layoutParams=RecyclerView.LayoutParams(-1,-2); minHeight=(56*d).toInt(); gravity=Gravity.CENTER_VERTICAL
                setPadding(0,(12*d).toInt(),(8*d).toInt(),(12*d).toInt()); textSize=if(binding.albumArt.standalone) 30f else 22f
                setTypeface(null,android.graphics.Typeface.BOLD)
            })
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.text.text=lines[position]
            holder.text.setActive(plainText || position==active,false)
            holder.text.setSungFraction(if(plainText) 1f else if(position==active) fill else 0f)
            if (plainText) {
                holder.text.setOnClickListener(null)
                holder.text.isClickable = false
            } else holder.text.setOnClickListener {
                val index=holder.bindingAdapterPosition
                if(index!=RecyclerView.NO_POSITION) click(index)
            }
        }
        override fun onBindViewHolder(holder:Holder,position:Int,payloads:MutableList<Any>) {
            if(payloads.isEmpty()) onBindViewHolder(holder,position) else { holder.text.setActive(position==active,true); holder.text.setSungFraction(if(position==active) fill else 0f) }
        }
        override fun onViewAttachedToWindow(holder:Holder) {super.onViewAttachedToWindow(holder);holder.text.reveal(holder.bindingAdapterPosition.coerceAtLeast(0))}
    }
    private fun time(ms: Long): String { val s=(ms/1000).coerceAtLeast(0); return "${s/60}:${(s%60).toString().padStart(2,'0')}" }
    private fun playError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "文件不存在或目录授权失效"
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "解码失败，文件可能损坏"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> "音频输出初始化失败，请重新打开播放器"
        else -> "无法播放 · ${error.errorCodeName}"
    }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (lyricsVisible && event.actionMasked == android.view.MotionEvent.ACTION_DOWN) lyricPresentation?.wake()
        return super.dispatchTouchEvent(event)
    }

    override fun onSaveInstanceState(outState: Bundle) { outState.putBoolean("lyrics",lyricsVisible); outState.putBoolean("queue", inlineQueueVisible); super.onSaveInstanceState(outState) }
    private fun syncVolume() {
        val bar = findViewById<com.qingyin.a306player.ui.glass.liquid.LiquidSeekBar>(R.id.musicVolume) ?: return
        if (!bar.isTracking) bar.progress = getSystemService(android.media.AudioManager::class.java)
            .getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val handled = super.onKeyUp(keyCode, event)
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_MUTE) handler.post { syncVolume() }
        return handled
    }

    override fun onResume() {
        super.onResume(); resumed=true; syncVolume()
        controller?.addListener(listener)
        render()
    }
    override fun onPause() {
        resumed=false; lyricPresentation?.playback(false, false); handler.removeCallbacks(lyricClock); controller?.removeListener(listener)
        handler.removeCallbacks(tick)
        if(loadJob?.isActive==true) { loadJob?.cancel(); displayedId="" }
        super.onPause()
    }
    override fun onDestroy() {
        lyricPresentation?.dispose()
        sleeveMotion?.dispose()
        scope.cancel(); handler.removeCallbacksAndMessages(null)
        controller?.removeListener(listener)
        super.onDestroy()
    }
}
