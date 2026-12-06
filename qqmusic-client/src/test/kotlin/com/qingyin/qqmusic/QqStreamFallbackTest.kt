package com.qingyin.qqmusic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Offline wire fixtures; exercises classification using the caller's NO_PERMISSION-only retry rule. */
class QqStreamFallbackTest {
    private val profile = QqDeviceProfile("test", "test", "test", "test", "test", "test", "test", "test", "test", "14", 34, "test", "test", "test", "test", 34)
    private val credential = QqCredential(123, "123", "synthetic-key", "synthetic-euin", 1)
    private val song = QqSong("SongMid", 987, "Song", "Artist", "Album", 180000, mediaMid = "MediaMid")
    private fun response(data: String) = """{"code":0,"req_0":{"code":0,"data":$data}}"""
    private fun itemResponse(item: String) = response("""{"midurlinfo":[$item]}""")
    private val unavailable = itemResponse("""{"result":0,"purl":""}""")
    // Allowed host, synthetic path: resolveStream only constructs this URL; the stub never opens it.
    private fun available(type: QqFileType) = itemResponse("""{"result":0,"purl":"https://isure.stream.qqmusic.qq.com/synthetic-audio${type.extension}","vkey":"synthetic-vkey","filename":"${type.prefix}MediaMid${type.extension}"}""")

    private inner class Stub(private val respond: (QqFileType) -> String) : QqHttp {
        val attempted = mutableListOf<QqFileType>()
        val client = QqMusicClient(profile, this, object : QqDeviceCacheStore {
            override suspend fun load() = QqDeviceCache("q", "q36", "uid", "sid", 1000)
            override suspend fun save(cache: QqDeviceCache) = Unit
        }, { 1000 })

        override suspend fun postJson(url: String, body: JsonObject, headers: Map<String, String>): QqHttpResponse {
            assertEquals("https://u.y.qq.com/cgi-bin/musicu.fcg", url)
            val req = body.getValue("req_0").jsonObject
            assertEquals("music.vkey.GetVkey", req.getValue("module").jsonPrimitive.content)
            assertEquals("UrlGetVkey", req.getValue("method").jsonPrimitive.content)
            val filename = req.getValue("param").jsonObject.getValue("filename").jsonArray.single().jsonPrimitive.content
            val type = QqFileType.entries.single { filename.startsWith(it.prefix) }
            attempted.add(type)
            return QqHttpResponse(200, respond(type))
        }

        suspend fun play(losslessOnly: Boolean = false): QqStreamSource {
            var last: QqApiException? = null
            for (type in QqQualityLadder.forRequest(QqFileType.FLAC, losslessOnly)) {
                try { return client.resolveStream(credential, song, type) }
                catch (e: QqApiException) {
                    if (e.kind != QqErrorKind.NO_PERMISSION) throw e
                    last = e
                }
            }
            throw requireNotNull(last)
        }
    }

    @Test fun successfulResultWithoutUrlIsUnavailableWithoutClaimingVipOrAuthExpiry() = runBlocking {
        for (urlField in listOf("", ",\"purl\":\"\"", ",\"purl\":\" \\t \\n\"", ",\"purl\":null")) {
            val stub = Stub { itemResponse("""{"result":0$urlField}""") }
            val error = runCatching { stub.client.resolveStream(credential, song, QqFileType.FLAC) }.exceptionOrNull() as QqApiException
            assertEquals(QqErrorKind.NO_PERMISSION, error.kind)
            assertEquals(0, error.businessCode)
            assertTrue(error.message!!.contains("当前音质不可用"))
            for (unsupportedClaim in listOf("VIP", "会员", "登录", "过期")) assertFalse(error.message!!.contains(unsupportedClaim))
            assertEquals(listOf(QqFileType.FLAC), stub.attempted)
        }
    }

    @Test fun unavailableFlacFallsBackTo320AndThen128OnlyAsNeeded() = runBlocking {
        for (playable in listOf(QqFileType.MP3_320, QqFileType.MP3_128)) {
            val stub = Stub { if (it == playable) available(it) else unavailable }
            val source = stub.play()
            assertEquals(playable, source.requestedType)
            assertEquals("MP3", source.actualFormat)
            assertEquals(QqQualityLadder.forRequest(QqFileType.FLAC).take(playable.ordinal + 1), stub.attempted)
        }
    }

