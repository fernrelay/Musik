package com.qingyin.a306player.playback
import android.os.Handler
import android.view.KeyEvent
import androidx.media3.common.Player

/** Only scheduled while a transport key is held. Volume, power and HOLD remain system owned. */
class SideKeyHandler(private val player: Player, private val handler: Handler) {
    private var key = 0
    private var seeking = false
    private var started = 0L
    private val repeat = object : Runnable {
        override fun run() {
            if (key == 0) return
            if (android.os.SystemClock.uptimeMillis() - started > 15000) { close(); return }
            seeking = true
            if (player.isCurrentMediaItemSeekable) {
                val direction = if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) -1 else 1
                val target = (player.currentPosition + direction * 5000L).coerceAtLeast(0)
                player.seekTo(if (player.duration > 0) target.coerceAtMost(player.duration) else target)
            }
            handler.postDelayed(this, 180)
        }
    }
    fun handle(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_MEDIA_PREVIOUS && event.keyCode != KeyEvent.KEYCODE_MEDIA_NEXT) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            close(); key = event.keyCode; started = event.eventTime
            handler.postDelayed(repeat, 450)
        } else if (event.action == KeyEvent.ACTION_UP && key == event.keyCode) {
            val shortPress = !seeking && !event.isCanceled && event.eventTime - started < 450
            close()
            if (shortPress) {
                if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) player.seekToPrevious()
                else player.seekToNextMediaItem()
            }
        }
        return true
    }
    fun close() { handler.removeCallbacks(repeat); key = 0; seeking = false }
}
