package com.qingyin.a306player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerSettingsTest {
    @Test
    fun exposesSonyStyleTenBandFrequenciesAndConservativeIe300Reference() {
        assertEquals(10, EqualizerSettings.FREQUENCIES_HZ.size)
        assertEquals(31, EqualizerSettings.FREQUENCIES_HZ.first())
        assertEquals(16_000, EqualizerSettings.FREQUENCIES_HZ.last())
        assertEquals(10, EqualizerSettings.IE300_REFERENCE_MB.size)
        assertTrue(EqualizerSettings.IE300_REFERENCE_MB.all { it in -1_200..1_200 })
    }
}
