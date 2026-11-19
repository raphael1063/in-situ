package com.lrlr.digphotocheck.vision

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Kotlin port of experiments/scan-K/scale.py (classical scale-bar / ruler detector, no ML).
 *
 * Along every image row and column we look for a "chain": >= MIN_RUNS alternating flat light/dark runs with regular
 * lengths and high contrast (block bar), or a stretch with strong short-period autocorrelation (ruler ticks).
 * A chain only counts if it repeats on >= MIN_STACK adjacent parallel lines.
 *
 * Tilted scales: [LineSegments] (OpenCV-free LSD port) segments are merged into long straight lines exactly as in
 * scale.py's tilted_lines(); along each line tilted 8–82° we scan 17 parallel lines (±16 px) with the same chain/stack test.
 * Length parameters are tuned for an 800 px long side; [Params.scaledTo] rescales them for other sizes (live preview).
 */
object ScaleDetector {
    data class Params(
        val long: Int = 800, val step: Int = 2, val win: Int = 101, val align: Double = 2.0, val contrast: Double = 60.0,
        val minRun: Double = 4.0, val maxRun: Double = 90.0, val minRuns: Int = 6, val ratio: Double = 1.5,
        val ratioAdj: Double = 2.2, val flat: Double = 0.25, val minStack: Int = 3,
        val twin: Int = 64, val tlagA: Int = 3, val tlagB: Int = 16, val tacf: Double = 0.5, val tamp: Double = 14.0,
        val tminLen: Int = 120, val houghMin: Double = 0.10,
        /** Run the tilted-line branch (post-capture checks); the live preview leaves it off to stay cheap. */
        val tilted: Boolean = true,
    ) {
        /** Same detector on a [longSide] px image: pixel lengths scale with the image. */
        fun scaledTo(longSide: Int): Params {
            val s = longSide / long.toDouble()
            if (abs(s - 1) < 0.02) return this
            fun odd(v: Int) = if (v % 2 == 0) v + 1 else v
            return copy(
                long = longSide, win = odd(max(15, (win * s).toInt())), align = align * s, minRun = minRun * s,
                maxRun = maxRun * s, twin = max(16, (twin * s).toInt() / 2 * 2), tlagA = max(2, (tlagA * s).toInt()),
                tlagB = max(4, (tlagB * s).toInt()), tminLen = (tminLen * s).toInt(),
            )
        }
    }

    /** [box] = [y_min, x_min, y_max, x_max] normalized 0-1000 (same convention as the Nano boxes). */
    data class Result(val present: Boolean, val box: IntArray?, val n: Int, val kinds: Set<String>, val ms: Long, val tiltedN: Int = 0,
                      /** Every hit (kind, box on the 0-1000 grid), for the colour check. */
                      val hits: List<Pair<String, IntArray>> = emptyList())

    private class Chain(val s: Int, val e: Int, val tr: DoubleArray?, val kind: String)
    private class Group(var l0: Int, var l1: Int, var s: Int, var e: Int, val k: String, var n: Int, var tr: DoubleArray?)

