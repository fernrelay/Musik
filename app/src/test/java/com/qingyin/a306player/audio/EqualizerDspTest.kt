package com.qingyin.a306player.audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class EqualizerDspTest {
    @Test fun flatIsBitExactAndHasNoAttenuation() {
        val dsp=EqualizerDsp(192000,2,IntArray(10))
        assertTrue(dsp.bypass)
        for(i in -8388608..8388607 step 7919) {
            val input=i/8388608f
            assertEquals(input.toRawBits(),dsp.process(input,0).toRawBits())
        }
    }
    @Test fun channelsNeverLeakIntoEachOther() {
        val dsp=EqualizerDsp(192000,2,EqualizerSettings.IE300_REFERENCE_MB)
        repeat(100000) { i ->
            dsp.process(if(i==0) 1f else 0f,0)
            assertEquals(0f,dsp.process(0f,1),0f)
        }
    }
    @Test fun oneBandHasExpectedCenterGainAtAllLibraryRates() {
        for(rate in intArrayOf(44100,48000,96000,192000)) {
            val bands=IntArray(10);bands[5]=-600
            val dsp=EqualizerDsp(rate,1,bands)
            var powerIn=0.0;var powerOut=0.0
            repeat(rate) { i ->
                val input=(0.5*sin(2*PI*1000*i/rate)).toFloat()
                val output=dsp.process(input,0)
                if(i>rate/2) { powerIn+=input*input;powerOut+=output*output }
            }
            assertEquals(-6.0,10*log10(powerOut/powerIn),0.04)
        }
    }
    @Test fun cutOnlyPresetNeedsNoPreamp() {
        val dsp=EqualizerDsp(48000,2,EqualizerSettings.IE300_REFERENCE_MB)
        assertFalse(dsp.bypass)
        assertEquals(0.0,dsp.headroomDb,1e-9)
    }
    @Test fun allBandBoostHeadroomIsBounded() {
        val dsp=EqualizerDsp(48000,2,IntArray(10){1200})
        // Ten overlapping +12 dB bands must not sum into a 126 dB attenuation.
        assertTrue("headroom must stay bounded, was ${dsp.headroomDb}",dsp.headroomDb in 1.0..30.0)
    }
    @Test fun boostIsAttenuatedButNotSilent() {
        val bands=IntArray(10);bands[5]=1200
        val dsp=EqualizerDsp(48000,1,bands)
        var powerOut=0.0
        repeat(48000) { i ->
            val y=dsp.process((0.5*sin(2*PI*1000*i/48000)).toFloat(),0)
            if(i>24000) powerOut+=y*y
        }
        assertTrue("boosted EQ must still produce audio",powerOut>0.0)
        assertTrue("boosted EQ must not clip in this test",dsp.clippedSamples==0L)
    }
    @Test fun boostsAndCutsStayFiniteAndBounded() {
        for(rate in intArrayOf(44100,192000)) for(bands in listOf(IntArray(10){1200},IntArray(10){-1200},EqualizerSettings.IE300_REFERENCE_MB)) {
            val dsp=EqualizerDsp(rate,2,bands)
            repeat(rate) { i ->
                val sample=if(i%31<15) 1f else -1f
                repeat(2) { ch -> val y=dsp.process(sample,ch); assertTrue(y.isFinite() && abs(y)<=1) }
            }
        }
    }
    @Test fun halfScaleSineDoesNotClipWithCutsOrIe300() {
        for (bands in listOf(IntArray(10){-1200},EqualizerSettings.IE300_REFERENCE_MB)) {
            val dsp=EqualizerDsp(48000,1,bands)
            repeat(48000) { i -> dsp.process((0.5*sin(2*PI*1000*i/48000)).toFloat(),0) }
            assertEquals(0L,dsp.clippedSamples)
        }
    }
}
