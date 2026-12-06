package com.qingyin.qqmusic

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/** Native, bounded client for the Android CGI calls used by P0. */
class QqMusicClient(
    private val profile: QqDeviceProfile,
    private val http: QqHttp = OkHttpQqHttp(),
    private val cacheStore: QqDeviceCacheStore = InMemoryQqDeviceCacheStore(),
    private val clock: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val cacheLock = kotlinx.coroutines.sync.Mutex()
    private var cachedDevice: QqDeviceCache? = null

    suspend fun sendSms(phone: PlainPhoneNumber): QqSmsResult {
        val response = cgi(
            module = "music.login.LoginServer",
            method = "SendPhoneAuthCode",
            params = mapOf("tmeAppid" to "qqmusic", "areaCode" to "86", "phoneNo" to phone.digits),
            commExtra = mapOf("tmeLoginMethod" to 3),
            credential = null,
            allowBusinessErrors = true,
        )
        val code = response.int("_code") ?: 0
        val data = response.obj("_data") ?: buildJsonObject {}
        return when (code) {
            0 -> QqSmsResult(QqSmsEvent.SENT)
            20276 -> QqSmsResult(QqSmsEvent.CAPTCHA_REQUIRED, data.string("securityURL")?.let { runCatching { URI(it) }.getOrNull() })
            100001 -> QqSmsResult(QqSmsEvent.RATE_LIMITED)
            else -> throw mapLoginError(code)
        }
    }

    suspend fun loginWithSms(phone: PlainPhoneNumber, code: String): QqCredential {
        require(code.matches(Regex("\\d{4,8}"))) { "验证码格式不正确" }
        val data = cgi(
            module = "music.login.LoginServer",
            method = "Login",
            params = mapOf("phoneNo" to phone.digits, "code" to code, "loginMode" to 1),
            commExtra = mapOf("tmeLoginMethod" to 3, "tmeLoginType" to 0),
            credential = null,
        )
        return parseCredential(data)
    }

    suspend fun getLoginUserInfo(credential: QqCredential): QqUserProfile {
        val data = cgi("music.UserInfo.userInfoServer", "GetLoginUserInfo", emptyMap(), credential)
        val musicId = data.long("musicid") ?: data.long("uin") ?: credential.musicId
        return QqUserProfile(
            musicId,
            data.stringAny("nick", "nickname", "nickName", "name") ?: "已登录账号",
            data.stringAny("headurl", "headUrl", "avatar", "avatarUrl"),
            data.stringAny("vipinfo", "vipInfo", "vip", "musicLevel") ?: "未提供会员摘要",
        )
    }

    suspend fun getCreatedPlaylists(credential: QqCredential): List<QqPlaylist> {
        val data = cgi("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin", mapOf("uin" to credential.musicId.toString()), credential)
        if (data.string("bFinish") in listOf("0", "false"))
            throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 创建歌单返回未完成标记，未覆盖本地副本")
        return parsePlaylistArray(data, QqPlaylist.Kind.CREATED)
    }

    /** Today's actual daily playlist, never the radio/guess-you-like stream. No result caching. */
    suspend fun dailySongs(credential: QqCredential): List<QqSong> {
        requireAccount(credential)
        val day = QqFeatureContracts.shanghaiDay(clock())
        val feed = cgi("music.recommend.RecommendFeed", "get_recommend_feed",
            mapOf("direction" to 0, "page" to 1, "s_num" to 0,
                "v_cache" to emptyList<String>(), "v_uniq" to emptyList<String>()), credential)
        val playlistId = QqFeatureContracts.dailyPlaylistId(feed, day)
        val songs = mutableListOf<QqSong>()
        var expectedTotal: Int? = null
        // Local safety bound, not an asserted upstream limit. Fail rather than return a partial daily list.
        for (page in 1..10) {
            val data = cgi("music.srfDissInfo.DissInfo", "CgiGetDiss",
                mapOf("disstid" to playlistId, "dirid" to 0, "tag" to 1,
                    "song_begin" to (page - 1) * 100, "song_num" to 100,
                    "userinfo" to 1, "orderlist" to 1, "onlysonglist" to 0), credential)
            QqFeatureContracts.checkOptionalStatus(data, "code", "subcode")
            val total = data.long("total_song_num")?.takeIf { it in 0..1000 }?.toInt()
                ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲总数缺失或超出读取上限")
            if (expectedTotal != null && expectedTotal != total)
                throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌单在读取期间发生变化")
            expectedTotal = total
            val rows = data.array("songlist")
                ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲列表缺失")
            val batch = parseSongs(buildJsonObject { put("songs", rows) })
            if (batch.size != rows.size || batch.any { it.mid.isBlank() || (it.songId ?: 0) <= 0 } ||
                rows.size != minOf(100, total - songs.size).coerceAtLeast(0))
                throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲列表不完整")
            songs.addAll(batch)
            if (songs.distinctBy { it.mid }.size != songs.size)
                throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲分页重复")
            if (songs.size == total) {
                if (data["hasmore"] != null && QqFeatureContracts.flag(data, "hasmore"))
                    throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲分页状态不一致")
                if (QqFeatureContracts.shanghaiDay(clock()) != day)
                    throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推已跨日，请重新获取")
                return songs.toList()
            }
            if (data["hasmore"] != null && !QqFeatureContracts.flag(data, "hasmore"))
                throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推歌曲分页提前结束")
        }
        throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 日推超出读取上限")
    }

    /** Playlist square, 25 items per request, one-based pages (local bound: 1..100). */
    suspend fun discoverPlaylists(credential: QqCredential, page: Int = 1): List<QqPlaylist> {
        requireAccount(credential)
        require(page in 1..100) { "歌单广场页码必须在 1..100 之间" }
        val data = cgi("music.playlist.PlaylistSquare", "GetRecommendFeed",
            mapOf("From" to (page - 1) * 25, "Size" to 25), credential)
        return QqFeatureContracts.discoverPlaylists(data)
    }

    suspend fun addSongsToPlaylist(credential: QqCredential, playlist: QqPlaylist, songs: List<QqSong>) =
        editPlaylistSongs(credential, playlist, songs, add = true, liked = false)

    suspend fun removeSongsFromPlaylist(credential: QqCredential, playlist: QqPlaylist, songs: List<QqSong>) =
        editPlaylistSongs(credential, playlist, songs, add = false, liked = false)

    suspend fun editLikedSongs(credential: QqCredential, songs: List<QqSong>, add: Boolean) =
        editPlaylistSongs(credential, QqPlaylist(201, "我喜欢", "", 0, QqPlaylist.Kind.LIKED, 201), songs, add, liked = true)

    private suspend fun verifyOwner(credential: QqCredential, playlist: QqPlaylist) {
        val created = cgi("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin",
            mapOf("uin" to credential.musicId.toString()), credential)
        QqFeatureContracts.requireOwnedCreatedPlaylist(created, credential, playlist)
    }

    private suspend fun editPlaylistSongs(credential: QqCredential, playlist: QqPlaylist, songs: List<QqSong>, add: Boolean, liked: Boolean) {
        requireAccount(credential)
        require(liked || (playlist.kind == QqPlaylist.Kind.CREATED && playlist.id > 0 &&
            playlist.dirId > 0 && playlist.dirId != 201)) { "只能修改当前账号的自建歌单" }
        require(songs.size in 1..100) { "每次请选择 1..100 首歌曲" }
        val songInfo = songs.map { song ->
            val id = requireNotNull(song.songId?.takeIf { it > 0 }) { "缺少 QQ 音乐歌曲 ID" }
            require(song.songType >= 0)
            id to QqFeatureContracts.writeSongType(song.songType)
        }.distinct()
        if (!liked) verifyOwner(credential, playlist)
        val params = buildMap<String, Any> {
            put("dirId", playlist.dirId)
            if (!liked) {
                put("tid", playlist.id)
                put("bFmtUtf8", JsonPrimitive(true))
            }
            put("v_songInfo", songInfo.map { (id, type) -> buildJsonObject { put("songId", id); put("songType", type) } })
        }
        checkPlaylistWrite(cgi("music.musicasset.PlaylistDetailWrite", if (add) "AddSonglist" else "DelSonglist", params, credential))
    }

    suspend fun createPlaylist(credential: QqCredential, name: String): QqPlaylist {
        requireAccount(credential)
        require(name.isNotBlank())
        val data = cgi("music.musicasset.PlaylistBaseWrite", "AddPlaylist", mapOf("dirName" to name), credential)
        checkPlaylistWrite(data)
        val result = data.obj("result")
        val tid = result?.long("tid")
        val dir = result?.int("dirId")
        if (tid == null || tid <= 0 || dir == null || dir <= 0 || dir == 201)
            throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 未返回新歌单的标识")
        return QqPlaylist(tid, result.string("dirName") ?: name, credential.musicId.toString(), 0, QqPlaylist.Kind.CREATED, dir)
    }

    suspend fun deletePlaylist(credential: QqCredential, playlist: QqPlaylist) {
        requireAccount(credential)
        require(playlist.kind == QqPlaylist.Kind.CREATED && playlist.dirId > 0 && playlist.dirId != 201)
        verifyOwner(credential, playlist)
        checkPlaylistWrite(cgi("music.musicasset.PlaylistBaseWrite", "DelPlaylist", mapOf("dirId" to playlist.dirId), credential))
    }

    private fun checkPlaylistWrite(data: JsonObject) {
        val code = data.long("retCode") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 歌单响应缺少 retCode")
        if (code != 0L) throw QqApiException(QqErrorKind.SERVER, code.toInt(), "QQ 歌单修改失败 ($code)")
    }

    private fun requireAccount(credential: QqCredential) {
        if (credential.musicId <= 0 || credential.musicKey.isBlank())
            throw QqApiException(QqErrorKind.AUTH_EXPIRED, message = "请先登录 QQ 音乐")
    }

    suspend fun getFavoritePlaylists(credential: QqCredential, page: Int = 1, size: Int = 50): List<QqPlaylist> {
        return getFavoritePage(credential, page, size).items
    }

    suspend fun getFavoritePage(credential: QqCredential, page: Int = 1, size: Int = 50): QqPlaylistCollectionPage {
        require(page >= 1 && size in 1..100)
        val data = cgi("music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo", mapOf("uin" to credential.encryptUin, "offset" to (page - 1) * size, "size" to size), credential)
        val items = parsePlaylistArray(data, QqPlaylist.Kind.FAVORITE)
        val total = data.int("total")
        return QqPlaylistCollectionPage(items, total,
            data.string("hasmore") in listOf("1", "true") || (total != null && page * size < total) ||
                (total == null && data["hasmore"] == null && items.size == size))
    }

    suspend fun getLikedSongs(credential: QqCredential, page: Int = 1, size: Int = 50): QqPlaylistPage {
        require(page >= 1 && size in 1..100)
        val data = cgi(
            "music.srfDissInfo.DissInfo", "CgiGetDiss",
            mapOf("disstid" to 0, "dirid" to 201, "tag" to 1, "song_begin" to (page - 1) * size, "song_num" to size, "userinfo" to 1, "orderlist" to 1, "enc_host_uin" to credential.encryptUin),
            credential,
        )
        val songs = parseSongs(data)
        val total = data.int("total_song_num") ?: data.int("total") ?: songs.size
        return QqPlaylistPage(QqPlaylist(201, "我喜欢", "当前账号", total, QqPlaylist.Kind.LIKED), total, (data.int("hasmore") ?: 0) != 0 || page * size < total, songs)
    }

    suspend fun getPlaylistTracks(credential: QqCredential, playlistId: Long, page: Int = 1, size: Int = 50): QqPlaylistPage {
        require(page >= 1 && size in 1..100)
        val data = cgi(
            "music.srfDissInfo.DissInfo", "CgiGetDiss",
            mapOf("disstid" to playlistId, "dirid" to 0, "tag" to 1, "song_begin" to (page - 1) * size, "song_num" to size, "userinfo" to 1, "orderlist" to 1, "onlysonglist" to 0),
            credential,
        )
        val songs = parseSongs(data)
        val total = data.int("total_song_num") ?: data.int("total") ?: songs.size
        val name = data.stringAny("dirname", "dissname", "name") ?: "歌单"
        return QqPlaylistPage(QqPlaylist(playlistId, name, "", total, QqPlaylist.Kind.CREATED), total, (data.int("hasmore") ?: 0) != 0 || page * size < total, songs)
    }

    suspend fun resolveStream(credential: QqCredential, song: QqSong, requestedType: QqFileType): QqStreamSource {
        val fileName = "${requestedType.prefix}${song.mediaMid.ifBlank { song.mid + song.mid }}${requestedType.extension}"
        val guid = UUID.randomUUID().toString().replace("-", "")
        val uin = credential.stringMusicId.ifBlank { credential.musicId.toString() }
        val data = cgi(
            "music.vkey.GetVkey", "UrlGetVkey",
            mapOf("uin" to uin, "filename" to listOf(fileName), "guid" to guid, "songmid" to listOf(song.mid), "songtype" to listOf(song.songType), "ctx" to 0),
            credential,
        )
        fun resultCode(value: JsonElement?): Int = (value as? JsonPrimitive)?.longOrNull
            ?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
            ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 播放授权响应缺少有效状态")
        // Do not let a missing URL hide a nonzero response-level or per-file error.
        val overallResult = if (data.containsKey("result")) resultCode(data["result"]) else null
        if (overallResult != null && overallResult != 0) throw mapPlaybackError(overallResult)
        val item = data.array("midurlinfo")?.firstOrNull()?.obj()
            ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 播放授权响应缺少文件结果")
        val result = if (item.containsKey("result")) resultCode(item["result"]) else overallResult
            ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 播放授权响应缺少文件状态")
        if (result != 0) throw mapPlaybackError(result)
        val rawUrl = item["purl"]
        val purl = when {
            rawUrl == null || rawUrl == JsonNull -> ""
            rawUrl is JsonPrimitive && rawUrl.isString -> rawUrl.content
            else -> throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 音频地址格式无效")
        }
        // Keep the existing caller's NO_PERMISSION fallback category, but do not infer VIP/auth
        // expiry from a successful VKey response with no URL. Only this requested quality is unavailable.
        if (purl.isBlank()) throw QqApiException(QqErrorKind.NO_PERMISSION, result,
            "该歌曲当前音质不可用：未返回音频地址，请尝试其他音质")
        val vkey = item.string("vkey").orEmpty()
        val dispatch = if (purl.startsWith("https://") || purl.startsWith("http://")) null else
            cgi("music.audioCdnDispatch.cdnDispatch", "GetCdnDispatch", mapOf("guid" to guid, "uid" to "0", "use_new_domain" to 1, "use_ipv6" to 1), credential)
        val baseUrl = if (purl.startsWith("http://") || purl.startsWith("https://")) purl else {
            val host = QqStreamUrl.cdnRoot(dispatch?.array("sip")?.mapNotNull { it.string() }.orEmpty())
            "$host/${purl.trimStart('/')}"
        }
        val url = QqStreamUrl.authorized(baseUrl, vkey, guid, uin)
        val actualName = item.string("filename")?.ifBlank { fileName } ?: fileName
        val actualFormat = actualName.substringAfterLast('.', requestedType.extension.removePrefix(".")).uppercase(Locale.ROOT)
        return QqStreamSource(song.mid, requestedType, actualFormat, actualName, url, result, clock() + (data.long("expiration") ?: 0L))
    }

    suspend fun searchSongs(query: String, page: Int = 1, credential: QqCredential? = null): QqSearchPage {
        require(query.trim().length in 1..100 && page in 1..100)
        val data = cgi("music.search.SearchCgiService", "DoSearchForQQMusicMobile",
            mapOf("searchid" to (Random.nextLong(1, 21) * 18014398509481984L +
                Random.nextLong(0, 4194305) * 4294967296L + clock() * 1000L % 86400000L).toString(),
                "search_type" to 0, "query" to query.trim(), "page_num" to page, "num_per_page" to 20,
                "highlight" to false, "grp" to true, "selectors" to buildJsonObject {}, "vec_selectors" to emptyList<Any>()), credential)
        val list = data.obj("body")?.array("item_song") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "搜索列表缺失")
        val songs = parseSongs(buildJsonObject { put("songs", list) }).distinctBy { it.mid }
        val meta = data.obj("meta")
        val total = meta?.int("sum")
        return QqSearchPage(songs, page, page < 100 && list.isNotEmpty() &&
            (meta?.int("nextpage")?.let { it != -1 } ?: total?.let { page * 20 < it } ?: (list.size == 20)))
    }

    private suspend fun publicCatalogRequest(request: JsonObject): JsonObject {
        val response = http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", request, mapOf("Referer" to "https://y.qq.com/"))
        check(response.statusCode in 200..299) { "QQ 音乐目录连接失败" }
        return Json.parseToJsonElement(response.body).jsonObject
    }

    private fun requestBlock(module: String, method: String, params: Map<String, Any?>) = buildJsonObject {
        put("module", module); put("method", method); put("param", params.toJsonObject())
    }

    private fun JsonObject.result(name: String): JsonObject {
        val block = obj(name)
        check(block?.int("code") == 0) { "QQ 音乐暂未返回目录" }
        return requireNotNull(block?.obj("data"))
    }

    suspend fun searchCatalog(query: String, page: Int = 1): List<CatalogHit> {
        require(query.trim().length in 1..100 && page in 1..100)
        val response = publicCatalogRequest(buildJsonObject {
            CatalogType.values().forEach { type ->
                put(type.name, requestBlock("music.search.SearchCgiService", "DoSearchForQQMusicMobile",
                    mapOf("search_type" to type.code, "query" to query.trim(), "page_num" to page,
                        "num_per_page" to 20, "highlight" to false)))
            }
        })
        fun String.clean() = replace("<em>", "", true).replace("</em>", "", true)
            .replace("&amp;", "&").replace("&quot;", "\"").trim()
        return CatalogType.values().flatMap { type ->
            response.result(type.name).obj("body")?.array(type.field).orEmpty().mapNotNull { item ->
                val row = item.obj() ?: return@mapNotNull null
                val id = row.stringAny("singerMID", "albummid", "dissid") ?: return@mapNotNull null
                val title = row.stringAny("singerName", "name", "dissname")?.clean() ?: return@mapNotNull null
                CatalogHit(type, id, title, row.stringAny("singer", "nickname").orEmpty().clean(),
                    row.stringAny("singerPic", "pic", "logo").orEmpty().replaceFirst("http://", "https://"),
                    row.string("publish_date").orEmpty(), row.intAny("songNum", "song_num", "songnum") ?: 0)
            }
        }
    }

    suspend fun completeSuggestions(songs: List<QqSong>): List<QqSong> {
        if(songs.isEmpty()) return songs
        val request=buildJsonObject {
            songs.take(6).forEachIndexed {index,song->
                put("track$index",requestBlock("music.pf_song_detail_svr","get_song_detail_yqq",mapOf("song_mid" to song.mid)))
            }
        }
        val result=publicCatalogRequest(request)
        return songs.mapIndexed {index,song->
            val track=result.obj("track$index")?.takeIf {it.int("code")==0}?.obj("data")?.obj("track_info")
            if(track==null || track.string("mid")!=song.mid) song
            else parseSongs(buildJsonObject {put("songs",buildJsonArray {add(track)})}).firstOrNull() ?: song
        }
    }

    suspend fun catalogTracks(hit: CatalogHit, page: Int): QqSearchPage {
        require(page >= 1)
        val size = 50
        val start = (page - 1) * size
        val block = when (hit.type) {
            CatalogType.ALBUM -> requestBlock("music.musichallAlbum.AlbumSongList", "GetAlbumSongList",
                mapOf("albumMid" to hit.id, "begin" to start, "num" to size))
            CatalogType.ARTIST -> requestBlock("musichall.song_list_server", "GetSingerSongList",
                mapOf("singerMid" to hit.id, "begin" to start, "num" to size, "order" to 1))
            CatalogType.PLAYLIST -> requestBlock("music.srfDissInfo.DissInfo", "CgiGetDiss",
                mapOf("disstid" to hit.id.toLong(), "dirid" to 0, "tag" to 1, "song_begin" to start,
                    "song_num" to size, "userinfo" to 1, "orderlist" to 1, "onlysonglist" to 0))
        }
        val data = publicCatalogRequest(buildJsonObject { put("req", block) }).result("req")
        val songs = if (hit.type == CatalogType.PLAYLIST) parseSongs(data) else {
            val rows = requireNotNull(data.array("songList"))
            parseSongs(buildJsonObject { put("songs", buildJsonArray { rows.forEach { row ->
                row.obj()?.obj("songInfo")?.let { add(it) }
            } }) })
        }
        val total = data.intAny("totalNum", "total_song_num") ?: hit.count
        return QqSearchPage(songs, page, songs.isNotEmpty() && (if(total > 0) start + size < total else songs.size == size))
    }

    suspend fun songDetail(mid: String, credential: QqCredential): QqSong {
        val data = cgi("music.pf_song_detail_svr", "get_song_detail_yqq", mapOf("song_mid" to mid), credential, mapOf("ct" to 24, "cv" to 0))
        val track = data.obj("track_info") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "歌曲详情缺失")
        return parseSongs(buildJsonObject { put("songs", JsonArray(listOf(track))) }).single()
    }

    suspend fun lyrics(mid: String, songId: Long?, credential: QqCredential): QqLyrics {
        val params = mutableMapOf<String, Any?>("songMID" to mid)
        if (songId != null && songId > 0) params["songID"] = songId
        // Web protocol returns plain/base64 LRC; do not request encrypted QRC.
        val data = cgi("music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", params, credential, mapOf("ct" to 24, "cv" to 0))
        val raw = data.string("lyric") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "歌词响应字段缺失")
        return QqLyrics(decodeLyric(raw), decodeLyric(data.string("trans").orEmpty()))
    }

    private suspend fun cgi(module: String, method: String, params: Map<String, Any?>, credential: QqCredential?, commExtra: Map<String, Any?> = emptyMap(), allowBusinessErrors: Boolean = false): JsonObject {
        val identity = ensureDeviceIdentity()
        val payload = buildJsonObject {
            put("comm", buildComm(identity, credential, commExtra))
            put("req_0", buildJsonObject { put("module", module); put("method", method); put("param", params.toJsonObject()) })
        }
        val response = http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload, mapOf("User-Agent" to userAgent()))
        val root = runCatching { Json.parseToJsonElement(response.body).jsonObject }.getOrElse { throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 响应不是 JSON") }
        if ((root.int("code") ?: 0) != 0) throw mapLoginError(root.int("code") ?: -1)
        val item = root.obj("req_0") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 响应缺少 req_0")
        val code = item.int("code") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 响应缺少业务状态")
        if (code != 0) {
            if (allowBusinessErrors) return buildJsonObject { put("_code", code); put("_data", item.obj("data") ?: buildJsonObject {}) }
            throw mapLoginError(code)
        }
        return item.obj("data") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 响应缺少数据")
    }

    private suspend fun ensureDeviceIdentity(): QqDeviceCache {
        val now = clock()
        return cacheLock.withLock {
            val existing = cachedDevice ?: cacheStore.load()
            if (existing != null && now - existing.savedAtEpochSeconds < 86_400L && !existing.qimei36.isNullOrBlank() && !existing.sessionSid.isNullOrBlank()) return@withLock existing.also { cachedDevice = it }
            val qimei = if (existing?.qimei36.isNullOrBlank()) requestQimei() else Pair(existing!!.qimei.orEmpty(), existing.qimei36.orEmpty())
            val session = requestAndroidSession(qimei.second, existing?.sessionUid)
            val result = QqDeviceCache(qimei.first, qimei.second, session.first, session.second, now)
            cachedDevice = result
            cacheStore.save(result)
            result
        }
    }

    private suspend fun requestQimei(): Pair<String, String> {
        val cryptKey = randomHex(16)
        val nonce = randomHex(16)
        val timestamp = clock()
        val key = base64(rsaEncrypt(cryptKey.toByteArray(StandardCharsets.UTF_8)))
        val params = base64(aesEncrypt(cryptKey.toByteArray(StandardCharsets.UTF_8), qimeiPayload().toByteArray(StandardCharsets.UTF_8), cryptKey.toByteArray(StandardCharsets.UTF_8)))
        val extra = "{\"appKey\":\"0AND0HD6FE4HY80F\"}"
        val requestSign = md5(key, params, "${timestamp}000", nonce, "ZdJqM15EeO2zWc08", extra)
        val body = buildJsonObject {
            put("app", 0); put("os", 1)
            put("qimeiParams", buildJsonObject { put("key", key); put("params", params); put("time", timestamp.toString()); put("nonce", nonce); put("sign", requestSign); put("extra", extra) })
        }
        val response = http.postJson("https://api.tencentmusic.com/tme/trpc/proxy", body, mapOf("Host" to "api.tencentmusic.com", "method" to "GetQimei", "service" to "trpc.tme_datasvr.qimeiproxy.QimeiProxy", "appid" to "qimei_qq_android", "sign" to md5("qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH", timestamp.toString()), "user-agent" to "QQMusic", "timestamp" to timestamp.toString()))
        val root = Json.parseToJsonElement(response.body).jsonObject
        val nested = root.string("data")?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val data = nested?.obj("data") ?: root.obj("data")?.obj("data") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QIMEI 响应缺少设备标识")
        return (data.string("q16") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QIMEI 响应缺少 q16")) to (data.string("q36") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QIMEI 响应缺少 q36"))
    }

    private suspend fun requestAndroidSession(qimei36: String, previousUid: String?): Pair<String, String> {
        val cache = QqDeviceCache(qimei36 = qimei36)
        val body = buildJsonObject {
            put("comm", buildComm(cache, null, emptyMap()))
            put("req_0", buildJsonObject {
                put("module", "music.getSession.session"); put("method", "GetSession")
                put("param", buildJsonObject { put("uid", previousUid ?: ""); put("vkey", 0); put("caller", if (previousUid.isNullOrBlank()) 2 else 1) })
            })
        }
        val response = http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", body, mapOf("User-Agent" to userAgent()))
        val session = Json.parseToJsonElement(response.body).jsonObject.obj("req_0")?.obj("data")?.obj("session") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "Android 会话响应缺少 session")
        return (session.string("uid") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "Android 会话缺少 uid")) to (session.string("sid") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "Android 会话缺少 sid"))
    }

    private fun buildComm(identity: QqDeviceCache, credential: QqCredential?, extra: Map<String, Any?>): JsonObject = buildJsonObject {
        put("ct", 11); put("cv", 14090008); put("v", 14090008); put("chid", "10003505")
        credential?.let { if (it.musicId != 0L) put("qq", it.musicId.toString()); if (it.musicKey.isNotBlank()) put("authst", it.musicKey); if (it.loginType != 0) put("tmeLoginType", it.loginType) }
        put("tmeAppID", "qqmusic"); put("QIMEI36", identity.qimei36.orEmpty()); put("OpenUDID", profile.openUdid); put("udid", profile.openUdid); identity.sessionUid?.let { put("uid", it) }; put("OpenUDID2", profile.openUdid2); identity.sessionSid?.let { put("sid", it) }; put("aid", profile.androidId); put("os_ver", profile.release); put("phonetype", profile.model)
        for ((key, value) in extra) put(key, value.toJsonElement())
    }

    private fun userAgent(): String = "QQMusic 14090008(android ${profile.release})"

    private fun qimeiPayload(): String {
        val reserved = buildJsonObject {
            put("harmony", "0"); put("clone", "0"); put("containe", ""); put("oz", base64(aesEncrypt("lvcwmSYVr2Axv1gn".toByteArray(), profile.androidId.toByteArray(), "Zs0ntDqG2jyhKN0c".toByteArray()))); put("oo", base64(aesEncrypt("lvcwmSYVr2Axv1gn".toByteArray(), profile.model.toByteArray(), "Zs0ntDqG2jyhKN0c".toByteArray()))); put("kelong", "0"); put("ip", "192.168.${md5(profile.androidId).take(2).toInt(16)}.${(md5(profile.androidId).substring(2, 4).toInt(16) % 253) + 2}"); put("uptimes", DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(clock()))); put("multiUser", "0"); put("bod", profile.board); put("brd", profile.brand); put("dv", profile.device); put("firstLevel", profile.firstApiLevel.toString()); put("manufact", profile.manufacturer); put("name", profile.product); put("host", profile.host); put("kernel", profile.procVersion); put("pre", "0"); put("av", "14.9.0.8"); put("ch", "")
        }
        return buildJsonObject {
            put("androidId", profile.androidId); put("platformId", 1); put("appKey", "0AND0HD6FE4HY80F"); put("appVersion", "14.9.0.8"); put("beaconIdSrc", randomBeaconId()); put("brand", profile.brand); put("channelId", "10003505"); put("cid", ""); put("imei", ""); put("imsi", ""); put("mac", ""); put("model", profile.model); put("networkType", "wifi"); put("oaid", ""); put("osVersion", "Android ${profile.release},level ${profile.sdk}"); put("qimei", ""); put("qimei36", ""); put("sdkVersion", "1.2.13.6"); put("targetSdkVersion", "30"); put("audit", ""); put("userId", "{}"); put("packageId", "com.tencent.qqmusic"); put("deviceType", "Phone"); put("sdkName", ""); put("reserved", reserved.toString())
        }.toString()
    }

    private fun parseCredential(data: JsonObject): QqCredential {
        fun str(name: String) = data.string(name).orEmpty()
        val musicId = data.long("musicid") ?: data.long("musicId") ?: data.long("uin") ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "登录响应缺少账号 ID")
        val musicKey = str("musickey")
        if (musicKey.isBlank()) throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "登录响应缺少会话密钥")
        return QqCredential(musicId, str("str_musicid").ifBlank { musicId.toString() }, musicKey, str("encryptUin"), data.int("loginType") ?: 0, str("openid"), str("access_token"), str("refresh_token"), str("refresh_key"), str("unionid"), data.long("expired_in") ?: data.long("expiredAt") ?: 0L, data.long("keyExpiresIn") ?: 0L, data.long("musickeyCreateTime") ?: 0L)
    }

    private fun parsePlaylistArray(data: JsonObject, kind: QqPlaylist.Kind): List<QqPlaylist> {
        // The fixed upstream contract uses v_playlist for created lists and
        // v_list for favourite external lists. Keep the older aliases for
        // compatible responses, but do not silently drop the real fields.
        val array = listOf("v_playlist", "v_list", "vecPlaylist", "playlist", "playlists", "disslist", "dirlist").asSequence().mapNotNull { data.array(it) }.firstOrNull()
            ?: if (data.int("total") == 0) return emptyList() else throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 歌单列表字段缺失")
        return array.mapNotNull { element ->
            val obj = element.obj() ?: return@mapNotNull null
            val dirId = obj.intAny("dirid", "dirId") ?: 0
            val id = obj.longAny("tid", "dissid", "disstid", "id")?.takeIf { it > 0 }
                ?: if (dirId == 201) 201L else return@mapNotNull null
            QqPlaylist(id, obj.stringAny("dirname", "dirName", "dissname", "dissName", "name", "title") ?: "未命名歌单", obj.stringAny("creator", "nick", "nickname", "uin") ?: "", obj.intAny("songnum", "songNum", "song_count", "total") ?: 0, if (dirId == 201) QqPlaylist.Kind.LIKED else kind, dirId)
        }
    }

    private fun parseSongs(data: JsonObject): List<QqSong> {
        val array = listOf("songlist", "song", "songs", "vecSong").asSequence().mapNotNull { data.array(it) }.firstOrNull()
            ?: throw QqApiException(QqErrorKind.PROTOCOL_CHANGED, message = "QQ 歌曲列表字段缺失")
        return array.mapNotNull { element ->
            val obj = element.obj() ?: return@mapNotNull null
            val mid = obj.stringAny("songmid", "songMid", "mid") ?: return@mapNotNull null
            val singers = obj.array("singer")?.mapNotNull { it.obj()?.stringAny("name", "title") ?: it.string() }?.filter { it.isNotBlank() }?.joinToString(" / ") ?: obj.stringAny("singername", "singerName", "artist") ?: "未知艺术家"
            QqSong(mid, obj.longAny("songid", "songId", "id"), obj.stringAny("songname", "songName", "name", "title") ?: "未命名歌曲", singers, obj.obj("album")?.stringAny("name", "title") ?: obj.stringAny("albumname", "albumName", "album") ?: "", (obj.longAny("interval", "duration") ?: 0L) * 1000L, obj.intAny("type", "songtype", "songType") ?: 0, obj.obj("file")?.string("media_mid") ?: obj.stringAny("strMediaMid", "media_mid") ?: "", obj.obj("album")?.string("mid") ?: obj.stringAny("albummid", "albumMid") ?: "")
        }
    }

    private fun mapLoginError(code: Int): QqApiException = when (code) {
        20271 -> QqApiException(QqErrorKind.INVALID_CODE, code, "验证码错误或已过期")
        20272, 20274, 20277, 20278, 20450 -> QqApiException(QqErrorKind.ACCOUNT_RESTRICTED, code, "账号绑定或账号状态受限")
        20279 -> QqApiException(QqErrorKind.DEVICE_LIMIT, code, "登录设备数量受限")
        104604, 100001 -> QqApiException(QqErrorKind.RATE_LIMITED, code, "操作过于频繁，请稍后再试")
        1000, 104400, 104401 -> QqApiException(QqErrorKind.AUTH_EXPIRED, code, "登录状态已过期")
        20276 -> QqApiException(QqErrorKind.CAPTCHA_REQUIRED, code, "需要在设备页面完成人机验证")
        else -> QqApiException(QqErrorKind.SERVER, code, "QQ 服务返回业务错误 ($code)")
    }

    private fun mapPlaybackError(code: Int): QqApiException = when (code) {
        104003, 104013 -> QqApiException(QqErrorKind.NO_PERMISSION, code, "当前账号或设备没有该音质的整首播放权限")
        // Upstream documents 104004 as VKey retrieval failure, not proof of a missing quality:
        // https://github.com/L-1124/QQMusicApi/blob/c046788dd1f11daacc74da487cbbf1bcd8ac6f33/qqmusic_api/models/song.py#L31-L32
        104004 -> QqApiException(QqErrorKind.SERVER, code, "QQ 未返回可用播放授权")
        else -> QqApiException(QqErrorKind.SERVER, code, "QQ 播放授权失败 ($code)")
    }
}

