package com.qingyin.qqmusic

import java.net.URI
import java.net.URLEncoder

/** Preserve signed query bytes. Never add a second vkey/guid to an upstream URL. */
object QqStreamUrl {
    fun cdnRoot(candidates: List<String>): String {
        // Native dispatch may put a cleartext IP node first. Do not disable TLS
        // verification or enable cleartext globally to use it.
        return candidates.firstOrNull { raw ->
            runCatching { URI(raw).let { it.scheme in setOf("https", "http") &&
                it.host?.lowercase()?.endsWith(".qq.com") == true && it.userInfo == null &&
                it.port in listOf(-1, 443) } }.getOrDefault(false)
        }?.let { if (it.startsWith("http:")) "https" + it.substring(4) else it }?.trimEnd('/')
            ?: "https://isure.stream.qqmusic.qq.com"
    }
    fun authorized(raw: String, vkey: String, guid: String, uin: String): String {
        val uri = URI(raw)
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme in setOf("https", "http") && uri.userInfo == null &&
            (host.endsWith(".qq.com") || host.endsWith(".qqmusic.qq.com"))) { "QQ_CDN_HOST_REJECTED host=$host scheme=${uri.scheme}" }
        // These dispatch hosts support TLS; never send a playback ticket in cleartext.
        val secure = if (uri.scheme == "http") "https" + raw.substring(4) else raw
        val names = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        if (!names["vkey"].isNullOrBlank()) return secure
        if (vkey.isBlank()) throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 音源授权缺少 vkey")
        val missing = linkedMapOf("vkey" to vkey, "guid" to guid, "uin" to uin, "fromtag" to "66").filterKeys { it !in names }
        return secure + (if (uri.rawQuery == null) "?" else "&") + missing.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
    }
}
