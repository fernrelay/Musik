package com.qingyin.qqmusic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** Synthetic fixtures matching the pinned contracts in QqFeatureContracts; no live HTTP or credentials. */
class QqRecommendationAndWriteTest {
    private val now = Instant.parse("2026-11-09T04:00:00Z").epochSecond
    private val credential = QqCredential(123, "123", "synthetic-key", "synthetic-euin", 1)
    private val playlist = QqPlaylist(987654321, "Synthetic list", "Synthetic owner", 0, QqPlaylist.Kind.CREATED, 3)
    private val song = QqSong("SyntheticMid", 987, "Synthetic song", "Artist", "Album", 180000, 1)
    private val profile = QqDeviceProfile("test", "test", "test", "test", "test", "test", "test", "test", "test", "14", 34, "test", "test", "test", "test", 34)

    private inner class Stub(private val handler: (JsonObject) -> String) : QqHttp {
        val requests = mutableListOf<JsonObject>()
        override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse {
            assertEquals("https://u.y.qq.com/cgi-bin/musicu.fcg", url)
            assertEquals("123", body["comm"]!!.jsonObject["qq"]!!.jsonPrimitive.content)
            assertEquals("synthetic-key", body["comm"]!!.jsonObject["authst"]!!.jsonPrimitive.content)
            val request = body["req_0"]!!.jsonObject
            requests.add(request)
            return QqHttpResponse(200, handler(request))
        }
        fun client(time: () -> Long = { now }) = QqMusicClient(profile, this, object : QqDeviceCacheStore {
            override suspend fun load() = QqDeviceCache("q", "q36", "uid", "sid", now)
            override suspend fun save(cache: QqDeviceCache) = Unit
        }, time)
    }

    private fun envelope(data: String) = """{"code":0,"req_0":{"code":0,"data":$data}}"""
    private fun method(req: JsonObject) = req["method"]!!.jsonPrimitive.content
    private fun params(req: JsonObject) = req["param"]!!.jsonObject
    private fun json(value: String) = Json.parseToJsonElement(value)
    private fun card(id: Long = 900, time: Long = now) = """{"subtype":510,"id":"$id","time":$time}"""
    private fun feed(cards: String = card()) = envelope("""{"retcode":0,"v_shelf":[{"v_niche":[{"v_card":[$cards]}]}]}""")
    private fun track(index: Int = 1) = """{"mid":"Mid$index","id":$index,"name":"Track$index","type":1,"interval":180,"singer":[{"name":"Artist"}],"album":{"name":"Album","mid":"AlbumMid"},"file":{"media_mid":"MediaMid"}}"""
    private fun tracks(total: Int = 1, rows: String = track(), more: Int = 0) = envelope("""{"code":0,"subcode":0,"total_song_num":$total,"hasmore":$more,"songlist":[$rows]}""")
    private val owned = """{"bFinish":true,"total":1,"v_delTid":[],"v_playlist":[{"tid":987654321,"dirId":3,"uin":"123","invalid":false,"title":"Renamed remotely"}]}"""
    private fun square(rows: String, more: Boolean = false) = envelope("""{"List":[$rows],"HasMore":$more,"FromLimit":50,"Msg":""}""")
    private val squareRow = """{"Playlist":{"basic":{"tid":"4567890123","title":"Discovery","song_cnt":7,"creator":{"nick":"Creator"},"cover":{"default_url":"https://example.invalid/cover"}}}}"""

    @Test fun deletingSongsScopesWritesToTheRequestedDestination() = runBlocking {
        val stub = Stub { req -> when (method(req)) {
            "GetPlaylistByUin" -> envelope(owned)
            "DelSonglist" -> envelope("""{"retCode":0}""")
            else -> error("Unexpected call")
        } }
        val client = stub.client()
        client.removeSongsFromPlaylist(credential,playlist,listOf(song))
        client.editLikedSongs(credential,listOf(song),false)
        assertEquals(listOf("GetPlaylistByUin","DelSonglist","DelSonglist"),stub.requests.map(::method))
        assertEquals(playlist.id,params(stub.requests[1])["tid"]!!.jsonPrimitive.long)
        assertEquals(201,params(stub.requests.last())["dirId"]!!.jsonPrimitive.int)
        assertFalse(params(stub.requests.last()).containsKey("tid"))
        val count = stub.requests.size
        assertTrue(runCatching { client.removeSongsFromPlaylist(credential,playlist.copy(kind=QqPlaylist.Kind.FAVORITE),listOf(song)) }.isFailure)
        assertEquals(count,stub.requests.size)
    }

