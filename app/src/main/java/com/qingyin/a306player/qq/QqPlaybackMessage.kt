package com.qingyin.a306player.qq

import androidx.media3.common.PlaybackException

fun qqPlaybackMessage(error: PlaybackException): String {
    val reason = generateSequence<Throwable>(error) { it.cause }.mapNotNull { it.message }
        .firstOrNull { it.matches(Regex("QQ_[A-Za-z0-9_]+")) }
        ?: QqPlaybackStatus.value.takeIf { it.startsWith("QQ_") }.orEmpty()
    return when {
        reason.contains("NO_PERMISSION") -> "QQ 未授权此歌曲/音质 · 搜得到不代表可整首播放；可在 QQ 页更换音质"
        reason.contains("AUTH_EXPIRED") -> "QQ 登录已过期或账号已切换 · 请在 QQ 页重新登录"
        reason.contains("NETWORK") || reason.contains("TIMEOUT") -> "QQ 网络请求失败 · 请检查网络后重试"
        else -> "QQ 播放失败 · ${error.errorCodeName}"
    }
}
