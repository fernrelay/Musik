package com.qingyin.a306player.ui

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/** One-shot separable Gaussian blur for small backdrop bitmaps. */
object GaussianBlur {
    fun blur(source: Bitmap, radius: Int = 7): Bitmap {
        if (radius <= 0) return source
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val input = IntArray(w * h)
        source.getPixels(input, 0, w, 0, 0, w, h)
        val kernel = FloatArray(radius * 2 + 1)
        val sigma = radius / 2.2f
        var sum = 0f
        for (i in -radius..radius) {
            val value = exp(-(i * i) / (2f * sigma * sigma)) / (sqrt(2f * PI.toFloat()) * sigma)
            kernel[i + radius] = value
            sum += value
        }
        for (i in kernel.indices) kernel[i] /= sum
        val horizontal = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in -radius..radius) {
                    val sx = (x + k).coerceIn(0, w - 1)
                    val c = input[row + sx]
                    val weight = kernel[k + radius]
                    a += ((c ushr 24) and 0xFF) * weight
                    r += ((c ushr 16) and 0xFF) * weight
                    g += ((c ushr 8) and 0xFF) * weight
                    b += (c and 0xFF) * weight
                }
                horizontal[row + x] = pack(a, r, g, b)
            }
        }
        val output = IntArray(w * h)
        for (x in 0 until w) {
            for (y in 0 until h) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in -radius..radius) {
                    val sy = (y + k).coerceIn(0, h - 1)
                    val c = horizontal[sy * w + x]
                    val weight = kernel[k + radius]
                    a += ((c ushr 24) and 0xFF) * weight
                    r += ((c ushr 16) and 0xFF) * weight
                    g += ((c ushr 8) and 0xFF) * weight
                    b += (c and 0xFF) * weight
                }
                output[y * w + x] = pack(a, r, g, b)
            }
        }
        return Bitmap.createBitmap(output, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun pack(a: Float, r: Float, g: Float, b: Float): Int =
        (a.toInt().coerceIn(0, 255) shl 24) or
            (r.toInt().coerceIn(0, 255) shl 16) or
            (g.toInt().coerceIn(0, 255) shl 8) or
            b.toInt().coerceIn(0, 255)

    fun horizontalFade(source: Bitmap, start: Float = .28f, end: Float = .74f): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val t = ((x / (w - 1f)) - start) / (end - start)
                val alpha = (t.coerceIn(0f, 1f) * 255).toInt()
                pixels[row + x] = (pixels[row + x] and 0x00FFFFFF) or (alpha shl 24)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}
