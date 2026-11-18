package com.lrlr.digphotocheck.vision

import kotlin.math.abs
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
 * Not ported: the tilted-scale branch (OpenCV LSD segments merged into long lines). Only axis-aligned scales are found.
 * Length parameters are tuned for an 800 px long side; [Params.scaledTo] rescales them for other sizes (live preview).
 */
object ScaleDetector {
    data class Params(
        val long: Int = 800, val step: Int = 2, val win: Int = 101, val align: Double = 2.0, val contrast: Double = 60.0,
        val minRun: Double = 4.0, val maxRun: Double = 90.0, val minRuns: Int = 6, val ratio: Double = 1.5,
        val ratioAdj: Double = 2.2, val flat: Double = 0.25, val minStack: Int = 3,
        val twin: Int = 64, val tlagA: Int = 3, val tlagB: Int = 16, val tacf: Double = 0.5, val tamp: Double = 14.0,
        val tminLen: Int = 120,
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
    data class Result(val present: Boolean, val box: IntArray?, val n: Int, val kinds: Set<String>, val ms: Long)

    private class Chain(val s: Int, val e: Int, val tr: DoubleArray?, val kind: String)
    private class Group(var l0: Int, var l1: Int, var s: Int, var e: Int, val k: String, var n: Int, var tr: DoubleArray?)

    /** [g] is a row-major gray image (0-255) of size w x h, ideally downscaled to [p].long on the long side. */
    fun detect(g: FloatArray, w: Int, h: Int, p: Params = Params()): Result {
        val t0 = System.nanoTime()
        val found = ArrayList<Pair<String, DoubleArray>>() // kind, [x0, y0, x1, y1]
        // rows
        val rowLines = (0 until h step p.step).map { y -> FloatArray(w) { x -> g[y * w + x] } }
        for (gr in scan(rowLines, p)) found += gr.k to doubleArrayOf(gr.s.toDouble(), (gr.l0 * p.step).toDouble(), gr.e.toDouble(), (gr.l1 * p.step).toDouble())
        val colLines = (0 until w step p.step).map { x -> FloatArray(h) { y -> g[y * w + x] } }
        for (gr in scan(colLines, p)) found += gr.k to doubleArrayOf((gr.l0 * p.step).toDouble(), gr.s.toDouble(), (gr.l1 * p.step).toDouble(), gr.e.toDouble())
        var box: IntArray? = null
        if (found.isNotEmpty()) {
            val (_, b) = found.maxBy { max(it.second[2] - it.second[0], it.second[3] - it.second[1]) }
            box = intArrayOf((1000 * b[1] / h).toInt(), (1000 * b[0] / w).toInt(), (1000 * b[3] / h).toInt(), (1000 * b[2] / w).toInt())
        }
        return Result(found.isNotEmpty(), box, found.size, found.map { it.first }.toSet(), (System.nanoTime() - t0) / 1_000_000)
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
