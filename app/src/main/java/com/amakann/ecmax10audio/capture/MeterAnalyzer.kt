package com.amakann.ecmax10audio.capture

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Peak / RMS level analysis for interleaved float PCM in [-1, 1].
 */
class MeterAnalyzer(private val channelCount: Int) {

    private val peaks = FloatArray(channelCount)
    private val rmsAccum = DoubleArray(channelCount)
    private val rmsCount = IntArray(channelCount)

    fun reset() {
        peaks.fill(0f)
        rmsAccum.fill(0.0)
        rmsCount.fill(0)
    }

    fun processInterleavedFloat(samples: FloatArray, frameCount: Int) {
        val ch = channelCount
        for (frame in 0 until frameCount) {
            val base = frame * ch
            for (c in 0 until ch) {
                val s = samples[base + c]
                val a = abs(s)
                if (a > peaks[c]) peaks[c] = a
                rmsAccum[c] += (s * s).toDouble()
                rmsCount[c]++
            }
        }
    }

    /** Returns peak levels in dBFS (clamped to [-60, 0]). */
    fun peakDb(): FloatArray {
        return FloatArray(channelCount) { c ->
            val p = peaks[c]
            peaks[c] *= 0.92f // slow decay for UI
            if (p <= 1e-6f) -60f else max(-60f, (20f * log10(p)))
        }
    }

    fun rmsDb(): FloatArray {
        return FloatArray(channelCount) { c ->
            val n = rmsCount[c]
            if (n == 0) return@FloatArray -60f
            val rms = sqrt(rmsAccum[c] / n).toFloat()
            rmsAccum[c] = 0.0
            rmsCount[c] = 0
            if (rms <= 1e-6f) -60f else max(-60f, (20f * log10(rms)))
        }
    }
}
