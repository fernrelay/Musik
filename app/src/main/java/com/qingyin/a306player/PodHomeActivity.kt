package com.qingyin.a306player

import android.content.Intent
import android.net.Uri
import android.os.*
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.media3.common.Player
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.a306player.ui.ArtworkLoader
import com.qingyin.a306player.ui.PlaybackActivity
import kotlinx.coroutines.*
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.playback.PlaybackMediaItem

/** MusikUI V2 home: real Backdrop (blur + vibrancy + lens) Compose surface. */
open class PodHomeActivity : PlaybackActivity() {
    internal enum class Entry { Home, Account, Assistant }
    internal open val entry: Entry get() = Entry.Home
    internal fun assistantTrack() = controller?.currentMediaItem?.let {
        it to (controller?.duration ?: 0L)
    }

    private var openingCover=false
    override fun displayForTransition():android.view.View?=null
    fun openPlayerFromCover(cover:android.view.View) {
        if(openingCover) return
        openingCover=true
        com.qingyin.a306player.ui.CoverTransition.setSource(cover)
        val id=controller?.currentMediaItem?.mediaId
        val bitmap=((cover as? android.widget.ImageView)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        com.qingyin.a306player.ui.CoverTransition.rememberArtwork(id,bitmap)
        if(com.qingyin.a306player.ui.PodMotion.enabled(cover)) {
            val transition=com.qingyin.a306player.ui.CoverTransition
            val xy=IntArray(2)
            cover.getLocationOnScreen(xy)
            val bounds=android.graphics.Rect(xy[0],xy[1],xy[0]+cover.width,xy[1]+cover.height)
            startActivity(Intent(this,NowPlayingActivity::class.java).putExtra(transition.EXTRA,true)
                .putExtra("sleeveId",id).putExtra("sleeveBounds",bounds),
                android.app.ActivityOptions.makeCustomAnimation(this,0,0).toBundle())
        } else startActivity(Intent(this,NowPlayingActivity::class.java))
    }
    private val titleState = mutableStateOf("未在播放")
    private val artistState = mutableStateOf("")
    private val playingState = mutableStateOf(false)
    private val hasItemState = mutableStateOf(false)
    private val artState = mutableStateOf<ImageBitmap?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var artJob: Job? = null
    private var artworkKey: String? = null
    private var resumed = false
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { if (resumed) render() }
    }

    // Home owns the reference liquid surface and must not receive the legacy
    // View-page header bridge underneath it.
    override fun useLegacyLiquidChrome() = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        scope.launch(Dispatchers.IO) { com.qingyin.a306player.automation.DailyRecommendations.restore(applicationContext) }
        val compose = ComposeView(this).apply {
            id = R.id.musik_home_content
            // Activity transitions temporarily detach the decor. Root state
            // must survive that handoff, including the selected bottom tab.
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MusikRootPages(
                    title = titleState,
                    artist = artistState,
                    art = artState,
                    playing = playingState,
                    hasItem = hasItemState,
                    onOpenPlayer = { startActivity(Intent(this@PodHomeActivity, NowPlayingActivity::class.java)) },
                    onTogglePlayback = ::togglePlayback,
                    onNext = { controller?.seekToNextMediaItem() },
                    onPlayTrack = ::playLocal,
                    onPlayNext = ::queueNext
                )
            }
        }
        setContentView(compose)
        withController { connected ->
            if (resumed) { connected.addListener(listener); render() }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // This activity handles uiMode in place. Focus need not change when the theme does.
        com.qingyin.a306player.ui.UiAppearance.showStatusBar(this, podRoot)
    }

    internal fun playKugou(song: com.qingyin.a306player.kugou.KugouSong, cover: Uri?, account: String?, enqueue: Boolean) {
        withController { player ->
            val item = song.mediaItem(cover, account)
            if (enqueue && player.mediaItemCount > 0) {
                player.addMediaItem(item)
                Toast.makeText(this, "已加入播放队列", Toast.LENGTH_SHORT).show()
            } else {
                player.setMediaItem(item)
                player.prepare()
                player.play()
            }
        }
    }

    private fun playLocal(track: LocalTrackEntity, visible: List<LocalTrackEntity>) {
        withController { player ->
            val readable = visible.filter { it.readable }
            val index = readable.indexOfFirst { it.documentUri == track.documentUri }
            if (index < 0) return@withController
            player.setMediaItems(readable.map(PlaybackMediaItem::fromTrack), index, androidx.media3.common.C.TIME_UNSET)
            player.prepare(); player.play()
        }
    }

    private fun queueNext(track: LocalTrackEntity) {
        if (!track.readable) return
        withController { player ->
            val result = player.sendCustomCommand(com.qingyin.a306player.playback.LocalPlayNext.command,
                PlaybackMediaItem.fromTrack(track).toBundleIncludeLocalConfiguration())
            result.addListener({
                val ok = runCatching { result.get().resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS }
                    .getOrDefault(false)
                Toast.makeText(this, if (ok) "已安排播放 · ${track.title}" else "无法加入播放队列", Toast.LENGTH_SHORT).show()
            }, mainExecutor)
        }
    }

    private fun render() {
        val player = controller
        val item = player?.currentMediaItem
        titleState.value = item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() } ?: "未在播放"
        artistState.value = item?.mediaMetadata?.artist?.toString().orEmpty()
        playingState.value = player?.isPlaying == true
        hasItemState.value = item != null
        val key = item?.let { "${it.mediaId}:${it.mediaMetadata.artworkUri}" }
        if (artworkKey == key) return
        if (!resumed) return
        artworkKey = key
        artJob?.cancel()
        if (item == null) {artState.value=null;return}
        artJob = scope.launch {
            try {
                val extras = item.mediaMetadata.extras
                val bitmap = com.qingyin.a306player.ui.CoverTransition.artwork(item.mediaId) ?: withContext(Dispatchers.IO) {
                    val online=item.mediaId.split(":",limit=3)
                    if (item.mediaId.startsWith("kugou:")) item.mediaMetadata.artworkUri?.let { com.qingyin.a306player.qq.QqPresentation.catalogArtwork(this@PodHomeActivity, it.toString(), 512) }
                    else if(online.size==3 && online[0]=="qq") com.qingyin.a306player.qq.QqPresentation.artwork(this@PodHomeActivity,online[1].toLong(),extras?.getString("qqAlbumMid").orEmpty()) else ArtworkLoader.load(
                        this@PodHomeActivity,
                        item.localConfiguration?.uri ?: Uri.parse(item.mediaId),
                        extras?.getBoolean(PlaybackExtras.IS_NCM) == true,
                        640
                    )
                }
                ensureActive()
                if (resumed && artworkKey == key) {
                    artState.value = bitmap?.asImageBitmap()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                if(resumed && artworkKey==key) {artState.value=null}
            }
        }
    }
    private fun togglePlayback() {
        val player = controller ?: return
        if (player.isPlaying) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
        playingState.value = player.isPlaying
    }
    override fun onBackToHome() { /* launcher root: stay */ }
    override fun onResume() {
        super.onResume()
        scope.launch(Dispatchers.IO) { com.qingyin.a306player.ui.glass.CustomBackground.refresh(applicationContext) }
        openingCover=false; resumed = true; controller?.addListener(listener); render()
    }
    override fun onPause() {
        resumed = false; controller?.removeListener(listener)
        if (artJob?.isActive == true) { artJob?.cancel(); artworkKey = null }
        super.onPause()
    }
    override fun onDestroy() {
        scope.cancel(); controller?.removeListener(listener)
        super.onDestroy()
    }

}
