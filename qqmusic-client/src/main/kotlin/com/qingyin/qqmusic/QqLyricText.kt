package com.qingyin.qqmusic

import java.util.Base64

internal fun decodeLyric(value: String): String {
    require(value.length <= 1024 * 1024) { "Lyric exceeds limit" }
    val raw = value.trim()
    val compact = raw.filterNot(Char::isWhitespace)
    val text = if (!raw.startsWith("[") && compact.length >= 8 && compact.length % 4 == 0 &&
        compact.matches(Regex("[A-Za-z0-9+/]+={0,2}"))) {
        runCatching { String(Base64.getDecoder().decode(compact), Charsets.UTF_8).removePrefix("\uFEFF") }
            .getOrNull()?.takeIf { !it.contains('\uFFFD') && (it.contains('[') || it.any { ch -> ch in '\u4e00'..'\u9fff' }) } ?: raw
    } else raw
    // Numeric entities are returned by some QQ web responses.
    return Regex("&#(x[0-9a-fA-F]+|[0-9]+);").replace(text) { match ->
        val token = match.groupValues[1]
        val code = if (token.startsWith("x")) token.drop(1).toIntOrNull(16) else token.toIntOrNull()
        if (code != null && Character.isValidCodePoint(code) && code !in 0xD800..0xDFFF)
            String(Character.toChars(code)) else match.value
    }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
