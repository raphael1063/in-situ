package com.lrlr.digphotocheck.ui

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.lrlr.digphotocheck.vision.Gray
import com.lrlr.digphotocheck.vision.Quality
import com.lrlr.digphotocheck.vision.ScaleDetector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Live hints from preview frames only (code, no Nano). */
data class LiveHints(val blurry: Boolean = false, val dark: Boolean = false, val scaleFound: Boolean = false, val ready: Boolean = false)

/**
 * ImageAnalysis analyzer (STRATEGY_KEEP_ONLY_LATEST): focus/brightness every ~250 ms on the luma plane,
 * the classical scale detector every ~1.2 s on a downscaled frame. Hints are smoothed over a few frames.
 */
class LiveAnalyzer : ImageAnalysis.Analyzer {
    private fun overlap(a: IntArray, b: IntArray): Double {
        val y0 = maxOf(a[0], b[0]); val x0 = maxOf(a[1], b[1]); val y1 = minOf(a[2], b[2]); val x1 = minOf(a[3], b[3])
        val inter = maxOf(0, y1 - y0 + 6) * maxOf(0, x1 - x0) // +6: thin bars jitter by a few rows
        val area = { c: IntArray -> (c[2] - c[0] + 6) * (c[3] - c[1]) }
        return inter.toDouble() / minOf(area(a), area(b)).coerceAtLeast(1)
    }

    private val _hints = MutableStateFlow(LiveHints())
    val hints: StateFlow<LiveHints> = _hints
    private var lastQ = 0L
    private var lastS = 0L
    private var blurVotes = 0
    private var darkVotes = 0
    private var scaleHits = 0
    private var lastBox: IntArray? = null

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastQ < 250) return
            lastQ = now
            val y = image.planes[0]
            val g = Gray.fromLuma(y.buffer, y.rowStride, image.width, image.height, 640)
            val q = Quality.features(g.px, g.w, g.h)
            blurVotes = (blurVotes + if (q.blurry) 1 else -1).coerceIn(0, 4)
            darkVotes = (darkVotes + if (q.dark) 1 else -1).coerceIn(0, 4)
            var scale = _hints.value.scaleFound
            if (now - lastS > 1_200) {
                lastS = now
                val p = ScaleDetector.Params(tilted = false).scaledTo(maxOf(g.w, g.h))
                val r = ScaleDetector.detect(g.px, g.w, g.h, p)
                // Show the hint only when the same spot is found on two analyses in a row (~2.4 s): a single frame of
                // a periodic pattern (screen moire, a row of icons, fencing) no longer flashes the chip.
                val stable = r.present && lastBox?.let { b -> overlap(b, r.box!!) > 0.3 } == true
                lastBox = if (r.present) r.box else null
                scaleHits = if (stable) 2 else if (r.present) scaleHits else (scaleHits - 1).coerceAtLeast(0)
                scale = scaleHits > 0
            }
            _hints.value = LiveHints(blurVotes >= 3, darkVotes >= 3, scale, true)
        } finally {
            image.close()
        }
    }
}
