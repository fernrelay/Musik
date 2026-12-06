package com.qingyin.a306player.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.qingyin.a306player.diagnostics.AudioDiagnosticsRecorder
import com.qingyin.a306player.diagnostics.DiagnosticRenderersFactory
import com.qingyin.a306player.audio.EqualizerController
import com.qingyin.a306player.storage.NcmDataSource

@UnstableApi
class PlaybackService : MediaSessionService() {
    private lateinit var sideKeys: SideKeyHandler
    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession
    private lateinit var stateStore: PlaybackStateStore
    private lateinit var diagnostics: AudioDiagnosticsRecorder
    private lateinit var equalizerController: EqualizerController
    private var sleepTimer: com.qingyin.a306player.automation.ServiceSleepTimer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = object : Runnable {
        override fun run() {
            if (::player.isInitialized) stateStore.save(player)
            if (::player.isInitialized && (player.isPlaying || player.playWhenReady)) {
                handler.postDelayed(this, SAVE_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        stateStore = PlaybackStateStore(this)
        diagnostics = AudioDiagnosticsRecorder(this)
        val floatOutput = com.qingyin.a306player.audio.AudioOutputSettings.isFloat(this)
        com.qingyin.a306player.audio.EqualizerRuntime.integerMode = !floatOutput
        equalizerController = EqualizerController(this)
        diagnostics.setFloatOutputRequested(floatOutput)
        val renderersFactory = DiagnosticRenderersFactory(this, diagnostics, floatOutput)
            .setEnableAudioFloatOutput(true)
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Musik")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(false)
        val defaultMediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpDataSourceFactory))
        val ncmMediaSourceFactory = ProgressiveMediaSource.Factory(NcmDataSource.Factory(contentResolver))
        val qqFactory = ProgressiveMediaSource.Factory { com.qingyin.a306player.qq.QqDataSource(this) }.setLoadErrorHandlingPolicy(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(0))
        val kugouFactory = ProgressiveMediaSource.Factory(androidx.media3.datasource.ResolvingDataSource.Factory(httpDataSourceFactory) { spec ->
            spec.withUri(com.qingyin.a306player.kugou.KugouMusic.forPlayback(this, spec.uri))
        })
        val mediaSourceFactory = RoutingMediaSourceFactory(defaultMediaSourceFactory, ncmMediaSourceFactory, qqFactory, kugouFactory)

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 30_000, 800, 1500)
                .setTargetBufferBytes(16 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { exoPlayer ->
                exoPlayer.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(
                                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED
                            )) stateStore.save(player)
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        diagnostics.onError(error.errorCodeName)
                        android.util.Log.e("QingyinAudio", error.errorCodeName)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if(exoPlayer.isPlaying) recordLocalListen()
                        LocalPlayNext.onTransition(exoPlayer, mediaItem, reason)
                        mediaItem?.let(diagnostics::onSource)
                        equalizerController.attach(player.audioSessionId)
                    }

                    private fun recordLocalListen(){
                        val uri=exoPlayer.currentMediaItem?.localConfiguration?.uri ?: return
                        if(uri.scheme=="qingyin-qq") com.qingyin.a306player.HomePins.rememberPlayed(this@PlaybackService,exoPlayer.currentMediaItem!!.mediaId)
                        if(uri.scheme=="content") com.qingyin.a306player.HomePins.rememberPlayed(this@PlaybackService,uri.toString())
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if(isPlaying) recordLocalListen()
                        handler.removeCallbacks(saveRunnable)
                        if (isPlaying) handler.postDelayed(saveRunnable, SAVE_INTERVAL_MS)
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (playWhenReady) sleepTimer?.checkDeadline()
                        if (!playWhenReady) handler.removeCallbacks(saveRunnable)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            equalizerController.attach(player.audioSessionId)
                            val expected=exoPlayer.currentMediaItem?.mediaMetadata?.extras?.getLong("qqDurationMs") ?: 0
                            if(expected>0 && exoPlayer.duration>0 && exoPlayer.duration+5000<expected) {
                                com.qingyin.a306player.qq.QqPlaybackStatus.value="QQ_DURATION_MISMATCH"
                                exoPlayer.pause()
                            }
                        }
                    }
                })
            }

        stateStore.restore(player)
        sleepTimer = com.qingyin.a306player.automation.ServiceSleepTimer(this) { player.pause() }
        if (player.mediaItemCount > 0) player.prepare()
        player.currentMediaItem?.let(diagnostics::onSource)
        equalizerController.attach(player.audioSessionId)
        sideKeys = SideKeyHandler(player, handler)
        mediaSession = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val defaults = super.onConnect(session, controller)
                if (controller.uid != android.os.Process.myUid()) return defaults
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(defaults.availableSessionCommands.buildUpon().add(LocalPlayNext.command).build())
                    .setAvailablePlayerCommands(defaults.availablePlayerCommands)
                    .build()
            }

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: androidx.media3.session.SessionCommand, args: android.os.Bundle
            ): com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.SessionResult> {
                if (controller.uid != android.os.Process.myUid() || customCommand != LocalPlayNext.command)
                    return super.onCustomCommand(session, controller, customCommand, args)
                val items=LocalPlayNext.decode(args)
                val owner=if(items.any {it.localConfiguration?.uri?.scheme=="qingyin-qq"})
                    com.qingyin.a306player.qq.QqCredentialVault(this@PlaybackService).load()?.musicId else null
                val valid=items.isNotEmpty() && items.all { item ->
                    val uri=item.localConfiguration?.uri
                    uri?.scheme=="content" || (uri?.scheme=="qingyin-qq" && owner!=null &&
                        uri.host?.toLongOrNull()==owner && item.mediaId=="qq:${uri.host}:${uri.lastPathSegment}")
                }
                val code=if(valid) {
                    LocalPlayNext.enqueue(player,items)
                    androidx.media3.session.SessionResult.RESULT_SUCCESS
                } else androidx.media3.session.SessionResult.RESULT_ERROR_BAD_VALUE
                return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(code))
            }

            override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: android.content.Intent): Boolean {
                @Suppress("DEPRECATION")
                val event = intent.getParcelableExtra<android.view.KeyEvent>(android.content.Intent.EXTRA_KEY_EVENT) ?: return false
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    when (event.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            player.seekToNextMediaItem(); return true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            player.seekToPreviousMediaItem(); return true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                            if (player.isPlaying) player.pause() else player.play(); return true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            player.play(); return true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            player.pause(); return true
                        }
                    }
                }
                if (event.keyCode in setOf(
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        android.view.KeyEvent.KEYCODE_HEADSETHOOK)) return true
                return sideKeys.handle(event)
            }
        }).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = mediaSession

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        if (::player.isInitialized) stateStore.save(player)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        sleepTimer?.close()
        if (::sideKeys.isInitialized) sideKeys.close()
        handler.removeCallbacksAndMessages(null)
        if (::player.isInitialized) stateStore.save(player)
        if (::player.isInitialized) player.release()
        if (::equalizerController.isInitialized) equalizerController.close()
        if (::mediaSession.isInitialized) mediaSession.release()
        super.onDestroy()
    }

    private class RoutingMediaSourceFactory(
        private val defaultFactory: DefaultMediaSourceFactory,
        private val ncmFactory: ProgressiveMediaSource.Factory,
        private val qqFactory: ProgressiveMediaSource.Factory,
        private val kugouFactory: ProgressiveMediaSource.Factory,
    ) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(
            drmSessionManagerProvider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider
        ): MediaSource.Factory {
            defaultFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
            ncmFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
            return this
        }

        override fun setLoadErrorHandlingPolicy(
            loadErrorHandlingPolicy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
        ): MediaSource.Factory {
            defaultFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            ncmFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            return this
        }

        override fun getSupportedTypes(): IntArray = defaultFactory.supportedTypes

        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            if (mediaItem.localConfiguration?.uri?.scheme=="qingyin-qq") {
                qqFactory.createMediaSource(mediaItem)
            } else if (mediaItem.localConfiguration?.uri?.scheme == "musik-kugou") {
                kugouFactory.createMediaSource(mediaItem)
            } else if (PlaybackMediaItem.isNcm(mediaItem)) {
                ncmFactory.createMediaSource(mediaItem)
            } else {
                defaultFactory.createMediaSource(mediaItem)
            }
    }

    companion object {
        private const val SAVE_INTERVAL_MS = 15_000L
    }
}