    @Test fun dailyUsesTodayCardAndNativePlaylistDetail() = runBlocking {
        val stub = Stub { req -> when (method(req)) {
            "get_recommend_feed" -> {
                assertEquals("music.recommend.RecommendFeed", req["module"]!!.jsonPrimitive.content)
                assertEquals(json("""{"direction":0,"page":1,"s_num":0,"v_cache":[],"v_uniq":[]}"""), params(req))
                feed("""{"subtype":711,"id":"1234"},${card()}""")
            }
            "CgiGetDiss" -> {
                assertEquals("music.srfDissInfo.DissInfo", req["module"]!!.jsonPrimitive.content)
                assertEquals(json("""{"disstid":900,"dirid":0,"tag":1,"song_begin":0,"song_num":100,"userinfo":1,"orderlist":1,"onlysonglist":0}"""), params(req))
                tracks()
            }
            else -> error("Unexpected request")
        } }
        val result = stub.client().dailySongs(credential).single()
        assertEquals("Mid1", result.mid)
        assertEquals(1L, result.songId)
        assertEquals("MediaMid", result.mediaMid)
        assertEquals("AlbumMid", result.albumMid)
        assertEquals(180000L, result.durationMs)
        assertEquals(2, stub.requests.size)
    }

    @Test fun dailyReadsAllPagesAndPreservesOrder() = runBlocking {
        val stub = Stub { req -> when (method(req)) {
            "get_recommend_feed" -> feed()
            "CgiGetDiss" -> when (params(req)["song_begin"]!!.jsonPrimitive.int) {
                0 -> tracks(101, (1..100).joinToString(",") { track(it) }, 1)
                100 -> tracks(101, track(101))
                else -> error("Unexpected page")
            }
            else -> error("Unexpected request")
        } }
        assertEquals((1..101).map { "Mid$it" }, stub.client().dailySongs(credential).map { it.mid })
    }

    @Test fun dailyRejectsMissingAmbiguousStaleAndMalformedFeedWithoutFallback() = runBlocking {
        for (response in listOf(feed(""), feed("${card()},${card()}"), feed(card(time = now - 86400)),
            feed(card(time = now * 1000)), feed(card(id = 0)), envelope("""{"retcode":0,"v_shelf":[{}]}"""),
            envelope("""{"retcode":1,"v_shelf":[]}"""))) {
            val stub = Stub { response }
            assertTrue(runCatching { stub.client().dailySongs(credential) }.exceptionOrNull() is QqApiException)
            assertEquals(listOf("get_recommend_feed"), stub.requests.map(::method))
        }
    }

    @Test fun dailyRejectsIncompleteMalformedDuplicateAndOversizedSongResults() = runBlocking {
        for (response in listOf(tracks(total = 2), tracks(rows = "{}"), tracks(2, "${track()},${track()}"),
            tracks(more = 1), tracks(total = 1001), envelope("""{"songlist":[]}"""),
            tracks().replace("\"subcode\":0", "\"subcode\":1"))) {
            val stub = Stub { if (method(it) == "get_recommend_feed") feed() else response }
            assertTrue(runCatching { stub.client().dailySongs(credential) }.exceptionOrNull() is QqApiException)
        }
    }

    @Test fun dailyRejectsCrossingShanghaiMidnightAndDoesNotCacheYesterday() = runBlocking {
        val before = Instant.parse("2026-11-09T15:59:59Z").epochSecond
        var time = before
        val stub = Stub {
            if (method(it) == "get_recommend_feed") feed(card(time = before))
            else { time += 2; tracks() }
        }
        assertTrue(runCatching { stub.client { time }.dailySongs(credential) }.exceptionOrNull() is QqApiException)
    }

    @Test fun dailyEmptyCompletePlaylistIsAnEmptyList() = runBlocking {
        val stub = Stub { if (method(it) == "get_recommend_feed") feed() else tracks(0, "") }
        assertTrue(stub.client().dailySongs(credential).isEmpty())
    }

