package com.qingyin.qqmusic

import org.junit.Assert.assertEquals
import org.junit.Test

class QqQualityLadderTest {
    @Test
    fun flacFallsBackTo320Then128() {
        assertEquals(listOf(QqFileType.FLAC, QqFileType.MP3_320, QqFileType.MP3_128), QqQualityLadder.forRequest(QqFileType.FLAC))
    }

    @Test
    fun requestedTierNeverUpgrades() {
        assertEquals(listOf(QqFileType.MP3_320, QqFileType.MP3_128), QqQualityLadder.forRequest(QqFileType.MP3_320))
        assertEquals(listOf(QqFileType.MP3_128), QqQualityLadder.forRequest(QqFileType.MP3_128))
    }

    @Test
    fun losslessOnlyDoesNotFallBack() {
        assertEquals(listOf(QqFileType.FLAC), QqQualityLadder.forRequest(QqFileType.FLAC, losslessOnly = true))
        assertEquals(listOf(QqFileType.MP3_320), QqQualityLadder.forRequest(QqFileType.MP3_320, losslessOnly = true))
    }
}
