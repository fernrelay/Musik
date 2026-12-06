package com.qingyin.a306player.audio

import kotlin.math.*

/** RBJ peaking filters. Double-precision coefficients/state, separate state per channel.
 * No resampling, loudness normalization, stereo widening or 16-bit intermediate.
 *
 * Preamp is derived from the peak of the actual cascaded response, not from the sum of
 * band gains: summing gains badly over-estimates overlap and used to attenuate even a
 * cut-only preset such as IE300 by 6 dB. A 1 dB safety margin is added only when the
 * cascade actually boosts above 0 dB. */
class EqualizerDsp(val sampleRate: Int, val channels: Int, bandsMb: IntArray) {
    private val filters = bandsMb.mapIndexed { index, gain ->
        val frequency = FREQUENCIES[index]
        if (gain == 0 || frequency >= sampleRate * 0.45) null else Filter(frequency, gain / 100.0)
    }.filterNotNull().toTypedArray()
    val bypass = filters.isEmpty()
    /** Peak gain of the cascade on a 20 Hz–20 kHz log sweep, in dB. */
    val peakGainDb: Double = if (bypass) 0.0 else measurePeakGainDb()
    /** Static attenuation needed to keep the cascade below full scale. */
    val headroomDb: Double = if (peakGainDb > 0.0) peakGainDb + 1.0 else 0.0
    private val preamp = 10.0.pow(-headroomDb / 20.0)
    var clippedSamples: Long = 0
        private set

    fun process(sample: Float, channel: Int): Float {
        if (bypass) return sample
        var value = sample.toDouble() * preamp
        for (filter in filters) value = filter.process(value, channel)
        if (!value.isFinite()) return 0f
        if (abs(value) > 1.0) clippedSamples++
        return value.coerceIn(-1.0, 1.0).toFloat()
    }

    private fun measurePeakGainDb(): Double {
        val limit = min(20_000.0, sampleRate * 0.45)
        var peak = 0.0
        for (step in 0..255) {
            val frequency = 20.0 * 1000.0.pow(step / 255.0)
            if (frequency > limit) break
            val omega = 2 * PI * frequency / sampleRate
            var gainDb = 0.0
            for (filter in filters) gainDb += filter.magnitudeDb(omega)
            if (gainDb.isFinite() && gainDb > peak) peak = gainDb
        }
        return peak
    }

    private inner class Filter(frequency: Double, gainDb: Double) {
        private val a = 10.0.pow(gainDb / 40.0)
        private val omega = 2 * PI * frequency / sampleRate
        private val alpha = sin(omega) / (2 * 1.41421356237)
        private val a0 = 1 + alpha / a
        private val b0 = (1 + alpha * a) / a0
        private val b1 = -2 * cos(omega) / a0
        private val b2 = (1 - alpha * a) / a0
        private val a1 = b1
        private val a2 = (1 - alpha / a) / a0
        private val z1 = DoubleArray(channels)
        private val z2 = DoubleArray(channels)

        fun process(x: Double, channel: Int): Double {
            val y = b0 * x + z1[channel]
            z1[channel] = b1 * x - a1 * y + z2[channel]
            z2[channel] = b2 * x - a2 * y
            return y
        }

        /** |H(e^jw)| of this biquad, in dB. */
        fun magnitudeDb(omega: Double): Double {
            val c1 = cos(omega)
            val s1 = sin(omega)
            val c2 = cos(2 * omega)
            val s2 = sin(2 * omega)
            val nr = b0 + b1 * c1 + b2 * c2
            val ni = -(b1 * s1 + b2 * s2)
            val dr = 1.0 + a1 * c1 + a2 * c2
            val di = -(a1 * s1 + a2 * s2)
            val denominator = dr * dr + di * di
            if (denominator < 1e-20) return 0.0
            return 10 * log10((nr * nr + ni * ni) / denominator)
        }
    }

    companion object {
        val FREQUENCIES = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

        /** Headroom estimate for settings UI; the actual sink may run at another rate. */
        fun estimateHeadroomDb(bandsMb: IntArray, sampleRate: Int = 48_000): Double =
            EqualizerDsp(sampleRate, 2, bandsMb).headroomDb
    }
}
