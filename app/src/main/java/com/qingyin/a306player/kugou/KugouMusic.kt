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

internal data class KugouSong(val hash: String, val title: String, val artist: String, val album: String) {
    fun mediaItem(cover: Uri?, account: String?): MediaItem {
        val uri = Uri.Builder().scheme("musik-kugou").authority("song").appendPath(hash)
            .apply { if (account != null) appendQueryParameter("account",account) }.build()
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
                row.optString("album_name")))
        }
    }.distinctBy { it.hash }

    fun resolve(hash: String, session: KugouAccount? = null): KugouLink {
        if (!hashPattern.matches(hash)) throw IOException("无效的酷狗曲目标识")
        val now = SystemClock.elapsedRealtime()
        val cacheKey = "${session?.tag ?: "public"}:$hash"
        links.get(cacheKey)?.takeIf { now - it.at < 60_000 }?.let { return it }
        if (session != null) {
            val response = session.get("song/url", "hash" to hash)
            val data = response.optJSONObject("data") ?: response
            val raw = data.optJSONArray("url")?.optString(0) ?: data.optString("url")
            val audio = https(raw) ?: throw KugouUnavailable("当前账号没有可用的播放地址")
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
        return resolve(uri.lastPathSegment.orEmpty(), session).audio
    }

    private fun https(value: String): Uri? = value.toHttpUrlOrNull()?.takeIf { it.isHttps }?.let { Uri.parse(it.toString()) }

    private fun get(url: HttpUrl): JSONObject = client.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("酷狗请求失败（${it.code}）")
        JSONObject(it.body?.string() ?: throw IOException("酷狗未返回数据"))
    }
}

internal class KugouUnavailable(reason: String) : IOException("酷狗音乐 · $reason")
