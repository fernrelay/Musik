package com.qingyin.qqmusic

import java.net.URI

@JvmInline
value class PlainPhoneNumber(val digits: String) {
    init {
        require(digits.matches(Regex("1[3-9]\\d{9}"))) { "仅支持中国大陆 11 位手机号" }
    }
}

data class QqDeviceProfile(
    val androidId: String,
    val openUdid: String,
    val openUdid2: String,
    val model: String,
    val brand: String,
    val manufacturer: String,
    val product: String,
    val device: String,
    val board: String,
    val release: String,
    val sdk: Int,
    val incremental: String,
    val fingerprint: String,
    val procVersion: String,
    val host: String,
    val firstApiLevel: Int,
)

data class QqDeviceCache(
    val qimei: String? = null,
    val qimei36: String? = null,
    val sessionUid: String? = null,
    val sessionSid: String? = null,
    val savedAtEpochSeconds: Long = 0L,
)

interface QqDeviceCacheStore {
    suspend fun load(): QqDeviceCache?
    suspend fun save(cache: QqDeviceCache)
}

class InMemoryQqDeviceCacheStore : QqDeviceCacheStore {
    private var cache: QqDeviceCache? = null
    override suspend fun load(): QqDeviceCache? = cache
    override suspend fun save(cache: QqDeviceCache) {
        this.cache = cache
    }
}

data class QqCredential(
    val musicId: Long,
    val stringMusicId: String,
    val musicKey: String,
    val encryptUin: String,
    val loginType: Int,
    val openId: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val refreshKey: String = "",
    val unionId: String = "",
    val expiredAt: Long = 0L,
    val keyExpiresIn: Long = 0L,
    val musicKeyCreateTime: Long = 0L,
)

enum class QqSmsEvent { SENT, CAPTCHA_REQUIRED, RATE_LIMITED }

data class QqSmsResult(
    val event: QqSmsEvent,
    val securityUrl: URI? = null,
)

enum class QqErrorKind {
    NETWORK,
    TIMEOUT,
    CAPTCHA_REQUIRED,
    RATE_LIMITED,
    INVALID_CODE,
    ACCOUNT_RESTRICTED,
    DEVICE_LIMIT,
    AUTH_EXPIRED,
    NO_PERMISSION,
    TRIAL_ONLY,
    PROTOCOL_CHANGED,
    SERVER,
}

class QqApiException(
    val kind: QqErrorKind,
    val businessCode: Int? = null,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

data class QqUserProfile(
    val musicId: Long,
    val nickname: String,
    val avatarUrl: String?,
    val vipSummary: String,
)

data class QqPlaylist(
    val id: Long,
    val title: String,
    val owner: String,
    val songCount: Int,
    val kind: Kind,
    val dirId: Int = 0,
) {
    enum class Kind { CREATED, FAVORITE, LIKED, DISCOVERED }
}

data class QqSong(
    val mid: String,
    val songId: Long?,
    val title: String,
    val artists: String,
    val album: String,
    val durationMs: Long?,
    val songType: Int = 0,
    val mediaMid: String = "",
    val albumMid: String = "",
)

data class QqSearchPage(val songs: List<QqSong>, val page: Int, val hasMore: Boolean)
data class QqLyrics(val original: String, val translation: String)

object QqArtwork {
    fun url(albumMid: String): String? = albumMid.takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) }
        ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg?max_age=2592000" }
}

enum class QqFileType(val prefix: String, val extension: String, val displayName: String) {
    FLAC("F000", ".flac", "FLAC"),
    MP3_320("M800", ".mp3", "MP3 320k"),
    MP3_128("M500", ".mp3", "MP3 128k"),
}

data class QqStreamSource(
    val songMid: String,
    val requestedType: QqFileType,
    val actualFormat: String,
    val fileName: String,
    val url: String,
    val resultCode: Int,
    val expirationEpochSeconds: Long,
)

data class QqPlaylistPage(
    val playlist: QqPlaylist,
    val total: Int,
    val hasMore: Boolean,
    val songs: List<QqSong>,
)

data class QqPlaylistCollectionPage(val items: List<QqPlaylist>, val total: Int?, val hasMore: Boolean)

enum class CatalogType(val code: Int, val label: String, val field: String) {
    ARTIST(1, "艺人", "singer"), ALBUM(2, "专辑", "item_album"), PLAYLIST(3, "播放列表", "item_songlist")
}

data class CatalogHit(val type: CatalogType, val id: String, val title: String, val subtitle: String = "",
    val image: String = "", val date: String = "", val count: Int = 0)
