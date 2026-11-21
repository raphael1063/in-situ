package com.lrlr.digphotocheck.vision

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Port of OpenCV modules/imgproc/src/lsd.cpp (Apache License 2.0, Copyright (C) 2000-2022 Intel Corporation, OpenCV
 * Foundation and contributors). LSD algorithm: R. Grompone von Gioi et al., "LSD: a Line Segment Detector", IPOL 2012.
 * See NOTICE.
 */

/**
 * Line segment detector without OpenCV: a port of OpenCV's `createLineSegmentDetector(LSD_REFINE_STD)` with its default
 * parameters (scale 0.8, sigma_scale 0.6, quant 2, ang_th 22.5°, density_th 0.7, 1024 bins), which is what
 * experiments/scan-K/scale.py uses for tilted scales.
 *
 * Steps as in OpenCV lsd.cpp: Gaussian blur + 0.8× resize (8-bit), 2×2 gradient, pixels pseudo-ordered by gradient
 * norm, region growing on level-line angle, rectangle fit by inertia, density refinement (tighter angle, then smaller
 * radius). REFINE_STD does not compute the NFA, so there is no a-contrario validation step to port.
 * Known differences: OpenCV's fixed-point blur/resize rounding, fastAtan2 (~0.3° error) and its unstable sort within a
 * gradient bin. They move individual short segments slightly; the long merged lines scale.py uses are what is validated
 * (ScaleDetectorParityTest).
 */
object LineSegments {
    private const val SCALE = 0.8
    private const val SIGMA_SCALE = 0.6
    private const val QUANT = 2.0
    private const val ANG_TH = 22.5
    private const val DENSITY_TH = 0.7
    private const val N_BINS = 1024
    private const val NOTDEF = -1024.0
    private const val TWO_PI = 2 * PI
    private const val THREE_HALF_PI = 1.5 * PI

    /** [g] row-major gray 0-255 (truncated to 8 bit like `astype(uint8)`). Returns segments [x1, y1, x2, y2, width] in input pixels. */
    fun detect(g: FloatArray, w: Int, h: Int): List<DoubleArray> {
        val src = IntArray(w * h) { g[it].toInt().coerceIn(0, 255) }
        val blurred = gaussianBlur(src, w, h)
        val sw = (w * SCALE).roundToInt(); val sh = (h * SCALE).roundToInt()
        val img = resizeLinear(blurred, w, h, sw, sh)
        return Lsd(img, sw, sh).run()
    }