interface QqHttp {
    suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse
}

data class QqHttpResponse(val statusCode: Int, val body: String)

class OkHttpQqHttp(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build(),
) : QqHttp {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val playlistWriteClient = client.newBuilder().retryOnConnectionFailure(false).build()
    override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).post(body.toString().toRequestBody(jsonType)).apply { headers.forEach { (key, value) -> header(key, value) } }.build()
        val cgiRequest = body.obj("req_0")
        val isPlaylistWrite = cgiRequest?.string("module") in setOf("music.musicasset.PlaylistDetailWrite", "music.musicasset.PlaylistBaseWrite")
        val call = (if (isPlaylistWrite) playlistWriteClient else client).newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isActive) return
                continuation.resumeWithException(QqApiException(if (e is java.net.SocketTimeoutException) QqErrorKind.TIMEOUT else QqErrorKind.NETWORK, message = "QQ 网络请求失败"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!continuation.isActive) return
                        if (it.code !in 200..299) throw IOException("HTTP_${it.code}")
                        val body = it.body ?: throw IOException("EMPTY_BODY")
                        val bytes = java.io.ByteArrayOutputStream()
                        body.byteStream().use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (bytes.size() + count > 4 * 1024 * 1024) throw IOException("BODY_LIMIT")
                                bytes.write(buffer, 0, count)
                            }
                        }
                        if (continuation.isActive) continuation.resume(QqHttpResponse(it.code, bytes.toString("UTF-8")))
                    }
                } catch (e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(QqApiException(QqErrorKind.NETWORK, message = "QQ 响应读取失败"))
                }
            }
        })
    }
}

