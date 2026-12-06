package com.qingyin.a306player.kugou

import androidx.test.ext.junit.runners.AndroidJUnit4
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

    @Test fun qrConfirmationCarriesSessionOnlyToChosenService() {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("music.example", req.url.host)
            val response = when (req.url.encodedPath) {
                "/api/login/qr/check" -> """{"status":1,"data":{"status":4,"userid":"42","token":"test-session"}}"""
                "/api/user/playlist" -> {
                    assertTrue(req.header("Cookie").orEmpty().contains("token=test-session"))
                    assertFalse(req.url.toString().contains("test-session"))
                    """{"status":1,"data":{"info":[{"global_collection_id":"demo","name":"Favorite"}]}}"""
                }
                else -> error("Unexpected endpoint")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(response.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val service = KugouAccount.connect("https://music.example/api/", transport)
        assertEquals(4,service.poll("test-key"))
        assertEquals("42",service.user)
        assertEquals("demo",service.get("user/playlist").accountRows().getJSONObject(0).getString("global_collection_id"))
    }
}
