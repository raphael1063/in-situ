package com.lrlr.digphotocheck.vision

import kotlin.math.max
import kotlin.math.min

/**
 * Colour check for pattern-detector hits. Scales and ranging rods are painted black/white, red/white or black/yellow;
 * ribs, roof beams, stone courses and brick bonds that also make a striped pattern are mostly earth-coloured.
 */
object ScaleColour {
    /**
     * Fractions of pixels in [box] (0-1000 grid) that are: neutral dark, neutral bright, strong red, strong yellow,
     * and the mean saturation of all pixels. Neutral = saturation < 0.25.
     */
    fun stats(rgb: IntArray, w: Int, h: Int, box: IntArray): DoubleArray {
        val y0 = max(0, box[0] * h / 1000); val x0 = max(0, box[1] * w / 1000)
        val y1 = min(h - 1, box[2] * h / 1000); val x1 = min(w - 1, box[3] * w / 1000)
        var n = 0; var dark = 0; var bright = 0; var red = 0; var yellow = 0; var satSum = 0.0
        for (y in y0..y1) for (x in x0..x1) {
            val c = rgb[y * w + x]
            val r = (c shr 16 and 255) / 255.0; val g = (c shr 8 and 255) / 255.0; val b = (c and 255) / 255.0
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            val sat = if (mx <= 0.0) 0.0 else (mx - mn) / mx
            n++; satSum += sat
            if (sat < 0.25 && mx < 0.30) dark++
            if (sat < 0.25 && mx > 0.70) bright++
            if (sat > 0.45 && mx > 0.35 && r == mx && g < 0.6 * r) red++
            if (sat > 0.45 && mx > 0.45 && b < 0.5 * mx && g > 0.75 * r && r > 0.75 * g) yellow++
        }
        if (n == 0) return DoubleArray(5)
        return doubleArrayOf(dark / n.toDouble(), bright / n.toDouble(), red / n.toDouble(), yellow / n.toDouble(), satSum / n)
    }

    /** Black/white, red/white or black/yellow paint in the hit's box (4% of its pixels each). */
    fun isMarker(st: DoubleArray): Boolean {
        val (dark, bright, red) = st; val yellow = st[3]
        return (dark >= 0.04 && bright >= 0.04) || (red >= 0.04 && bright >= 0.04) || (dark >= 0.04 && yellow >= 0.04)
    }

    /**
     * Post-capture scale check: pattern detector on a 1600 px copy, keeping only hits painted like a scale.
     * Measured on 205 archive photos (accuracy/README): 800 px without colour 25/128 scales found, 6/77 false alarms;
     * 1600 px with colour 33/128 found, 3/77 false alarms.
     */
    fun detect(bmp: android.graphics.Bitmap): ScaleDetector.Result {
        val w = bmp.width; val h = bmp.height
        val rgb = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        val g = FloatArray(w * h) { k -> val c = rgb[k]; 0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255) }
        val raw = ScaleDetector.detect(g, w, h, ScaleDetector.Params().scaledTo(max(w, h)))
        val hits = raw.hits.filter { isMarker(stats(rgb, w, h, it.second)) }
        val box = hits.maxByOrNull { (_, b) -> max(b[2] - b[0], b[3] - b[1]) }?.second
        return raw.copy(present = hits.isNotEmpty(), box = box, n = hits.size, kinds = hits.map { it.first }.toSet(), hits = hits)
    }
}