    /** [g] is a row-major gray image (0-255) of size w x h, ideally downscaled to [p].long on the long side. */
    fun detect(g: FloatArray, w: Int, h: Int, p: Params = Params()): Result {
        val t0 = System.nanoTime()
        val found = ArrayList<Pair<String, DoubleArray>>() // kind, [x0, y0, x1, y1]
        var tiltedFound = 0
        // rows
        val rowLines = (0 until h step p.step).map { y -> FloatArray(w) { x -> g[y * w + x] } }
        for (gr in scan(rowLines, p)) found += gr.k to doubleArrayOf(gr.s.toDouble(), (gr.l0 * p.step).toDouble(), gr.e.toDouble(), (gr.l1 * p.step).toDouble())
        val colLines = (0 until w step p.step).map { x -> FloatArray(h) { y -> g[y * w + x] } }
        for (gr in scan(colLines, p)) found += gr.k to doubleArrayOf((gr.l0 * p.step).toDouble(), gr.s.toDouble(), (gr.l1 * p.step).toDouble(), gr.e.toDouble())
        if (p.tilted) for ((x1, y1, x2, y2) in tiltedLines(g, w, h, p)) {
            val ang = abs(Math.toDegrees(atan2(y2 - y1, x2 - x1))) % 90
            if (ang < 8 || ang > 82) continue // axis-aligned handled by the row/col scan
            val n = hypot(x2 - x1, y2 - y1).toInt(); if (n < 2) continue
            val nx = -(y2 - y1) / n; val ny = (x2 - x1) / n
            val lx = ArrayList<DoubleArray>(); val ly = ArrayList<DoubleArray>(); val prof = ArrayList<FloatArray>()
            for (o in -16..16 step p.step) {
                val xs = DoubleArray(n) { (x1 + it / (n - 1.0) * (x2 - x1) + o * nx).coerceIn(0.0, w - 1.0) }
                val ys = DoubleArray(n) { (y1 + it / (n - 1.0) * (y2 - y1) + o * ny).coerceIn(0.0, h - 1.0) }
                lx += xs; ly += ys; prof += FloatArray(n) { remap(g, w, h, xs[it], ys[it]) }
            }
            for (gr in scan(prof, p)) {
                var bx0 = Double.MAX_VALUE; var by0 = Double.MAX_VALUE; var bx1 = -Double.MAX_VALUE; var by1 = -Double.MAX_VALUE
                for (li in intArrayOf(gr.l0, gr.l1)) for (k in intArrayOf(gr.s, min(gr.e, n) - 1)) {
                    bx0 = min(bx0, lx[li][k]); by0 = min(by0, ly[li][k]); bx1 = max(bx1, lx[li][k]); by1 = max(by1, ly[li][k])
                }
                found += gr.k to doubleArrayOf(bx0, by0, bx1, by1)
                tiltedFound++
            }
        }
        var box: IntArray? = null
        if (found.isNotEmpty()) {
            val (_, b) = found.maxBy { max(it.second[2] - it.second[0], it.second[3] - it.second[1]) }
            box = intArrayOf((1000 * b[1] / h).toInt(), (1000 * b[0] / w).toInt(), (1000 * b[3] / h).toInt(), (1000 * b[2] / w).toInt())
        }
        val hits = found.map { (k, b) -> k to intArrayOf((1000 * b[1] / h).toInt(), (1000 * b[0] / w).toInt(), (1000 * b[3] / h).toInt(), (1000 * b[2] / w).toInt()) }
        return Result(found.isNotEmpty(), box, found.size, found.map { it.first }.toSet(), (System.nanoTime() - t0) / 1_000_000, tiltedFound, hits)
    }

    /** cv2.remap(INTER_LINEAR) on a float image: coordinates quantized to 1/32 px (INTER_TAB_SIZE), border constant 0. */
    private fun remap(g: FloatArray, w: Int, h: Int, x: Double, y: Double): Float {
        val fx = Math.round(x * 32).toInt(); val fy = Math.round(y * 32).toInt()
        val ix = fx shr 5; val iy = fy shr 5; val ax = (fx and 31) / 32f; val ay = (fy and 31) / 32f
        fun px(xx: Int, yy: Int) = if (xx in 0 until w && yy in 0 until h) g[yy * w + xx] else 0f
        return (px(ix, iy) * (1 - ax) + px(ix + 1, iy) * ax) * (1 - ay) + (px(ix, iy + 1) * (1 - ax) + px(ix + 1, iy + 1) * ax) * ay
    }

