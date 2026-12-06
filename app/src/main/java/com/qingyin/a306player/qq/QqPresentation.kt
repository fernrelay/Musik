package com.qingyin.a306player.qq

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Bounded, disposable metadata cache. No audio URLs, account keys or cookies. */
object QqPresentation {
    private const val LIMIT = 2 * 1024 * 1024
    private val lock = Mutex()
    // Deliberately isolated from account API and audio CDN clients. No cookie jar/redirects.
    private val images = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    private fun directory(context: Context) = File(context.cacheDir, "qq-presentation").apply { mkdirs() }
    private fun key(account: Long, kind: String, mid: String) = "$account-$kind-" +
        MessageDigest.getInstance("SHA-256").digest(mid.toByteArray()).joinToString("") { "%02x".format(it) }
    private suspend fun read(context: Context, key: String): ByteArray? = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = File(directory(context), key)
            if (!file.isFile || file.length() > LIMIT || System.currentTimeMillis() - file.lastModified() > 7 * 86400000L) null
            else runCatching { file.readBytes() }.getOrNull()
        }
    }
    private suspend fun save(context: Context, key: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        require(bytes.size <= LIMIT)
        currentCoroutineContext().ensureActive()
        lock.withLock {
            val dir = directory(context)
            val tmp = File(dir, "$key.tmp")
            try {
                tmp.writeBytes(bytes)
                check(tmp.renameTo(File(dir, key)))
            } finally { tmp.delete() }
            val files = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
            var size = files.sumOf { it.length() }
            var count = files.size
            for (file in files) {
                if (size <= 24L * 1024 * 1024 && count <= 200) break
                val length = file.length()
                if (file.delete()) { size -= length; count-- }
            }
        }
    }
    suspend fun clear(context: Context, account: Long) = withContext(Dispatchers.IO) {
        lock.withLock { directory(context).listFiles().orEmpty().filter { it.name.startsWith("$account-") }.forEach { it.delete() } }
    }
    private fun session(context: Context, account: Long): QqCredential =
        QqCredentialVault(context).load()?.takeIf { it.musicId == account }
            ?: throw QqApiException(QqErrorKind.AUTH_EXPIRED, message = "当前歌曲所属账号已退出")

    suspend fun detail(context: Context, account: Long, mid: String): QqSong {
        val credential = session(context, account)
        val key = key(account, "detail", mid)
        read(context, key)?.let { return QqLibraryStore.songFromJson(JSONObject(String(it, Charsets.UTF_8))) }
        val song = QqRuntime.client(context).songDetail(mid, credential)
        check(song.mid == mid) { "Song detail mismatch" }
        session(context, account)
        save(context, key, QqLibraryStore.songJson(song).toString().toByteArray())
        return song
    }
    suspend fun lyrics(context: Context, account: Long, mid: String, songId: Long?): QqLyrics {
        val credential = session(context, account)
        val key = key(account, "lyric", mid)
        read(context, key)?.let { bytes ->
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            return QqLyrics(json.getString("original"), json.optString("translation"))
        }
        val result = QqRuntime.client(context).lyrics(mid, songId, credential)
        session(context, account)
        // Empty responses are not permanently cached as "no lyrics".
        if (result.original.isNotBlank()) save(context, key,
            JSONObject().put("original", result.original).put("translation", result.translation).toString().toByteArray())
        return result
    }
    suspend fun artwork(context: Context, account: Long, albumMid: String, maxEdge: Int = 512): Bitmap? {
        session(context, account)
        val url = QqArtwork.url(albumMid) ?: return null
        return catalogArtwork(context, url, maxEdge)
    }
    private val decoded = object : android.util.LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    fun cachedArtwork(url: String, edge: Int): Bitmap? = decoded.get("$edge:$url")

    suspend fun catalogArtwork(context: Context, url: String, maxEdge: Int): Bitmap? {
        val uri = android.net.Uri.parse(url)
        val host = uri.host.orEmpty().lowercase()
        if (uri.scheme != "https" || !(host == "y.gtimg.cn" || host.endsWith(".y.qq.com") ||
            host.endsWith(".kgimg.com") || host == "y.qq.com" || host.endsWith(".qpic.cn") || host == "qpic.cn")) return null
        cachedArtwork(url, maxEdge)?.let { return it }
        val key = key(0, "cover", url)
        val cached = read(context, key)
        val bytes = cached ?: download(url)
        val bitmap = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 8192 || bounds.outHeight > 8192) return@withContext null
            var sample = 1
            val edge=maxEdge.coerceIn(64,512)
            while (bounds.outWidth / sample > edge || bounds.outHeight / sample > edge) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        if (bitmap != null && cached == null) {
            save(context, key, bytes)
        }
        if(bitmap != null) decoded.put("$maxEdge:$url", bitmap)
        return bitmap
    }
    suspend fun songSuggestions(context: Context, query: String): List<QqSong> {
        val uri = android.net.Uri.parse("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg").buildUpon()
            .appendQueryParameter("key",query).appendQueryParameter("format","json").build()
        val result=JSONObject(String(download(uri.toString()),Charsets.UTF_8))
        check(result.getInt("code")==0)
        val rows=result.getJSONObject("data").getJSONObject("song").getJSONArray("itemlist")
        val songs=buildList {
            for(i in 0 until rows.length()) {
                val row=rows.getJSONObject(i)
                val mid=row.optString("mid")
                if(mid.isNotBlank()) add(QqSong(mid,row.optLong("id").takeIf {it>0},row.getString("name"),
                    row.optString("singer"),"",null))
            }
        }.distinctBy {it.mid}
        return try {QqRuntime.client(context).completeSuggestions(songs)}
        catch(e:CancellationException){throw e} catch(_:Exception){songs}
    }

    private suspend fun download(url: String): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = images.newCall(Request.Builder().url(url).header("Referer", "https://y.qq.com/").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("封面网络请求失败"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        if (!it.isSuccessful) throw IOException("Cover HTTP error")
                        val body = it.body ?: throw IOException("Empty cover")
                        if (body.contentLength() > LIMIT) throw IOException("Cover limit")
                        body.byteStream().use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                if (call.isCanceled()) throw IOException("Cancelled")
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (output.size() + n > LIMIT) throw IOException("Cover limit")
                                output.write(buffer, 0, n)
                            }
                            output.toByteArray()
                        }
                    }
                    if (continuation.isActive) continuation.resume(bytes)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("封面读取失败"))
                }
            }
        })
    }
}