    @Test fun squareUsesOffsetAndNestedBasicWithReadOnlyKind() = runBlocking {
        val stub = Stub { req ->
            assertEquals("music.playlist.PlaylistSquare", req["module"]!!.jsonPrimitive.content)
            assertEquals("GetRecommendFeed", method(req))
            assertEquals(json("""{"From":25,"Size":25}"""), params(req))
            square(squareRow, true)
        }
        val result = stub.client().discoverPlaylists(credential, 2).single()
        assertEquals(4567890123L, result.id)
        assertEquals("Discovery", result.title)
        assertEquals("Creator", result.owner)
        assertEquals(7, result.songCount)
        assertEquals(QqPlaylist.Kind.DISCOVERED, result.kind)
        assertEquals(0, result.dirId)
    }

    @Test fun squareEmptyAndDuplicateRowsAreHandled() = runBlocking {
        assertTrue(Stub { square("") }.client().discoverPlaylists(credential).isEmpty())
        assertEquals(1, Stub { square("$squareRow,$squareRow") }.client().discoverPlaylists(credential).size)
    }

    @Test fun squareMalformedResponsesAndBusinessErrorsDoNotBecomeEmptySuccess() = runBlocking {
        for (response in listOf(envelope("{}"), square("{}"), square(squareRow.replace("4567890123", "0")),
            square(squareRow).replace("\"HasMore\":false", "\"HasMore\":null"),
            """{"code":0,"req_0":{"code":1000}}""", """{"code":104400}""", "not json")) {
            val stub = Stub { response }
            assertTrue(runCatching { stub.client().discoverPlaylists(credential) }.exceptionOrNull() is QqApiException)
        }
    }

    @Test fun writeChecksFreshOwnershipAndPreservesTrueBooleanAndNumericSongIds() = runBlocking {
        val stub = Stub { req -> when (method(req)) {
            "GetPlaylistByUin" -> {
                assertEquals("music.musicasset.PlaylistBaseRead", req["module"]!!.jsonPrimitive.content)
                assertEquals(json("""{"uin":"123"}"""), params(req))
                envelope(owned)
            }
            "AddSonglist" -> {
                assertEquals("music.musicasset.PlaylistDetailWrite", req["module"]!!.jsonPrimitive.content)
                assertEquals(json("""{"dirId":3,"tid":987654321,"bFmtUtf8":true,"v_songInfo":[{"songId":987,"songType":0},{"songId":12345678901,"songType":111}]}"""), params(req))
                envelope("""{"retCode":0}""")
            }
            else -> error("Unexpected request")
        } }
        stub.client().addSongsToPlaylist(credential, playlist,
            listOf(song, song.copy(songType = 0), song.copy(songId = 12345678901, songType = 111)))
        assertEquals(listOf("GetPlaylistByUin", "AddSonglist"), stub.requests.map(::method))
    }

    @Test fun readSongTypesAreMappedToThePinnedWriteContract() {
        for ((read, write) in mapOf(0 to 0, 1 to 0, 2 to 1, 5 to 5, 6 to 1, 111 to 111, 112 to 112, 113 to 113, 999 to 1))
            assertEquals(write, QqFeatureContracts.writeSongType(read))
    }

    @Test fun writeRejectsUnownedStaleInvalidDeletedOrAmbiguousTargetBeforeMutation() = runBlocking {
        for (data in listOf(owned.replace("987654321", "987654322"), owned.replace("\"dirId\":3", "\"dirId\":4"),
            owned.replace("\"uin\":\"123\"", "\"uin\":\"124\""), owned.replace("\"invalid\":false", "\"invalid\":true"),
            owned.replace("\"v_delTid\":[]", "\"v_delTid\":[987654321]"),
            owned.replace("\"bFinish\":true", "\"bFinish\":false"), owned.replace("\"bFinish\":true,", ""),
            owned.replace("\"dirId\":3", "\"dirId\":4294967299"),
            owned.replace("\"total\":1", "\"total\":1,\"retCode\":1"),
            """{"bFinish":true,"v_playlist":[{"tid":987654321,"dirId":3},{"tid":987654321,"dirId":3}]}""")) {
            val stub = Stub { envelope(data) }
            assertTrue(runCatching { stub.client().addSongsToPlaylist(credential, playlist, listOf(song)) }.exceptionOrNull() is QqApiException)
            assertEquals(listOf("GetPlaylistByUin"), stub.requests.map(::method))
        }
    }

