package com.lrlr.digphotocheck.vision

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Parity checks of the Kotlin port against scan-K's Python scale.py (OpenCV). Run only where the experiment files exist
 * (the dev Mac); skipped elsewhere.
 *  1. the 108 scan-K photos: present/absent vs results.json, and whether the tilted branch fires (app-mvp/scale-tilt/py_ref.json);
 *  2. LSD long lines on those photos vs Python's tilted_lines() (py_ref.json);
 *  3. a synthetic tilted set: the photos with a labelled scale rotated by 20° and 35° (lossless gray PNGs, identical
 *     pixels for both sides; app-mvp/scale-tilt/py_rot.py) — present/absent and tilted-branch detections vs Python.
 * Resizing of the original photos differs slightly (Java area averaging vs cv2 INTER_AREA); the rotated set does not.
 */
class ScaleDetectorParityTest {
    private val root = File(System.getProperty("user.home"), "LRLRProject")
    private val results = File(root, "chatgpt-review/experiments/scan-K/results.json")
    private val photos = File(root, "nano-probe/bulk/set")
    private val tilt = File(root, "chatgpt-review/experiments/app-mvp/scale-tilt")

    private fun gray800(f: File): Triple<FloatArray, Int, Int> {
        val img = ImageIO.read(f)
        val s = 800.0 / maxOf(img.width, img.height)
        val w = Math.round(img.width * s).toInt(); val h = Math.round(img.height * s).toInt()
        val small = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        small.graphics.drawImage(img.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING), 0, 0, null)
        val g = FloatArray(w * h) { val c = small.getRGB(it % w, it / w); 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255) }
        return Triple(g, w, h)
    }

    @Test fun matchesPythonOnScanKPhotos() {
        assumeTrue(results.exists() && photos.isDirectory)
        val per = JSONObject(results.readText()).getJSONObject("per_photo").getJSONObject("scale")
        val ref = File(tilt, "py_ref.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) }
        var same = 0; var n = 0; val diff = ArrayList<String>()
        var tiltSame = 0; var tiltPy = 0; var tiltKt = 0
        var linesPy = 0; var linesMatched = 0; var linesKt = 0
        var ms = 0L
        for (name in per.keys().asSequence().sorted()) {
            val f = File(photos, name); if (!f.exists()) continue
            val py = per.getJSONObject(name).getBoolean("classical")
            val (g, w, h) = gray800(f)
            val r = ScaleDetector.detect(g, w, h)
            ms += r.ms
            n++; if (r.present == py) same++ else diff += "$name py=$py kt=${r.present}"
            val pr = ref?.optJSONObject(name) ?: continue
            val pyTilt = pr.getInt("tilt_n") > 0
            if (pyTilt) tiltPy++; if (r.tiltedN > 0) tiltKt++; if (pyTilt == (r.tiltedN > 0)) tiltSame++
            // long lines: a Python line is matched if a Kotlin line has a similar angle (<= 3°), its midpoint lies within
            // 6 px of the Python line, and they overlap by >= 50% of the shorter one
            val kl = ScaleDetector.tiltedLines(g, w, h)
            val pl = pr.getJSONArray("lines")
            linesKt += kl.size; linesPy += pl.length()
            for (i in 0 until pl.length()) {
                val a = pl.getJSONArray(i).let { j -> DoubleArray(4) { j.getDouble(it) } }
                if (kl.any { lineMatch(a, it) }) linesMatched++
            }
        }
        println("scan-K 108: present parity $same/$n; differences: $diff; mean detect ${ms / maxOf(n, 1)} ms (JVM)")
        println("scan-K 108: tilted branch fires py=$tiltPy kt=$tiltKt, same decision $tiltSame/$n")
        println("scan-K 108: long lines py=$linesPy kt=$linesKt, py lines matched by kt $linesMatched")
        assertTrue("parity too low: $same/$n", n == 0 || same >= n * 0.85)
    }

    @Test fun matchesPythonOnRotatedSet() {
        val ref = File(tilt, "py_rot.json"); val dir = File(tilt, "rotated")
        assumeTrue(ref.exists() && dir.isDirectory)
        val j = JSONObject(ref.readText())
        var n = 0; var same = 0; var tiltSame = 0; var pyPresent = 0; var ktPresent = 0; var pyTiltOnly = 0; var ktTiltOnlyHit = 0
        var boxOverlap = 0; var bothTilt = 0
        val diff = ArrayList<String>()
        val lines = File(tilt, "py_rot_lines.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) }
        var linesPy = 0; var linesKt = 0; var linesMatched = 0
        for (name in j.keys().asSequence().sorted()) {
            val img = ImageIO.read(File(dir, name)); val w = img.width; val h = img.height
            val ras = img.raster
            val g = FloatArray(w * h) { ras.getSample(it % w, it / w, 0).toFloat() }
            val r = ScaleDetector.detect(g, w, h)
            lines?.optJSONArray(name)?.let { pl ->
                val kl = ScaleDetector.tiltedLines(g, w, h); linesKt += kl.size; linesPy += pl.length()
                for (i in 0 until pl.length()) { val a = pl.getJSONArray(i).let { x -> DoubleArray(4) { x.getDouble(it) } }; if (kl.any { lineMatch(a, it) }) linesMatched++ }
            }
            val p = j.getJSONObject(name)
            val py = p.getBoolean("present"); val pyT = p.getInt("tilt_n") > 0
            n++; if (py) pyPresent++; if (r.present) ktPresent++
            if (py == r.present) same++ else diff += "$name py=$py kt=${r.present}"
            if (pyT == (r.tiltedN > 0)) tiltSame++
            if (pyT && p.getInt("axis_n") == 0) { pyTiltOnly++; if (r.present) ktTiltOnlyHit++ }
            if (py && r.present && pyT && r.tiltedN > 0) {
                bothTilt++
                val pb = p.getJSONArray("box").let { a -> IntArray(4) { a.getInt(it) } }
                if (iou(pb, r.box!!) >= 0.5) boxOverlap++
            }
        }
        println("rotated $n: present parity $same/$n (py present $pyPresent, kt present $ktPresent); differences: $diff")
        println("rotated $n: tilted branch same decision $tiltSame/$n; py tilted-only finds $pyTiltOnly, kt also finds $ktTiltOnlyHit; scale box IoU>=0.5 $boxOverlap/$bothTilt")
        println("rotated $n: long lines py=$linesPy kt=$linesKt, py lines matched by kt $linesMatched")
        assertTrue("rotated parity too low: $same/$n", same >= n * 0.85)
    }

    private fun lineMatch(a: DoubleArray, b: DoubleArray): Boolean {
        fun ang(l: DoubleArray) = Math.toDegrees(atan2(l[3] - l[1], l[2] - l[0])).let { ((it % 180) + 180) % 180 }
        val d = abs(ang(a) - ang(b)).let { minOf(it, 180 - it) }
        if (d > 3) return false
        val len = hypot(a[2] - a[0], a[3] - a[1]); val ux = (a[2] - a[0]) / len; val uy = (a[3] - a[1]) / len
        val mx = (b[0] + b[2]) / 2 - a[0]; val my = (b[1] + b[3]) / 2 - a[1]
        if (abs(-mx * uy + my * ux) > 6) return false
        val t0 = (b[0] - a[0]) * ux + (b[1] - a[1]) * uy; val t1 = (b[2] - a[0]) * ux + (b[3] - a[1]) * uy
        val ov = minOf(len, maxOf(t0, t1)) - maxOf(0.0, minOf(t0, t1))
        return ov >= 0.5 * minOf(len, abs(t1 - t0))
    }

    private fun iou(a: IntArray, b: IntArray): Double {
        val iy = maxOf(0, minOf(a[2], b[2]) - maxOf(a[0], b[0])); val ix = maxOf(0, minOf(a[3], b[3]) - maxOf(a[1], b[1]))
        val inter = ix.toDouble() * iy
        val u = (a[2] - a[0]).toDouble() * (a[3] - a[1]) + (b[2] - b[0]).toDouble() * (b[3] - b[1]) - inter
        return if (u <= 0) 0.0 else inter / u
    }
}