    /** scale.py tilted_lines(): LSD segments (>= 12 px) binned by angle (3°) and offset (6 px) into long lines, longest 40. */
    fun tiltedLines(g: FloatArray, w: Int, h: Int, p: Params = Params()): List<DoubleArray> {
        class Bin(val th: Double, val rho: Double, var t0: Double, var t1: Double, var sum: Double)
        val bins = LinkedHashMap<Long, Bin>()
        for (s in LineSegments.detect(g, w, h)) {
            val (x1, y1, x2, y2) = s
            val ln = hypot(x2 - x1, y2 - y1); if (ln < 12) continue
            val th = atan2(y2 - y1, x2 - x1).let { ((it % PI) + PI) % PI }
            val nx = -sin(th); val ny = cos(th)
            val rho = (x1 + x2) / 2 * nx + (y1 + y2) / 2 * ny
            val key = Math.floorMod(Math.rint(Math.toDegrees(th) / 3).toLong(), 60L) * 1_000_000L + Math.rint(rho / 6).toLong()
            val tx = cos(th); val ty = sin(th)
            val a = x1 * tx + y1 * ty; val b = x2 * tx + y2 * ty
            val bin = bins.getOrPut(key) { Bin(th, rho, min(a, b), max(a, b), 0.0) }
            bin.t0 = min(bin.t0, min(a, b)); bin.t1 = max(bin.t1, max(a, b)); bin.sum += ln
        }
        val out = ArrayList<Pair<Double, DoubleArray>>()
        for (b in bins.values) {
            val ext = b.t1 - b.t0
            if (ext < p.houghMin * max(w, h) || b.sum < 0.4 * ext) continue
            val tx = cos(b.th); val ty = sin(b.th); val nx = -ty; val ny = tx
            out += ext to doubleArrayOf(b.rho * nx + b.t0 * tx, b.rho * ny + b.t0 * ty, b.rho * nx + b.t1 * tx, b.rho * ny + b.t1 * ty)
        }
        return out.sortedByDescending { it.first }.take(40).map { it.second }
    }

    private fun scan(lines: List<FloatArray>, p: Params): List<Group> {
        val per = lines.map { pr -> barChains(pr, p).map { Chain(it.first, it.second, it.third, "bar") } + tickChains(pr, p).map { Chain(it.first, it.second, null, "tick") } }
        return stack(per, p)
    }

    /** Centered moving average with edge padding (np.convolve 'valid' on an edge-padded profile). */
    private fun movavg(x: FloatArray, w: Int): DoubleArray {
        val half = w / 2; val n = x.size
        val pre = DoubleArray(n + 2 * half + 1)
        for (i in 0 until n + 2 * half) pre[i + 1] = pre[i] + x[(i - half).coerceIn(0, n - 1)]
        return DoubleArray(n) { (pre[it + w] - pre[it]) / w }
    }

    private fun barChains(pr: FloatArray, p: Params): List<Triple<Int, Int, DoubleArray>> {
        val n = pr.size
        if (n < p.minRuns * p.minRun) return emptyList()
        val m = movavg(pr, p.win)
        val raw = BooleanArray(n) { pr[it] > m[it] }
        // medianBlur(ksize 5) on a 1-row binary image == majority of 5 with replicated borders
        val b = BooleanArray(n) { i -> var c = 0; for (d in -2..2) if (raw[(i + d).coerceIn(0, n - 1)]) c++; c >= 3 }
        val stL = ArrayList<Int>(); stL += 0
        for (i in 1 until n) if (b[i] != b[i - 1]) stL += i
        val nr = stL.size
        val st = stL.toIntArray(); val en = IntArray(nr) { if (it + 1 < nr) st[it + 1] else n }
        val L = IntArray(nr) { en[it] - st[it] }
        val v = DoubleArray(nr) { r -> var s = 0.0; for (q in st[r] until en[r]) s += pr[q]; s / L[r] }
        val out = ArrayList<Triple<Int, Int, DoubleArray>>()
        var i = 0
        while (i < nr) {
            var j = i
            while (j < nr && L[j] >= p.minRun && L[j] <= p.maxRun) {
                if (j - i >= 2) { val r = L[j].toDouble() / L[j - 2]; if (r < 1 / p.ratio || r > p.ratio) break }
                if (j - i >= 1) { val r = L[j].toDouble() / L[j - 1]; if (r < 1 / p.ratioAdj || r > p.ratioAdj) break }
                if (j > i && abs(v[j] - v[j - 1]) < p.contrast) break
                j++
            }
            var flat = true
            if (j - i >= p.minRuns) {
                var sd = 0.0
                for (q in i until j) sd += if (en[q] - st[q] > 3) std(pr, st[q] + 1, en[q] - 1) else 0.0
                sd /= (j - i)
                var con = 0.0
                for (q in i + 1 until j) con += abs(v[q] - v[q - 1])
                con /= (j - i - 1)
                flat = sd <= p.flat * con
            }
            if (j - i >= p.minRuns && flat) {
                out += Triple(st[i], en[j - 1], DoubleArray(j - i - 1) { st[i + 1 + it].toDouble() })
                i = j
            } else i++
        }
        return out
    }

