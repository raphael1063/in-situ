package com.lrlr.digphotocheck.vision

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Parity check of the Kotlin port against scan-K's Python scale.py results (per-photo "classical" flag).
 * Runs only where the experiment files exist (the dev Mac); skipped elsewhere.
 * Differences are expected from resizing (Java area averaging vs cv2 INTER_AREA) and the unported tilted-line branch.
 */
class ScaleDetectorParityTest {
    private val root = File(System.getProperty("user.home"), "LRLRProject")
    private val results = File(root, "chatgpt-review/experiments/scan-K/results.json")
    private val photos = File(root, "nano-probe/bulk/set")

    @Test fun matchesPythonOnScanKPhotos() {
        assumeTrue(results.exists() && photos.isDirectory)
        val per = JSONObject(results.readText()).getJSONObject("per_photo").getJSONObject("scale")
        var same = 0; var n = 0; val diff = ArrayList<String>()
        for (name in per.keys()) {
            val f = File(photos, name); if (!f.exists()) continue
            val py = per.getJSONObject(name).getBoolean("classical")
            val img = ImageIO.read(f)
            val s = 800.0 / maxOf(img.width, img.height)
            val w = Math.round(img.width * s).toInt(); val h = Math.round(img.height * s).toInt()
            val small = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            small.graphics.drawImage(img.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING), 0, 0, null)
            val g = FloatArray(w * h) { val c = small.getRGB(it % w, it / w); 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255) }
            val r = ScaleDetector.detect(g, w, h)
            n++; if (r.present == py) same++ else diff += "$name py=$py kt=${r.present}"
        }
        println("parity $same/$n; differences: $diff")
        assertTrue("parity too low: $same/$n", n == 0 || same >= n * 0.85)
    }
}
