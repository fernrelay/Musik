package com.qingyin.a306player.qq

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.*
import com.qingyin.qqmusic.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Session policy set from the QQ screen; read by the loader thread. */
internal object QqPlaybackPolicy {
    @Volatile var losslessOnly: Boolean = false
}

/** Resolve in the service's loader thread at open/seek time, not in an Activity.
 * Only short-lived playback tickets reach this cookie-free CDN client.
 *
 * A failed lossless request falls back one tier at a time unless "lossless only" is set.
 * Successful tickets are cached until shortly before their expiry so seeks do not issue
 * a new GetVkey request for every position change. */
@UnstableApi
internal class QqDataSource(private val context: Context) : DataSource {
    private val delegate = DefaultHttpDataSource.Factory().setUserAgent("QQMusic")
        .setDefaultRequestProperties(mapOf("Referer" to "https://y.qq.com/"))
        .setConnectTimeoutMs(15000).setReadTimeoutMs(20000).createDataSource()
    private var original: Uri? = null

    override fun addTransferListener(listener: TransferListener) = delegate.addTransferListener(listener)
    override fun getUri(): Uri? = original
    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun open(dataSpec: DataSpec): Long {
        original = dataSpec.uri
        val uri = dataSpec.uri
        val account = uri.host?.toLongOrNull() ?: throw IOException("QQ_ACCOUNT_INVALID")
        val credential = QqCredentialVault(context).load()?.takeIf { it.musicId == account }
            ?: throw IOException("QQ_AUTH_EXPIRED")
        val song = QqSong(uri.lastPathSegment ?: throw IOException("QQ_SONG_INVALID"), null, "", "", "", null,
            uri.getQueryParameter("type")?.toIntOrNull() ?: 0, uri.getQueryParameter("media").orEmpty())
        val requested = runCatching { QqFileType.valueOf(uri.getQueryParameter("quality").orEmpty()) }
            .getOrElse { throw IOException("QQ_QUALITY_INVALID") }
        val losslessOnly = QqPlaybackPreferences.losslessOnly(context)
        val key = "$account:${song.mid}:${requested.name}:$losslessOnly"

        repeat(2) { attempt ->
            val source = try {
                cached(key) ?: resolve(credential, song, requested, losslessOnly).also { cache(key, it) }
            } catch (e: QqApiException) {
                throw IOException("QQ_${e.kind}_${e.businessCode ?: 0}")
            } catch (e: Exception) {
                throw IOException("QQ_RESOLVE_${e.javaClass.simpleName}")
            }
            try {
                val length = delegate.open(dataSpec.buildUpon().setUri(Uri.parse(source.url)).build())
                QqPlaybackStatus.value = "CDN 已连接 · 实际 ${source.actualFormat} · 请求 ${requested.displayName}"
                return length
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                delegate.close()
                QqPlaybackStatus.value = "CDN HTTP ${e.responseCode}"
                if (attempt != 0 || e.responseCode !in listOf(401, 403)) throw IOException("QQ_CDN_HTTP_${e.responseCode}")
                // The signed URL expired: drop it and resolve exactly once more.
                cache.remove(key)
            } catch (e: IOException) {
                delegate.close()
                throw IOException("QQ_CDN_${e.javaClass.simpleName}")
            }
        }
        throw IOException("QQ_CDN_UNAVAILABLE")
    }

    private fun resolve(credential: QqCredential, song: QqSong, requested: QqFileType, losslessOnly: Boolean): QqStreamSource {
        var lastNoPermission: QqApiException? = null
        for (type in QqQualityLadder.forRequest(requested, losslessOnly)) {
            try {
                val source = runBlocking { withTimeout(45_000) { QqRuntime.client(context).resolveStream(credential, song, type) } }
                QqPlaybackStatus.value = if (type == requested)
                    "已解析 ${type.displayName}"
                else
                    "无 ${requested.displayName} 权限 · 已降级 ${type.displayName}"
                return source
            } catch (e: QqApiException) {
                if (e.kind == QqErrorKind.NO_PERMISSION) { lastNoPermission = e; continue }
                throw e
            }
        }
        throw lastNoPermission
            ?: QqApiException(QqErrorKind.NO_PERMISSION, message = "当前账号没有可用音质")
    }

    private fun cached(key: String): QqStreamSource? {
        val entry = cache[key] ?: return null
        val now = System.currentTimeMillis() / 1000
        if (entry.expirationEpochSeconds in 1..(now + 60)) { cache.remove(key); return null }
        return entry
    }

    private fun cache(key: String, source: QqStreamSource) {
        val now = System.currentTimeMillis() / 1000
        val expiry = if (source.expirationEpochSeconds > now + 60) source.expirationEpochSeconds else now + 300
        cache[key] = source.copy(expirationEpochSeconds = expiry)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)
    override fun close() { delegate.close(); original = null }

    private companion object {
        val cache = ConcurrentHashMap<String, QqStreamSource>()
    }
}

object QqPlaybackStatus { @Volatile var value: String = "" }
