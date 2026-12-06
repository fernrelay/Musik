package com.qingyin.a306player.kugou

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KugouContractTest {
    @Test fun catalogRowsKeepIdentityAndSkipBadHashes() {
        val hash = "0".repeat(32)
        val rows = JSONArray("""[{"hash":"$hash","filename":"Singer - Title","album_name":"Album"},
            {"hash":"$hash","songname":"Duplicate"},{"hash":"missing","songname":"Bad"}]""")
        val song = KugouMusic.songs(rows).single()
        assertEquals("Title", song.title)
        assertEquals("Singer", song.artist)
        assertEquals("Album", song.album)
        val item = song.mediaItem(null, "owner")
        assertEquals(hash, item.localConfiguration!!.uri.lastPathSegment)
        assertEquals("owner", item.localConfiguration!!.uri.getQueryParameter("account"))
    }

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixture(reply: (okhttp3.Request) -> String): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply(request).toResponseBody("application/json".toMediaType())).build()
        }.build()

    @Test fun directLoginUsesProviderImageAndRequiresConfirmedCredentials() = runBlocking {
        val events = mutableListOf<String>()
        val client = fixture { req ->
            check(req.url.host == "login-user.kugou.com")
            when (req.url.encodedPath) {
                "/v2/qrcode" -> """{"status":1,"data":{"qrcode":"test","qrcode_img":"fixture-png"}}"""
                "/v2/get_userinfo_qrcode" -> """{"status":1,"data":{"status":4,"userid":42,"token":"test-session"}}"""
                else -> error("Unexpected request")
            }
        }
        val data = KugouDart.request(context, "login", client = client) {
            events.add(it.getString("image"))
        }
        assertEquals(listOf("fixture-png"), events)
        assertEquals("42", KugouAccount.fromLogin(data).user)
        assertTrue(runCatching { KugouAccount.fromLogin(JSONObject().put("userid", 42)) }.isFailure)
    }

    @Test fun directAccountReadsPaginatedPlaylistsAndResolvesSelectedRecording() = runBlocking {
        val hash = "a".repeat(32)
        val session = JSONObject().put("userid", "42").put("token", "fixture").put("page", 2)
        val client = fixture { req ->
            check(req.url.host == "gateway.kugou.com")
            when (req.url.encodedPath) {
                "/v7/get_all_list" -> {
                    val sent = okio.Buffer().apply { req.body!!.writeTo(this) }.readUtf8()
                    check(JSONObject(sent).getInt("page") == 2)
                    """{"status":1,"data":{"info":[{"global_collection_id":"demo","name":"歌单"}],"list_count":31}}"""
                }
                "/pubsongs/v2/get_other_list_file_nofilt" -> {
                    check(req.url.queryParameter("global_collection_id") == "demo")
                    check(req.url.queryParameter("begin_idx") == "30")
                    """{"status":1,"data":{"songs":[{"hash":"$hash","name":"艺人 - 歌名","album_id":7,"album_audio_id":9}],"count":31}}"""
                }
                "/v5/url" -> {
                    check(req.url.queryParameter("album_audio_id") == "9")
                    """{"status":1,"url":["https://cdn.example.test/track.mp3"]}"""
                }
                else -> error("Unexpected request")
            }
        }
        val lists = KugouDart.request(context, "playlists", session, client)
        assertFalse(lists.getBoolean("more"))
        val id = lists.getJSONArray("rows").getJSONObject(0).getString("global_collection_id")
        val tracks = KugouDart.request(context, "tracks", session.put("id", id), client)
        val song = KugouMusic.songs(tracks.getJSONArray("rows")).single()
        assertEquals("歌名", song.title)
        val audio = KugouDart.request(context, "playback", session.put("hash",song.hash)
            .put("albumId",song.albumId).put("audioId",song.audioId), client)
        assertEquals("https://cdn.example.test/track.mp3", audio.getString("url"))
    }
    @Test fun grantedAudioMayUseHttpOrBackup() {
        val backup = JSONObject().put("status", 1)
            .put("backup", JSONArray().put("http://cdn.example.test/track?x=abc%2F123"))
        assertEquals("https://cdn.example.test/track?x=abc%2F123", KugouMusic.accountAudio(backup).toString())
        assertTrue(runCatching { KugouMusic.accountAudio(backup.put("status", 2)) }.isFailure)
    }

    @Test fun smsLoginUsesTlsAndKeepsTheSendAndVerifyDeviceIdentity() = runBlocking {
        val form = JSONObject().put("phone", "10000000000")
        var sent = 0
        val client = fixture { req ->
            check(req.url.isHttps)
            when (req.url.encodedPath) {
                "/v7/send_mobile_code" -> {
                    check(req.url.host == "login-user.kugou.com")
                    sent++
                    """{"status":1}"""
                }
                "/v7/login_by_verifycode" -> {
                    check(req.url.host == "loginserviceretry.kugou.com")
                    check(req.url.queryParameter("mid") == form.getString("mid"))
                    """{"status":1,"data":{"userid":42,"token":"fixture-token"}}"""
                }
                else -> error("Unexpected SMS endpoint")
            }
        }
        val issued = KugouDart.request(context, "sendSms", form, client)
        assertTrue(issued.getBoolean("sent"))
        val reply = KugouDart.request(context, "verifySms",
            form.put("mid", issued.getString("mid")).put("captcha","123456"), client)
        assertEquals("42", KugouAccount.fromLogin(reply).user)
        assertEquals(1, sent)
    }

    @Test fun smsRateLimitIsReportedWithoutResending() = runBlocking {
        var attempts = 0
        val limited = fixture {
            attempts++
            """{"status":0,"error_code":20016}"""
        }
        val result = KugouDart.request(context, "sendSms", JSONObject().put("phone","10000000000"), limited)
        assertFalse(result.getBoolean("sent"))
        assertEquals(20016, result.getInt("code"))
        assertEquals(1, attempts)
    }

}
