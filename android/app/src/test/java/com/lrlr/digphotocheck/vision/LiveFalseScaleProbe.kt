package com.lrlr.digphotocheck.vision

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** Diagnostic: run the live (640 px, axis-only) scale detector on a captured preview frame given by -Dprobe.image. */
class LiveFalseScaleProbe {
    @Test fun probe() {
        val path = System.getProperty("probe.image") ?: System.getenv("PROBE_IMAGE")
        assumeTrue(path != null && File(path).isFile)
        val img = ImageIO.read(File(path!!))
        val s = 640.0 / maxOf(img.width, img.height)
        val w = (img.width * s).toInt(); val h = (img.height * s).toInt()
        val scaled = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        scaled.createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, w, h, null); dispose() }
        val g = FloatArray(w * h) { i -> val c = scaled.getRGB(i % w, i / w); (0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)) }
        val p = ScaleDetector.Params(tilted = false).scaledTo(maxOf(w, h))
        val r = ScaleDetector.detect(g, w, h, p)
        println("PROBE present=${r.present} n=${r.n} kinds=${r.kinds} box=${r.box?.toList()} size=${w}x$h")
    }
}

/** Diagnostic: live-detector (640 px) results on the labelled 108-photo set: hits by chain count n. */
class LiveScaleOnSetProbe {
    @Test fun probe() {
        val dir = File(System.getProperty("user.home"), "LRLRProject/nano-probe/bulk/set")
        val labels = File(dir, "labels.json"); assumeTrue(labels.exists())
        val a = org.json.JSONArray(labels.readText())
        var tp1 = 0; var fp1 = 0; var tp2 = 0; var fp2 = 0; var pos = 0; var neg = 0
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); if (o.isNull("scale")) continue
            val truth = o.getBoolean("scale"); val f = File(dir, o.getString("file")); if (!f.exists()) continue
            val img = ImageIO.read(f); val s = 640.0 / maxOf(img.width, img.height)
            val w = (img.width * s).toInt(); val h = (img.height * s).toInt()
            val sc = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
            sc.createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, w, h, null); dispose() }
            val g = FloatArray(w * h) { k -> val c = sc.getRGB(k % w, k / w); (0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)) }
            val r = ScaleDetector.detect(g, w, h, ScaleDetector.Params(tilted = false).scaledTo(maxOf(w, h)))
            if (truth) pos++ else neg++
            if (r.present) { if (truth) tp1++ else fp1++; val b = r.box!!; println("SETBOX ${o.getString("file")} truth=$truth thick=${minOf(b[2]-b[0], b[3]-b[1])} long=${maxOf(b[2]-b[0], b[3]-b[1])} n=${r.n} kinds=${r.kinds}") }
            if (r.present && r.n >= 2) { if (truth) tp2++ else fp2++ }
        }
        println("SETPROBE pos=$pos neg=$neg  n>=1: tp=$tp1 fp=$fp1   n>=2: tp=$tp2 fp=$fp2")
    }
}