    @Test fun losslessOnlyStopsAfterUnavailableFlac() = runBlocking {
        val stub = Stub { if (it == QqFileType.FLAC) unavailable else available(it) }
        assertEquals(QqErrorKind.NO_PERMISSION, (runCatching { stub.play(losslessOnly = true) }.exceptionOrNull() as QqApiException).kind)
        assertEquals(listOf(QqFileType.FLAC), stub.attempted)
    }

    @Test fun validFlacNeedsNoFallbackAndLegacyOverallSuccessStillWorks() = runBlocking {
        val stub = Stub { available(it) }
        assertEquals(QqFileType.FLAC, stub.play().requestedType)
        assertEquals(listOf(QqFileType.FLAC), stub.attempted)
        val overall = Stub { response("""{"result":0,"midurlinfo":[{"purl":""}]}""") }
        val error = runCatching { overall.play(losslessOnly = true) }.exceptionOrNull() as QqApiException
        assertEquals(QqErrorKind.NO_PERMISSION, error.kind)
        assertEquals(0, error.businessCode)
    }

    @Test fun vkeyFailureAndOtherNonzeroResultsNeverBecomeEmptyUrlFallback() = runBlocking {
        // 104004 means VKey retrieval failure in the pinned upstream model, not quality unavailability.
        for (code in listOf(104004, 1000, 104400, 100001, 500, -1)) {
            for (body in listOf(itemResponse("""{"result":$code,"purl":""}"""),
                response("""{"result":$code,"midurlinfo":[{"result":0,"purl":""}]}"""))) {
                val stub = Stub { body }
                val error = runCatching { stub.play() }.exceptionOrNull() as QqApiException
                assertEquals(QqErrorKind.SERVER, error.kind)
                assertEquals(code, error.businessCode)
                assertEquals(listOf(QqFileType.FLAC), stub.attempted)
            }
        }
    }

    @Test fun outerAuthRateLimitAndServerFailuresRemainTerminal() = runBlocking {
        for ((code, kind) in mapOf(1000 to QqErrorKind.AUTH_EXPIRED, 104400 to QqErrorKind.AUTH_EXPIRED,
            100001 to QqErrorKind.RATE_LIMITED, 500 to QqErrorKind.SERVER)) {
            for (body in listOf("""{"code":$code}""", """{"code":0,"req_0":{"code":$code,"data":{"midurlinfo":[{"result":0,"purl":""}]}}}""")) {
                val stub = Stub { body }
                val error = runCatching { stub.play() }.exceptionOrNull() as QqApiException
                assertEquals(kind, error.kind)
                assertEquals(code, error.businessCode)
                assertEquals(listOf(QqFileType.FLAC), stub.attempted)
            }
        }
    }

    @Test fun networkTimeoutAndCancellationDoNotTryAnotherQuality() = runBlocking {
        for (failure in listOf(QqApiException(QqErrorKind.NETWORK, message = "Synthetic network failure"),
            QqApiException(QqErrorKind.TIMEOUT, message = "Synthetic timeout"), CancellationException("Synthetic cancellation"))) {
            val stub = Stub { throw failure }
            assertSame(failure, runCatching { stub.play() }.exceptionOrNull())
            assertEquals(listOf(QqFileType.FLAC), stub.attempted)
        }
    }

    @Test fun malformedStatusOrPayloadCannotMasqueradeAsQualityUnavailability() = runBlocking {
        for (data in listOf("{}", """{"midurlinfo":[]}""", """{"midurlinfo":[null]}""",
            """{"midurlinfo":[{"purl":""}]}""", """{"result":0,"midurlinfo":[{"result":null,"purl":""}]}""",
            """{"midurlinfo":[{"result":4294967296,"purl":""}]}""",
            """{"midurlinfo":[{"result":"invalid","purl":""}]}""",
            """{"result":false,"midurlinfo":[{"result":0,"purl":""}]}""",
            """{"midurlinfo":[{"result":0,"purl":{}}]}""", """{"midurlinfo":[{"result":0,"purl":false}]}""")) {
            val stub = Stub { response(data) }
            assertEquals(QqErrorKind.PROTOCOL_CHANGED, (runCatching { stub.play() }.exceptionOrNull() as QqApiException).kind)
            assertEquals(listOf(QqFileType.FLAC), stub.attempted)
        }
    }
}
