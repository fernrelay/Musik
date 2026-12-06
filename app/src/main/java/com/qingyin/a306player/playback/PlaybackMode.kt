package com.qingyin.a306player.playback

import androidx.media3.common.Player

enum class PlaybackMode(val label: String) {
    ORDER("顺序播放"),
    SHUFFLE("随机播放"),
    REPEAT_ONE("单曲循环");

    companion object {
        fun from(player: Player): PlaybackMode = when {
            player.repeatMode == Player.REPEAT_MODE_ONE -> REPEAT_ONE
            player.shuffleModeEnabled -> SHUFFLE
            else -> ORDER
        }

        fun apply(mode: PlaybackMode, player: Player) {
            when (mode) {
                ORDER -> {
                    player.shuffleModeEnabled = false
                    player.repeatMode = Player.REPEAT_MODE_ALL
                }
                SHUFFLE -> {
                    player.shuffleModeEnabled = true
                    player.repeatMode = Player.REPEAT_MODE_ALL
                }
                REPEAT_ONE -> {
                    player.shuffleModeEnabled = false
                    player.repeatMode = Player.REPEAT_MODE_ONE
                }
            }
        }

        fun next(mode: PlaybackMode): PlaybackMode = when (mode) {
            ORDER -> SHUFFLE
            SHUFFLE -> REPEAT_ONE
            REPEAT_ONE -> ORDER
        }
    }
}