private val JSON = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
private fun Any?.toJsonElement(): JsonElement = when (this) { null -> JsonNull; is JsonElement -> this; is Boolean -> JsonPrimitive(if (this) 1 else 0); is Number -> JsonPrimitive(this); is String -> JsonPrimitive(this); is List<*> -> buildJsonArray { this@toJsonElement.forEach { add(it.toJsonElement()) } }; else -> JsonPrimitive(toString()) }
private fun Map<String, Any?>.toJsonObject(): JsonObject = buildJsonObject { forEach { (key, value) -> put(key, value.toJsonElement()) } }
private fun JsonElement.obj(): JsonObject? = this as? JsonObject
private fun JsonObject.obj(key: String): JsonObject? = this[key]?.obj()
private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.stringAny(vararg keys: String): String? = keys.asSequence().mapNotNull(::string).firstOrNull { it.isNotBlank() }
private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull ?: string(key)?.toLongOrNull()
private fun JsonObject.longAny(vararg keys: String): Long? = keys.asSequence().mapNotNull(::long).firstOrNull()
private fun JsonObject.int(key: String): Int? = long(key)?.toInt()
private fun JsonObject.intAny(vararg keys: String): Int? = keys.asSequence().mapNotNull(::int).firstOrNull()
private fun JsonElement.string(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun randomHex(length: Int): String = buildString { repeat(length) { append("0123456789abcdef"[Random.nextInt(16)]) } }
private fun randomBeaconId(): String = buildString { val month = DateTimeFormatter.ofPattern("yyyy-MM-").withZone(ZoneOffset.UTC).format(Instant.now()) + "01"; val second = Random.nextInt(100_000_000, 1_000_000_000); for (i in 1..40) { when { i in setOf(1, 2, 13, 14, 17, 18, 21, 22, 25, 26, 29, 30, 33, 34, 37, 38) -> append("k$i:$month.$second"); i == 3 -> append("k3:0000000000000000"); i == 4 -> append("k4:${randomHex(16)}"); else -> append("k$i:${Random.nextInt(0, 10000)}") }; append(';') } }
private fun md5(vararg values: String): String { val digest = MessageDigest.getInstance("MD5"); values.forEach { digest.update(it.toByteArray(StandardCharsets.UTF_8)) }; return digest.digest().joinToString("") { "%02x".format(it) } }
private fun base64(value: ByteArray): String = Base64.getEncoder().encodeToString(value)
private fun appendQuery(url: String, values: Map<String, String>): String {
    val separator = if (url.contains("?")) "&" else "?"
    val encoded = values.entries.joinToString("&") { (key, value) ->
        "${URLEncoder.encode(key, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(value, StandardCharsets.UTF_8.name())}"
    }
    return url + separator + encoded
}
private fun aesEncrypt(key: ByteArray, content: ByteArray, iv: ByteArray = key): ByteArray { val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding"); cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)); return cipher.doFinal(content) }
private fun rsaEncrypt(content: ByteArray): ByteArray { val keyBytes = Base64.getDecoder().decode("MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDEIxgwoutfwoJxcGQeedgP7FG9qaIuS0qzfR8gWkrkTZKM2iWHn2ajQpBRZjMSoSf6+KJGvar2ORhBfpDXyVtZCKpqLQ+FLkpncClKVIrBwv6PHyUvuCb0rIarmgDnzkfQAqVufEtR64iazGDKatvJ9y6B9NMbHddGSAUmRTCrHQIDAQAB"); val key: PublicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes)); return Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.ENCRYPT_MODE, key); doFinal(content) } }