    private fun std(a: FloatArray, from: Int, to: Int): Double {
        val n = to - from; if (n <= 0) return 0.0
        var s = 0.0; for (q in from until to) s += a[q]
        val mean = s / n; var v = 0.0
        for (q in from until to) { val d = a[q] - mean; v += d * d }
        return sqrt(v / n)
    }

    private fun tickChains(pr: FloatArray, p: Params): List<Pair<Int, Int>> {
        val w = p.twin; val a = p.tlagA; val bmax = min(p.tlagB, w)
        if (pr.size < w) return emptyList()
        val ma = movavg(pr, 15)
        val x = DoubleArray(pr.size) { pr[it] - ma[it] }
        val good = ArrayList<Boolean>()
        val seg = DoubleArray(w)
        var s = 0
        while (s <= x.size - w) {
            var mean = 0.0; for (t in 0 until w) mean += x[s + t]; mean /= w
            var v = 0.0; for (t in 0 until w) { seg[t] = x[s + t] - mean; v += seg[t] * seg[t] }
            val amp = sqrt(v / w)
            if (amp < p.tamp) { good += false; s += w / 2; continue }
            // linear (zero-padded) autocorrelation, normalized by lag 0
            fun ac(k: Int): Double { var c = 0.0; for (t in 0 until w - k) c += seg[t] * seg[t + k]; return c / (v + 1e-9) }
            var lag = a; var best = Double.NEGATIVE_INFINITY
            for (k in a until bmax) { val c = ac(k); if (c > best) { best = c; lag = k } }
            good += best >= p.tacf && best >= ac(max(1, lag / 2))
            s += w / 2
        }
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < good.size) {
            if (good[i]) {
                var j = i; while (j < good.size && good[j]) j++
                val st = i * (w / 2); val en = (j - 1) * (w / 2) + w
                if (en - st >= p.tminLen) out += st to en
                i = j
            } else i++
        }
        return out
    }

    private fun stack(perLine: List<List<Chain>>, p: Params): List<Group> {
        val groups = ArrayList<Group>()
        var active = ArrayList<Group>()
        perLine.forEachIndexed { li, chains ->
            val newActive = ArrayList<Group>()
            for (c in chains) {
                var hit: Group? = null
                for (g in active) {
                    if (g.k != c.kind) continue
                    if (min(c.e, g.e) - max(c.s, g.s) <= 0.5 * min(c.e - c.s, g.e - g.s)) continue
                    if (c.tr != null && g.tr != null) {
                        val gt = g.tr!!
                        if (c.tr.isEmpty() || gt.isEmpty()) continue
                        val d = DoubleArray(c.tr.size) { k -> gt.minOf { abs(c.tr[k] - it) } }
                        if (median(d) > p.align) continue
                    }
                    hit = g; break
                }
                if (hit != null) {
                    hit.l1 = li; hit.s = min(hit.s, c.s); hit.e = max(hit.e, c.e); hit.n++; hit.tr = c.tr
                    newActive += hit; active.remove(hit)
                } else newActive += Group(li, li, c.s, c.e, c.kind, 1, c.tr)
            }
            for (g in active) if (g.n >= p.minStack) groups += g
            active = newActive
        }
        groups += active.filter { it.n >= p.minStack }
        return groups
    }

    private fun median(d: DoubleArray): Double {
        val s = d.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
