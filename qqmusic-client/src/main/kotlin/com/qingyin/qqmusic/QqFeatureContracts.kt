package com.qingyin.qqmusic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneOffset

/**
 * Wire contracts verified against primary open-source code (no proxy server required):
 * QQMusicApi c046788dd1f11daacc74da487cbbf1bcd8ac6f33:
 * https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/modules/recommend.py
 * https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/models/recommend.py
 * https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/modules/songlist.py
 * https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/utils/common.py
 * https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/models/user.py
 * That SDK exposes the home feed but not a named daily method; the daily card selector is verified in:
 * https://github.com/Yyyangshenghao/simple-music/blob/d1adb95b75df1d6089c3f183ffb1aa350c908cad/server/routes/qq-account-data.ts#L70-L104
 * musiche 274a7648e1e26f9065f290dba24afd446b4a9edd uses HTML scraping for daily();
 * it is deliberately not substituted for this native CGI flow.
 */
internal object QqFeatureContracts {
    fun shanghaiDay(seconds: Long) = Instant.ofEpochSecond(seconds).atOffset(ZoneOffset.ofHours(8)).toLocalDate()

    fun dailyPlaylistId(data: JsonObject, day: java.time.LocalDate): Long {
        status(data, "retcode")
        val cards = array(data, "v_shelf").flatMap { shelf ->
            array(obj(shelf), "v_niche").flatMap { niche -> array(obj(niche), "v_card").map(::obj) }
        }.filter { number(it, "subtype") == 510L }
        val card = cards.singleOrNull() ?: protocol("QQ 日推卡片缺失或不唯一")
        val id = number(card, "id")?.takeIf { it > 0 } ?: protocol("QQ 日推歌单 ID 无效")
        val time = number(card, "time")?.takeIf { it in 1_000_000_000L..9_999_999_999L }
            ?: protocol("QQ 日推日期缺失")
        if (shanghaiDay(time) != day) protocol("QQ 日推日期已过期")
        return id
    }

    fun discoverPlaylists(data: JsonObject): List<QqPlaylist> {
        checkOptionalStatus(data, "retcode", "code")
        val rows = array(data, "List")
        // HasMore and FromLimit describe continuation, not a total playlist count.
        flag(data, "HasMore")
        if ((number(data, "FromLimit") ?: -1) < 0) protocol("QQ 歌单广场分页字段缺失")
        return rows.map { row ->
            val basic = obj(obj(obj(row)["Playlist"])["basic"])
            val id = number(basic, "tid")?.takeIf { it > 0 } ?: protocol("QQ 歌单广场 ID 无效")
            val title = text(basic, "title")?.takeIf { it.isNotBlank() } ?: protocol("QQ 歌单广场标题缺失")
            val count = listOf("song_cnt", "songnum", "songNum").firstNotNullOfOrNull { number(basic, it) } ?: 0
            if (count !in 0..Int.MAX_VALUE.toLong()) protocol("QQ 歌单广场歌曲数量无效")
            QqPlaylist(id, title, (basic["creator"] as? JsonObject)?.let { text(it, "nick") }.orEmpty(),
                count.toInt(), QqPlaylist.Kind.DISCOVERED)
        }.distinctBy { it.id }
    }

    fun requireOwnedCreatedPlaylist(data: JsonObject, credential: QqCredential, playlist: QqPlaylist) {
        checkOptionalStatus(data, "retCode", "code")
        if (!flag(data, "bFinish")) protocol("QQ 创建歌单尚未完整返回")
        val rows = array(data, "v_playlist").map(::obj)
        // Never trust the caller's kind/owner text alone, or confuse the public TID with a dirId.
        val matching = rows.filter { number(it, "tid") == playlist.id }
        val target = matching.singleOrNull() ?: denied()
        if (number(target, "dirId") != playlist.dirId.toLong() ||
            rows.count { number(it, "dirId") == playlist.dirId.toLong() } != 1) denied()
        if (target["invalid"] != null && flag(target, "invalid")) denied()
        if (target["uin"] != null && text(target, "uin") != credential.musicId.toString()) denied()
        if (data["v_delTid"] != null && array(data, "v_delTid").any {
                (it as? JsonPrimitive)?.longOrNull == playlist.id
            }) denied()
    }

    fun writeSongType(readType: Int): Int = when (readType) {
        0, 1 -> 0
        5, 111, 112, 113 -> readType
        else -> 1
    }

    fun checkOptionalStatus(data: JsonObject, vararg names: String) {
        names.filter { data.containsKey(it) }.forEach { status(data, it) }
    }

    private fun status(data: JsonObject, name: String) {
        val code = number(data, name) ?: protocol("QQ 响应缺少有效业务状态")
        if (code != 0L) throw QqApiException(QqErrorKind.SERVER,
            code.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt(), "QQ 服务返回业务错误 ($code)")
    }

    fun flag(data: JsonObject, name: String): Boolean = when (text(data, name)) {
        "1", "true" -> true
        "0", "false" -> false
        else -> protocol("QQ 响应缺少有效分页或状态标记")
    }

    private fun number(data: JsonObject, name: String) = (data[name] as? JsonPrimitive)?.longOrNull
    private fun text(data: JsonObject, name: String) = (data[name] as? JsonPrimitive)?.contentOrNull
    private fun obj(value: kotlinx.serialization.json.JsonElement?) = value as? JsonObject ?: protocol("QQ 响应对象结构改变")
    private fun array(data: JsonObject, name: String) = data[name] as? JsonArray ?: protocol("QQ 响应列表结构改变")
    private fun protocol(message: String): Nothing = throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = message)
    private fun denied(): Nothing = throw QqApiException(QqErrorKind.NO_PERMISSION, message = "目标不在当前账号有效的创建歌单中，请刷新后重新选择")
}
