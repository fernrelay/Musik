package com.qingyin.a306player.kugou

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.qingyin.a306player.diagnostics.PlaybackExtras
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class KugouSong(val hash: String, val title: String, val artist: String, val album: String,
                              val albumId: Long = 0, val audioId: Long = 0) {
    fun mediaItem(cover: Uri?, account: String?): MediaItem {
        val uri = Uri.Builder().scheme("musik-kugou").authority("song").appendPath(hash)
            .apply {
                if (account != null) appendQueryParameter("account", account)
                if (albumId > 0) appendQueryParameter("album", albumId.toString())
                if (audioId > 0) appendQueryParameter("audio", audioId.toString())
            }.build()
        val metadata = MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(cover).setExtras(Bundle().apply { putString(PlaybackExtras.SOURCE_FORMAT, "在线") }).build()
        return MediaItem.Builder().setMediaId("kugou:$hash").setUri(uri)
            .setMediaMetadata(metadata).build()
    }
}

internal data class KugouPage<T>(val rows: List<T>, val more: Boolean)
internal data class KugouLink(val audio: Uri, val cover: Uri?, val at: Long)

/** Public mobile catalogue. Resolve each track at playback time because CDN links expire. */
internal object KugouMusic {
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    private val links = LruCache<String, KugouLink>(32)
    private val hashPattern = Regex("[a-fA-F0-9]{32}")
    private const val SIZE = 30

    fun search(term: String, page: Int): KugouPage<KugouSong> {
        val url = "https://mobiles.kugou.com/api/v3/search/song".toHttpUrl().newBuilder()
            .addQueryParameter("format", "json").addQueryParameter("keyword", term)
            .addQueryParameter("page", page.toString()).addQueryParameter("pagesize", SIZE.toString())
            .addQueryParameter("showtype", "1").build()
        val response = get(url)
        if (response.optInt("status") != 1) throw IOException("酷狗搜索暂时不可用")
        val data = response.getJSONObject("data")
        val rows = data.getJSONArray("info")
        return KugouPage(songs(rows), rows.length() > 0 && page * SIZE < data.optInt("total"))
    }

    fun songs(rows: JSONArray): List<KugouSong> = buildList {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val hash = row.optString("hash").ifBlank { row.optString("file_hash") }
                .ifBlank { row.optJSONObject("audio_info")?.optString("hash").orEmpty() }.lowercase()
            if (!hashPattern.matches(hash)) continue
            val filename = row.optString("filename").ifBlank { row.optString("name") }.ifBlank { row.optString("file_name") }
            val title = row.optString("songname").ifBlank { filename.substringAfter(" - ") }
            if (title.isBlank()) continue
            add(KugouSong(hash, title, row.optString("singername").ifBlank { filename.substringBefore(" - ", "") },
                row.optString("album_name"), row.optLong("album_id"), row.optLong("album_audio_id", row.optLong("audio_id"))))
        }
    }.distinctBy { it.hash }

    suspend fun resolve(context: android.content.Context, hash: String, session: KugouAccount?,
                        albumId: Long, audioId: Long): KugouLink {
        if (!hashPattern.matches(hash)) throw IOException("无效的酷狗曲目标识")
        val now = SystemClock.elapsedRealtime()
        val cacheKey = "${session?.tag ?: "public"}:$hash:$albumId:$audioId"
        links.get(cacheKey)?.takeIf { now - it.at < 60_000 }?.let { return it }
        if (session != null) {
            val response = session.playback(context, hash, albumId, audioId)
            val data = response.optJSONObject("data") ?: response
            val audio = accountAudio(data)
            return KugouLink(audio, https(data.optString("imgUrl").replace("{size}","400")), now)
                .also { links.put(cacheKey, it) }
        }
        val result = get("https://m.kugou.com/app/i/getSongInfo.php".toHttpUrl().newBuilder()
            .addQueryParameter("cmd", "playInfo").addQueryParameter("hash", hash).build())
        val audio = https(result.optString("url"))
        if (result.optInt("status") != 1 || audio == null) {
            throw KugouUnavailable(result.optString("error").take(60).ifBlank { "当前曲目暂不可播放" })
        }
        val cover = https(result.optString("imgUrl").replace("{size}", "400"))
        return KugouLink(audio, cover, now).also { links.put(cacheKey, it) }
    }

    fun forPlayback(context: android.content.Context, uri: Uri): Uri {
        val tag = uri.getQueryParameter("account")
        val session = tag?.let { expected ->
            KugouAccount.read(context)?.takeIf { it.tag == expected } ?: throw KugouUnavailable("请重新登录歌曲所属的账号")
        }
        return kotlinx.coroutines.runBlocking {
            resolve(context, uri.lastPathSegment.orEmpty(), session,
                uri.getQueryParameter("album")?.toLongOrNull() ?: 0L,
                uri.getQueryParameter("audio")?.toLongOrNull() ?: 0L).audio
        }
    }

    fun accountAudio(data: JSONObject): Uri {
        val status = data.optInt("status", 1)
        if (status != 1) throw KugouUnavailable("酷狗未提供该版本的音频（状态 $status）")
        val addresses = buildList {
            for (key in listOf("url", "backup", "backupUrl")) {
                when (val field = data.opt(key)) {
                    is String -> add(field)
                    is JSONArray -> for (i in 0 until field.length()) add(field.optString(i))
                }
            }
        }
        val candidates = addresses.mapNotNull { it.toHttpUrlOrNull() }
            .filter { it.username.isEmpty() && it.password.isEmpty() }
        val uri = candidates.firstOrNull { it.isHttps } ?: candidates.firstOrNull()
            ?: throw KugouUnavailable("酷狗未返回这首录音的音频地址")
        // Some granted CDN links use HTTP. Preserve their path and query, and use TLS.
        return Uri.parse(uri.newBuilder().scheme("https").build().toString())
    }

    private fun https(value: String): Uri? = value.toHttpUrlOrNull()?.takeIf { it.isHttps }?.let { Uri.parse(it.toString()) }

    private fun get(url: HttpUrl): JSONObject = client.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("酷狗请求失败（${it.code}）")
        JSONObject(it.body?.string() ?: throw IOException("酷狗未返回数据"))
    }
}

internal class KugouUnavailable(reason: String) : IOException("酷狗音乐 · $reason")
