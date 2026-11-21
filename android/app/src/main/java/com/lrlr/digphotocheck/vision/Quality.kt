package com.lrlr.digphotocheck.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max

/**
 * Cheap image-quality features from experiments/scan-K/quality.py (guidance only, not a verdict):
 * variance of the Laplacian (focus) and mean brightness + bright clipping (dark).
 * Thresholds are the scan-K TUNE values at an 800 px long side.
 */
object Quality {
    const val BLUR_LAPVAR = 30.0
    const val DARK_MEAN = 45.0
    const val DARK_CLIP_HI = 0.02

    /**
     * Saved-photo thresholds, fitted on 463 archive photos (accuracy/README). The live-preview ones above stay as they
     * were. Dark: 1 → 22 of 37 dark or backlit photos, 0 → 1 false alarm of 426 (most dark examples are one site's
     * storeroom series, so this is a first fit). Blur: whole photo and its centre both soft, 9 → 17 of 26, 2 → 3 of 437.
     */
    const val SAVED_DARK_MEAN = 70.0
    const val SAVED_BLUR_LAPVAR = 80.0

    /** Features of the centre half of the image, where the subject usually is. */
    fun centre(g: FloatArray, w: Int, h: Int): Features {
        val cw = w / 2; val ch = h / 2
        return features(FloatArray(cw * ch) { k -> g[(k / cw + h / 4) * w + (k % cw + w / 4)] }, cw, ch)
    }

    data class Features(val lapVar: Double, val mean: Double, val clipHi: Double) {
        val blurry get() = lapVar < BLUR_LAPVAR
        val dark get() = mean < DARK_MEAN && clipHi < DARK_CLIP_HI
    }

    /** cv2.Laplacian (ksize 1: 4-neighbour kernel, reflect-101 border) variance, mean gray and share of pixels >= 250. */
    fun features(g: FloatArray, w: Int, h: Int): Features {
        var sum = 0.0; var hi = 0
        for (v in g) { sum += v; if (v >= 250f) hi++ }
        var ls = 0.0; var ls2 = 0.0
        for (y in 0 until h) {
            val ym = if (y == 0) 1 else y - 1; val yp = if (y == h - 1) h - 2 else y + 1
            for (x in 0 until w) {
                val xm = if (x == 0) 1 else x - 1; val xp = if (x == w - 1) w - 2 else x + 1
                val l = (g[ym * w + x] + g[yp * w + x] + g[y * w + xm] + g[y * w + xp] - 4 * g[y * w + x]).toDouble()
                ls += l; ls2 += l * l
            }
        }
        val n = (w * h).toDouble()
        val mean = ls / n
        return Features(ls2 / n - mean * mean, sum / n, hi / n)
    }
}

/** Gray-image helpers shared by the live analyzer and the saved-photo checks. */
object Gray {
    /** Contrast stretch (1% clip per channel) then a gamma lift by how dim the photo is; a copy for the model only. */
    fun lift(src: android.graphics.Bitmap, mean: Double): android.graphics.Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val lo = IntArray(3); val hi = IntArray(3)
        for (ch in 0 until 3) {
            val hist = IntArray(256); val sh = 16 - ch * 8
            for (c in px) hist[(c shr sh) and 255]++
            val cut = px.size / 100
            var a = 0; var s = 0; while (a < 255 && s + hist[a] <= cut) { s += hist[a]; a++ }
            var b = 255; s = 0; while (b > 0 && s + hist[b] <= cut) { s += hist[b]; b-- }
            lo[ch] = a; hi[ch] = maxOf(b, a + 1)
        }
        val g = 1.0 / (mean / 110.0).coerceIn(0.4, 1.0)
        val lut = Array(3) { ch -> IntArray(256) { v ->
            val x = ((v - lo[ch]).toDouble() / (hi[ch] - lo[ch])).coerceIn(0.0, 1.0)
            (255 * Math.pow(x, 1 / g)).toInt().coerceIn(0, 255)
        } }
        for (i in px.indices) {
            val c = px[i]
            px[i] = (c and 0xFF000000.toInt()) or (lut[0][(c shr 16) and 255] shl 16) or (lut[1][(c shr 8) and 255] shl 8) or lut[2][c and 255]
        }
        return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    class Image(val px: FloatArray, val w: Int, val h: Int)

    /** Decodes a JPEG upright (EXIF rotation applied) with its long side close to [longSide]. */
    fun decodeUpright(file: File, longSide: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= longSide) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        val s = longSide / max(bmp.width, bmp.height).toFloat()
        val m = Matrix()
        val deg = ExifInterface(file.absolutePath).rotationDegrees
        if (s < 1f) m.postScale(s, s)
        if (deg != 0) m.postRotate(deg.toFloat())
        return if (m.isIdentity) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    fun fromBitmap(b: Bitmap): Image {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        return Image(FloatArray(w * h) { val c = px[it]; 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255) }, w, h)
    }

    /** Luma plane (camera Y) box-downsampled by an integer factor so the long side is <= [maxLong]. */
    fun fromLuma(buf: java.nio.ByteBuffer, rowStride: Int, w: Int, h: Int, maxLong: Int): Image {
        val f = max(1, (max(w, h) + maxLong - 1) / maxLong)
        val ow = w / f; val oh = h / f
        val out = FloatArray(ow * oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            var s = 0
            for (dy in 0 until f) { val base = (y * f + dy) * rowStride + x * f; for (dx in 0 until f) s += buf.get(base + dx).toInt() and 255 }
            out[y * ow + x] = s / (f * f).toFloat()
        }
        return Image(out, ow, oh)
    }
}
