package com.qingyin.qqmusic

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class QqDiscoveryTest {
    private val profile = QqDeviceProfile("test", "test", "test", "test", "test", "test", "test", "test", "test", "14", 34, "test", "test", "test", "test", 34)
    private fun client(response: String, inspect: (JsonObject) -> Unit = {}) = QqMusicClient(profile, object : QqHttp {
        override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse {
            inspect(body)
            return QqHttpResponse(200, response)
        }
    }, object : QqDeviceCacheStore {
        override suspend fun load() = QqDeviceCache("q", "q36", "uid", "sid", System.currentTimeMillis() / 1000)
        override suspend fun save(cache: QqDeviceCache) {}
    })
    // Literal upstream response schema, independent of production serialization.
    private val fixture = """{"code":0,"req_0":{"code":0,"data":{"meta":{"sum":41,"nextpage":3},"body":{"item_song":[{"mid":"SongA","id":123,"name":"Song (Live)","interval":240,"type":0,"singer":[{"name":"Artist"}],"album":{"mid":"AlbumB","name":"Album"},"file":{"media_mid":"MediaC"}}]}}}}"""

    @Test fun mobileSearchEnvelopeAndAlbumArePreserved() = runBlocking {
        val page = client(fixture) { body ->
            assertTrue(body.containsKey("comm"))
            val request = body.getValue("req_0").jsonObject
            assertEquals("DoSearchForQQMusicMobile", request.getValue("method").jsonPrimitive.content)
            val param = request.getValue("param").jsonObject
            assertEquals(2, param.getValue("page_num").jsonPrimitive.int)
            assertEquals("Artist", param.getValue("query").jsonPrimitive.content)
        }.searchSongs(" Artist ", 2)
        assertTrue(page.hasMore)
        assertEquals("AlbumB", page.songs.single().albumMid)
        assertEquals("MediaC", page.songs.single().mediaMid)
        assertEquals("Song (Live)", page.songs.single().title)
        assertEquals(240000L, page.songs.single().durationMs)
    }
    @Test fun catalogKeepsEntityIdsAndAlbumTrackOrder() = runBlocking {
        val search = """{"ARTIST":{"code":0,"data":{"body":{"singer":[{"singerMID":"artist1","singerName":"Artist"}]}}},
            "ALBUM":{"code":0,"data":{"body":{"item_album":[{"albummid":"album1","name":"<em>Album</em>","singer":"Artist","song_num":52}]}}},
            "PLAYLIST":{"code":0,"data":{"body":{"item_songlist":[{"dissid":123,"dissname":"Collection"}]}}}}"""
        val results=client(search){request ->
            assertEquals(2,request.getValue("ALBUM").jsonObject.getValue("param").jsonObject.getValue("search_type").jsonPrimitive.int)
        }.searchCatalog("album")
        assertEquals(listOf("artist1","album1","123"),results.map {it.id})
        val album=results.single {it.type==CatalogType.ALBUM}
        assertEquals("Album",album.title)
        val page=client("""{"req":{"code":0,"data":{"totalNum":52,"songList":[{"songInfo":{"mid":"b","name":"B"}},{"songInfo":{"mid":"a","name":"A"}}]}}}"""){request->
            val param=request.getValue("req").jsonObject.getValue("param").jsonObject
            assertEquals(50,param.getValue("begin").jsonPrimitive.int)
            assertEquals("album1",param.getValue("albumMid").jsonPrimitive.content)
        }.catalogTracks(album,2)
        assertEquals(listOf("b","a"),page.songs.map {it.mid})
        assertFalse(page.hasMore)
    }
    @Test fun emptyLastPageIsNotAnError() = runBlocking {
        val result = client("""{"req_0":{"code":0,"data":{"body":{"item_song":[]}}}}""").searchSongs("q")
        assertTrue(result.songs.isEmpty()); assertFalse(result.hasMore)
    }
    @Test fun malformedAndBusinessErrorsDoNotBecomeEmptySuccess() = runBlocking {
        for (body in listOf("""{"req_0":{"code":0,"data":{}}}""",
            """{"req_0":{"code":1000}}""")) {
            assertTrue(runCatching { client(body).searchSongs("q") }.exceptionOrNull() is QqApiException)
        }
    }
    @Test fun inputBoundsFailBeforeNetwork() = runBlocking {
        val c = client(fixture) { error("Must not make a request") }
        assertTrue(runCatching { c.searchSongs(" ") }.isFailure)
        assertTrue(runCatching { c.searchSongs("x".repeat(101)) }.isFailure)
        assertTrue(runCatching { c.searchSongs("q", 101) }.isFailure)
    }
    @Test fun cancellationPropagates() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val c = QqMusicClient(profile, object : QqHttp {
            override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse {
                entered.complete(Unit); awaitCancellation()
            }
        })
        val job = launch { c.searchSongs("q") }
        entered.await(); job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }
    @Test fun lyricsDecodeLiteralBase64AndEntities() {
        assertEquals("[00:01.00]Hello", decodeLyric("WzAwOjAxLjAwXUhlbGxv"))
        assertEquals("[00:01.00]你 & I", decodeLyric("&#91;00:01.00&#93;&#20320; &amp; I"))
        assertEquals("[00:01.00]Live", decodeLyric("[00:01.00]Live"))
        assertEquals("", decodeLyric(""))
        assertTrue(runCatching { decodeLyric("x".repeat(1024 * 1024 + 1)) }.isFailure)
    }
    @Test fun coverUrlCannotInjectAnotherHostOrPath() {
        assertNotNull(QqArtwork.url("003ABC123"))
        for (mid in listOf("", "../bad", "a?x=1", "https://evil.example")) assertNull(QqArtwork.url(mid))
    }
}