    // ---- 8-bit Gaussian blur, kernel 1 + 2*ceil(sigma*sqrt(2*3*ln10)), BORDER_REFLECT_101 ----
    private fun gaussianBlur(src: IntArray, w: Int, h: Int): IntArray {
        val sigma = SIGMA_SCALE / SCALE
        val half = kotlin.math.ceil(sigma * sqrt(2 * 3.0 * ln(10.0))).toInt()
        val k = DoubleArray(2 * half + 1) { exp(-((it - half) * (it - half)) / (2 * sigma * sigma)) }
        val ks = k.sum(); for (i in k.indices) k[i] /= ks
        fun refl(i: Int, n: Int): Int { var j = i; if (n == 1) return 0; while (j < 0 || j >= n) j = if (j < 0) -j else 2 * n - 2 - j; return j }
        val tmp = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0.0; for (i in k.indices) s += k[i] * src[y * w + refl(x + i - half, w)]; tmp[y * w + x] = s
        }
        return IntArray(w * h) { idx ->
            val y = idx / w; val x = idx % w
            var s = 0.0; for (i in k.indices) s += k[i] * tmp[refl(y + i - half, h) * w + x]
            s.roundToInt().coerceIn(0, 255)
        }
    }

    // ---- resize(INTER_LINEAR_EXACT): half-pixel centres, clamped borders, rounded to 8 bit ----
    private fun resizeLinear(src: IntArray, w: Int, h: Int, dw: Int, dh: Int): IntArray {
        val inv = 1 / SCALE
        val x0 = IntArray(dw); val fxa = DoubleArray(dw)
        for (dx in 0 until dw) {
            val sx = (dx + 0.5) * inv - 0.5; var ix = floor(sx).toInt(); var f = sx - ix
            if (ix < 0) { ix = 0; f = 0.0 }; if (ix >= w - 1) { ix = w - 1; f = 0.0 }
            x0[dx] = ix; fxa[dx] = f
        }
        val out = IntArray(dw * dh)
        for (dy in 0 until dh) {
            val sy = (dy + 0.5) * inv - 0.5; var iy = floor(sy).toInt(); var fy = sy - iy
            if (iy < 0) { iy = 0; fy = 0.0 }; if (iy >= h - 1) { iy = h - 1; fy = 0.0 }
            val iy1 = min(iy + 1, h - 1)
            for (dx in 0 until dw) {
                val ix = x0[dx]; val ix1 = min(ix + 1, w - 1); val fx = fxa[dx]
                val top = src[iy * w + ix] * (1 - fx) + src[iy * w + ix1] * fx
                val bot = src[iy1 * w + ix] * (1 - fx) + src[iy1 * w + ix1] * fx
                out[dy * dw + dx] = (top * (1 - fy) + bot * fy).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    private class Pt(val x: Int, val y: Int, val angle: Double, val modgrad: Double)
    private class Rect(var x1: Double, var y1: Double, var x2: Double, var y2: Double, var width: Double)

    private class Lsd(private val img: IntArray, private val w: Int, private val h: Int) {
        private val prec = PI * ANG_TH / 180
        private val p = ANG_TH / 180
        private val angles = DoubleArray(w * h)
        private val modgrad = DoubleArray(w * h)
        private val used = BooleanArray(w * h)

        fun run(): List<DoubleArray> {
            val rho = QUANT / sin(prec)
            // ll_angle
            var maxGrad = -1.0
            for (i in 0 until w * h) angles[i] = NOTDEF
            for (y in 0 until h - 1) for (x in 0 until w - 1) {
                val a = y * w + x
                val da = img[a + w + 1] - img[a]; val bc = img[a + 1] - img[a + w]
                val gx = da + bc; val gy = da - bc
                val norm = sqrt((gx * gx + gy * gy) / 4.0)
                modgrad[a] = norm
                if (norm > rho) {
                    var ang = atan2(gx.toDouble(), -gy.toDouble()); if (ang < 0) ang += TWO_PI // fastAtan2 range [0, 2π)
                    angles[a] = ang
                    if (norm > maxGrad) maxGrad = norm
                }
            }
            val binCoef = if (maxGrad > 0) (N_BINS - 1) / maxGrad else 0.0
            // pseudo-order by gradient bin, highest first (stable within a bin: row-major)
            val counts = IntArray(N_BINS)
            val binOf = IntArray(w * h) { -1 }
            for (y in 0 until h - 1) for (x in 0 until w - 1) {
                val a = y * w + x; val b = min(N_BINS - 1, (modgrad[a] * binCoef).toInt()); binOf[a] = b; counts[b]++
            }
            val startAt = IntArray(N_BINS); var acc = 0
            for (b in N_BINS - 1 downTo 0) { startAt[b] = acc; acc += counts[b] }
            val order = IntArray(acc)
            for (a in 0 until w * h) { val b = binOf[a]; if (b >= 0) order[startAt[b]++] = a }

            val logNT = 5 * (log10(w.toDouble()) + log10(h.toDouble())) / 2 + log10(11.0)
            val minRegSize = (-logNT / log10(p)).toInt()
            val out = ArrayList<DoubleArray>()
            for (a in order) {
                if (used[a] || angles[a] == NOTDEF) continue
                val reg = ArrayList<Pt>()
                var regAngle = regionGrow(a % w, a / w, reg, prec)
                if (reg.size < minRegSize) continue
                val rec = region2rect(reg, regAngle)
                // refine (LSD_REFINE_STD)
                var density = reg.size / (dist(rec.x1, rec.y1, rec.x2, rec.y2) * rec.width)
                var ok = true
                var r = rec
                if (density < DENSITY_TH) {
                    val xc = reg[0].x.toDouble(); val yc = reg[0].y.toDouble(); val angC = reg[0].angle
                    var sum = 0.0; var sSum = 0.0; var n = 0
                    for (q in reg) {
                        used[q.y * w + q.x] = false
                        if (dist(xc, yc, q.x.toDouble(), q.y.toDouble()) < r.width) {
                            val d = angleDiffSigned(q.angle, angC); sum += d; sSum += d * d; n++
                        }
                    }
                    val mean = sum / n
                    val tau = 2.0 * sqrt((sSum - 2.0 * mean * sum) / n + mean * mean)
                    val seedX = reg[0].x; val seedY = reg[0].y
                    reg.clear()
                    regAngle = regionGrow(seedX, seedY, reg, tau)
                    if (reg.size < 2) ok = false
                    else {
                        r = region2rect(reg, regAngle)
                        density = reg.size / (dist(r.x1, r.y1, r.x2, r.y2) * r.width)
                        if (density < DENSITY_TH) {
                            // reduce_region_radius
                            val cx = reg[0].x.toDouble(); val cy = reg[0].y.toDouble()
                            var radSq = max(distSq(cx, cy, r.x1, r.y1), distSq(cx, cy, r.x2, r.y2))
                            while (density < DENSITY_TH) {
                                radSq *= 0.75 * 0.75
                                var i = 0
                                while (i < reg.size) {
                                    val q = reg[i]
                                    if (distSq(cx, cy, q.x.toDouble(), q.y.toDouble()) > radSq) {
                                        used[q.y * w + q.x] = false
                                        reg[i] = reg[reg.size - 1]; reg.removeAt(reg.size - 1)
                                    } else i++
                                }
                                if (reg.size < 2) { ok = false; break }
                                r = region2rect(reg, regAngle)
                                density = reg.size / (dist(r.x1, r.y1, r.x2, r.y2) * r.width)
                            }
                        }
                    }
                }
                if (!ok) continue
                out += doubleArrayOf((r.x1 + 0.5) / SCALE, (r.y1 + 0.5) / SCALE, (r.x2 + 0.5) / SCALE, (r.y2 + 0.5) / SCALE, r.width / SCALE)
            }
            return out
        }

        private fun aligned(x: Int, y: Int, theta: Double, prec: Double): Boolean {
            if (x < 0 || y < 0 || x >= w || y >= h) return false
            val a = angles[y * w + x]
            if (a == NOTDEF) return false
            var d = abs(theta - a)
            if (d > THREE_HALF_PI) { d -= TWO_PI; if (d < 0) d = -d }
            return d <= prec
        }

        /** Returns the region angle; [reg] gets the points (seed first). */
        private fun regionGrow(sx: Int, sy: Int, reg: ArrayList<Pt>, prec: Double): Double {
            var regAngle = angles[sy * w + sx]
            reg += Pt(sx, sy, regAngle, modgrad[sy * w + sx])
            var sumdx = cos(regAngle); var sumdy = sin(regAngle)
            used[sy * w + sx] = true
            var i = 0
            while (i < reg.size) {
                val rp = reg[i]
                for (yy in max(rp.y - 1, 0)..min(rp.y + 1, h - 1)) for (xx in max(rp.x - 1, 0)..min(rp.x + 1, w - 1)) {
                    val a = yy * w + xx
                    if (!used[a] && aligned(xx, yy, regAngle, prec)) {
                        used[a] = true
                        val ang = angles[a]
                        reg += Pt(xx, yy, ang, modgrad[a])
                        sumdx += cos(ang); sumdy += sin(ang)
                        regAngle = atan2(sumdy, sumdx).let { if (it < 0) it + TWO_PI else it }
                    }
                }
                i++
            }
            return regAngle
        }

        private fun region2rect(reg: List<Pt>, regAngle: Double): Rect {
            var x = 0.0; var y = 0.0; var sum = 0.0
            for (q in reg) { x += q.x * q.modgrad; y += q.y * q.modgrad; sum += q.modgrad }
            x /= sum; y /= sum
            // get_theta: inertia matrix, smallest eigenvalue
            var ixx = 0.0; var iyy = 0.0; var ixy = 0.0
            for (q in reg) { val rx = q.x - x; val ry = q.y - y; ixx += ry * ry * q.modgrad; iyy += rx * rx * q.modgrad; ixy -= rx * ry * q.modgrad }
            val lambda = 0.5 * (ixx + iyy - sqrt((ixx - iyy) * (ixx - iyy) + 4.0 * ixy * ixy))
            var theta = if (abs(ixx) > abs(iyy)) atan2(lambda - ixx, ixy) else atan2(ixy, lambda - iyy)
            if (theta < 0) theta += TWO_PI
            if (abs(angleDiffSigned(theta, regAngle)) > prec) theta += PI
            val dx = cos(theta); val dy = sin(theta)
            var lMin = 0.0; var lMax = 0.0; var wMin = 0.0; var wMax = 0.0
            for (q in reg) {
                val rdx = q.x - x; val rdy = q.y - y
                val l = rdx * dx + rdy * dy; val ww = -rdx * dy + rdy * dx
                if (l > lMax) lMax = l else if (l < lMin) lMin = l
                if (ww > wMax) wMax = ww else if (ww < wMin) wMin = ww
            }
            return Rect(x + lMin * dx, y + lMin * dy, x + lMax * dx, y + lMax * dy, max(1.0, wMax - wMin))
        }
    }

    private fun angleDiffSigned(a0: Double, b: Double): Double {
        var a = a0 - b
        while (a <= -PI) a += TWO_PI
        while (a > PI) a -= TWO_PI
        return a
    }

    private fun dist(x1: Double, y1: Double, x2: Double, y2: Double) = sqrt(distSq(x1, y1, x2, y2))
    private fun distSq(x1: Double, y1: Double, x2: Double, y2: Double) = (x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1)
}