    @Test fun validationRejectsWrongKindsBadIdsEmptyOversizedAndIncompleteSongsWithoutNetwork() = runBlocking {
        val stub = Stub { error("Must not call HTTP") }
        val client = stub.client()
        for (target in listOf(playlist.copy(kind = QqPlaylist.Kind.FAVORITE), playlist.copy(kind = QqPlaylist.Kind.LIKED),
            playlist.copy(kind = QqPlaylist.Kind.DISCOVERED), playlist.copy(id = 0), playlist.copy(dirId = 0), playlist.copy(dirId = 201)))
            assertTrue(runCatching { client.addSongsToPlaylist(credential, target, listOf(song)) }.exceptionOrNull() is IllegalArgumentException)
        for (songs in listOf(emptyList(), List(101) { song }, listOf(song.copy(songId = null)),
            listOf(song.copy(songId = 0)), listOf(song.copy(songId = -1)), listOf(song.copy(songType = -1))))
            assertTrue(runCatching { client.addSongsToPlaylist(credential, playlist, songs) }.exceptionOrNull() is IllegalArgumentException)
        for (page in listOf(0, -1, 101, Int.MAX_VALUE))
            assertTrue(runCatching { client.discoverPlaylists(credential, page) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(stub.requests.isEmpty())
    }

    @Test fun allThreeApisRequireAnAccountBeforeNetwork() = runBlocking {
        val stub = Stub { error("Must not call HTTP") }
        val client = stub.client()
        for (invalid in listOf(credential.copy(musicId = 0), credential.copy(musicKey = " "))) {
            assertEquals(QqErrorKind.AUTH_EXPIRED, (runCatching { client.dailySongs(invalid) }.exceptionOrNull() as QqApiException).kind)
            assertEquals(QqErrorKind.AUTH_EXPIRED, (runCatching { client.discoverPlaylists(invalid) }.exceptionOrNull() as QqApiException).kind)
            assertEquals(QqErrorKind.AUTH_EXPIRED, (runCatching { client.addSongsToPlaylist(invalid, playlist, listOf(song)) }.exceptionOrNull() as QqApiException).kind)
        }
        assertTrue(stub.requests.isEmpty())
    }

    @Test fun writeNeverTreatsMissingOrNonzeroStatusAsSuccessAndNeverRetries() = runBlocking {
        for (response in listOf(envelope("{}"), envelope("""{"retCode":1}"""), envelope("""{"retCode":4294967296}"""),
            envelope("""{"retCode":null}"""), """{"req_0":{"code":80092}}""", """{"req_0":{"code":1000}}""")) {
            val stub = Stub { if (method(it) == "GetPlaylistByUin") envelope(owned) else response }
            assertTrue(runCatching { stub.client().addSongsToPlaylist(credential, playlist, listOf(song)) }.exceptionOrNull() is QqApiException)
            assertEquals(listOf("GetPlaylistByUin", "AddSonglist"), stub.requests.map(::method))
        }
    }

    @Test fun cancellationDuringOwnershipValidationPreventsMutation() = runBlocking {
        val stub = Stub { throw CancellationException("Synthetic cancellation") }
        assertTrue(runCatching { stub.client().addSongsToPlaylist(credential, playlist, listOf(song)) }.exceptionOrNull() is CancellationException)
        assertEquals(listOf("GetPlaylistByUin"), stub.requests.map(::method))
    }

    @Test fun optInLiveProbeOnlyReadsAndReturnsSanitizedSummary() = runBlocking {
        val stub = Stub { when (method(it)) {
            "GetRecommendFeed" -> square(squareRow)
            "get_recommend_feed" -> feed()
            "CgiGetDiss" -> tracks()
            "get_song_detail_yqq" -> envelope("""{"track_info":${track()}}""")
            else -> error("Probe must only read")
        } }
        val summary = runQqReadOnlyLiveProbe(stub.client(), credential)
        assertEquals("1", summary["daily.count"])
        assertEquals("true", summary["songData.sameMid"])
        assertEquals(listOf("GetRecommendFeed", "GetRecommendFeed", "get_recommend_feed", "CgiGetDiss", "get_song_detail_yqq"), stub.requests.map(::method))
        for (sensitive in listOf("synthetic-key", "123", "Mid1", "Track1", "Creator", "Artist"))
            assertFalse(summary.values.any { it.contains(sensitive) })
        val failed = runQqReadOnlyLiveProbe(Stub { throw QqApiException(QqErrorKind.NETWORK, message = "synthetic-key") }.client(), credential)
        assertEquals("NETWORK", failed["daily.status"])
        assertFalse(failed.toString().contains("synthetic-key"))
    }
}
