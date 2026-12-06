package com.qingyin.qqmusic

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QqContractTest {
    private val profile = QqDeviceProfile("android-test-id", "open-udid-test", "open-udid2-test", "NW_A300Series", "Sony", "Sony", "A306", "A306", "test-board", "14", 34, "test", "test/fingerprint", "test-kernel", "test-host", 34)

    @Test fun plainPhoneIsMappedToPhoneNoAndNeverEncryptedPhoneNo() = runBlocking {
        val http = RecordingQqHttp { body -> if (body.string("method") == "GetSession") sessionResponse() else smsResponse() }
        QqMusicClient(profile, http).sendSms(PlainPhoneNumber("13800138000"))
        assertEquals("13800138000", http.lastParams?.string("phoneNo")); assertEquals(null, http.lastParams?.string("encryptedPhoneNo"))
    }

    @Test fun captchaIsNotTreatedAsSent() = runBlocking {
        val http = RecordingQqHttp { body -> if (body.string("method") == "GetSession") sessionResponse() else buildJsonObject { put("code", 0); put("req_0", buildJsonObject { put("code", 20276); put("data", buildJsonObject { put("securityURL", "https://ssl.tencent.com/captcha") }) }) } }
        val result = QqMusicClient(profile, http).sendSms(PlainPhoneNumber("13800138000"))
        assertEquals(QqSmsEvent.CAPTCHA_REQUIRED, result.event); assertTrue(result.securityUrl.toString().contains("tencent.com"))
    }

    @Test fun noPermissionIsNotPresentedAsPlayable() = runBlocking {
        val http = RecordingQqHttp { body -> when (body.string("method")) { "GetSession" -> sessionResponse(); "UrlGetVkey" -> buildJsonObject { put("code", 0); put("req_0", buildJsonObject { put("code", 0); put("data", buildJsonObject { put("midurlinfo", buildJsonArray { add(buildJsonObject { put("result", 104003); put("purl", "") }) }) }) }) }; else -> smsResponse() } }
        val error = runCatching { QqMusicClient(profile, http).resolveStream(QqCredential(1, "1", "key", "uin", 0), QqSong("mid", null, "t", "a", "b", 1000), QqFileType.FLAC) }.exceptionOrNull()
        assertTrue(error is QqApiException); assertEquals(QqErrorKind.NO_PERMISSION, (error as QqApiException).kind)
    }

    @Test fun playableUrlCarriesVkeyAndTheSameGuidAsAuthorizationRequest() = runBlocking {
        val credential = QqCredential(123, "123", "key", "encrypted", 1)
        val http = RecordingQqHttp { body ->
            when (body.string("method")) {
                "GetSession" -> sessionResponse()
                "UrlGetVkey" -> buildJsonObject {
                    put("code", 0)
                    put("req_0", buildJsonObject {
                        put("code", 0)
                        put("data", buildJsonObject {
                            put("expiration", 120)
                            put("midurlinfo", buildJsonArray { add(buildJsonObject { put("result", 0); put("purl", "C400mid.mp3"); put("vkey", "key/with+symbols="); put("filename", "M500midmid.mp3") }) })
                        })
                    })
                }
                "GetCdnDispatch" -> buildJsonObject {
                    put("code", 0)
                    put("req_0", buildJsonObject { put("code", 0); put("data", buildJsonObject { put("sip", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("https://isure.stream.qqmusic.qq.com")) }) }) })
                }
                else -> smsResponse()
            }
        }
        val source = QqMusicClient(profile, http).resolveStream(credential, QqSong("mid", 9, "title", "artist", "album", 1000), QqFileType.MP3_128)
        val requestGuid = http.paramsByMethod["UrlGetVkey"]?.string("guid") ?: error("missing vkey request guid")
        assertTrue(source.url.startsWith("https://isure.stream.qqmusic.qq.com/C400mid.mp3?"))
        assertTrue(source.url.contains("guid=$requestGuid"))
        assertTrue(source.url.contains("vkey=key%2Fwith%2Bsymbols%3D"))
        assertTrue(source.url.contains("uin=123"))
        assertTrue(source.url.contains("fromtag=66"))
    }

    @Test fun loginKeepsVerificationCodeAsStringIncludingLeadingZero() = runBlocking {
        val http = RecordingQqHttp { body ->
            when (body.string("method")) {
                "GetSession" -> sessionResponse()
                "Login" -> buildJsonObject {
                    put("code", 0)
                    put("req_0", buildJsonObject {
                        put("code", 0)
                        put("data", buildJsonObject { put("musicid", 123L); put("musickey", "test-key"); put("loginType", 1) })
                    })
                }
                else -> smsResponse()
            }
        }
        QqMusicClient(profile, http).loginWithSms(PlainPhoneNumber("13800138000"), "001234")
        assertEquals("001234", http.lastParams?.string("code"))
    }

    @Test fun parsesUpstreamCreatedAndFavoritePlaylistFieldNames() = runBlocking {
        val credential = QqCredential(123, "123", "key", "encrypted", 1)
        val http = RecordingQqHttp { body ->
            when (body.string("method")) {
                "GetSession" -> sessionResponse()
                "GetPlaylistByUin" -> playlistResponse("v_playlist", "我的创建歌单")
                "CgiGetPlaylistFavInfo" -> playlistResponse("v_list", "收藏歌单")
                else -> smsResponse()
            }
        }
        val client = QqMusicClient(profile, http)
        val created = client.getCreatedPlaylists(credential)
        val favorite = client.getFavoritePlaylists(credential)
        assertEquals(listOf("我的创建歌单"), created.map { it.title })
        assertEquals(QqPlaylist.Kind.CREATED, created.single().kind)
        assertEquals(listOf("收藏歌单"), favorite.map { it.title })
        assertEquals(QqPlaylist.Kind.FAVORITE, favorite.single().kind)
    }

    @Test fun upstreamTidIsNotDirIdAndMediaMidIsNotSongMid() = runBlocking {
        // Literal schema fixture transcribed from the pinned upstream models, not our serializer.
        val http = RecordingQqHttp { body ->
            val data = when(body.string("method")) {
                "GetSession" -> return@RecordingQqHttp sessionResponse()
                "GetPlaylistByUin" -> """{"v_playlist":[{"tid":987654321,"dirId":3,"title":"List","songnum":201}]}"""
                "CgiGetDiss" -> """{"total_song_num":201,"hasmore":1,"songlist":[{"mid":"SONG","type":1,"name":"Track","interval":180,"file":{"media_mid":"MEDIA"},"singer":[{"name":"Artist"}],"album":{"name":"Album"}}]}"""
                else -> "{}"
            }
            kotlinx.serialization.json.Json.parseToJsonElement("""{"code":0,"req_0":{"code":0,"data":$data}}""").jsonObject
        }
        val c = QqMusicClient(profile, http)
        val credential = QqCredential(1, "1", "k", "e", 1)
        val list = c.getCreatedPlaylists(credential).single()
        assertEquals(987654321L, list.id)
        assertEquals(3, list.dirId)
        val page = c.getPlaylistTracks(credential, list.id)
        assertEquals(201, page.total); assertTrue(page.hasMore)
        assertEquals("MEDIA", page.songs.single().mediaMid)
        assertEquals(1, page.songs.single().songType)
        assertEquals("987654321", http.paramsByMethod["CgiGetDiss"]?.string("disstid"))
    }

    private fun sessionResponse() = buildJsonObject { put("code", 0); put("req_0", buildJsonObject { put("code", 0); put("data", buildJsonObject { put("session", buildJsonObject { put("uid", "uid"); put("sid", "sid") }) }) }) }
    private fun smsResponse() = buildJsonObject { put("code", 0); put("req_0", buildJsonObject { put("code", 0); put("data", buildJsonObject {}) }) }
    private fun playlistResponse(field: String, title: String) = buildJsonObject {
        put("code", 0)
        put("req_0", buildJsonObject {
            put("code", 0)
            put("data", buildJsonObject {
                put("total", 1)
                put(field, buildJsonArray {
                    add(buildJsonObject { put("id", 99L); put("title", title); put("songnum", 3); put("uin", "owner") })
                })
            })
        })
    }
}

private class RecordingQqHttp(private val handler: (JsonObject) -> JsonObject) : QqHttp {
    var lastParams: JsonObject? = null
    val paramsByMethod = mutableMapOf<String, JsonObject>()
    override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse {
        if (body["req_0"] == null) {
            return QqHttpResponse(200, buildJsonObject { put("data", "{\"data\":{\"q16\":\"q16\",\"q36\":\"q36\"}}") }.toString())
        }
        val request = body["req_0"]!!.jsonObject
        lastParams = request["param"]!!.jsonObject
        paramsByMethod[request.string("method").orEmpty()] = lastParams!!
        return QqHttpResponse(200, handler(request).toString())
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
