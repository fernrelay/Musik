package com.qingyin.qqmusic
import org.junit.Assert.*
import org.junit.Test

class QqStreamUrlTest {
    @Test fun nativeCleartextIpIsNotTheHttpsHost() {
        assertEquals("https://isure.stream.qqmusic.qq.com",
            QqStreamUrl.cdnRoot(listOf("http://118.116.5.164/")))
        assertEquals("https://ws.stream.qqmusic.qq.com",
            QqStreamUrl.cdnRoot(listOf("http://118.116.5.164/", "https://ws.stream.qqmusic.qq.com/")))
    }
    @Test fun signedPurlBytesArePreserved() {
        val url = "https://isure.stream.qqmusic.qq.com/F000file.flac?guid=upstream&vkey=a%2Bb%3D&uin=99&x=1"
        assertEquals(url, QqStreamUrl.authorized(url, "other-key", "other-guid", "100"))
    }
    @Test fun onlyMissingFieldsAddedAndHttpUpgraded() {
        val url = QqStreamUrl.authorized("http://isure.stream.qqmusic.qq.com/a.mp3?guid=existing", "k", "new", "99")
        assertTrue(url.startsWith("https://"))
        assertEquals(1, Regex("guid=").findAll(url).count())
        assertTrue(url.contains("guid=existing"))
    }
    @Test(expected = IllegalArgumentException::class) fun thirdPartyHostRejected() {
        QqStreamUrl.authorized("https://qq.com.example.org/a?x=1", "key", "g", "u")
    }
    @Test(expected = QqApiException::class) fun noTicketRejected() {
        QqStreamUrl.authorized("https://isure.stream.qqmusic.qq.com/a", "", "g", "u")
    }
}
