package com.lrlr.digphotocheck.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reads the ID board (the small slate with site / context number placed in record shots) with ML Kit's bundled,
 * offline text recognizer, and compares it with the context set on the capture screen. Shows what was read next
 * to what was expected; never corrects the register silently.
 */
object BoardReader {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** NOT_SEEN: text was read but the context number was not found (often a number the recognizer missed). */
    enum class Verdict { MATCH, MISMATCH, NOT_SEEN, NOTHING }
    data class Result(val verdict: Verdict, val read: String, val all: List<String>, val box: IntArray?, val ms: Long,
                      /** Text areas (with margin) in the given bitmap's pixels, tallest text first, for a second read by Nano. */
                      val crops: List<Rect> = emptyList())

    // Scale-bar and ruler labels are text too; they are not board text.
    private val scaleLabel = Regex("""^\d{0,3}\s*(CM|CMS|MM|M|IN|INCH(ES)?)$|^(CM|MM)\s*\d{0,3}$""")

    /** OCR-tolerant form: letters and digits only, with the usual look-alikes folded together. */
    fun norm(s: String): String = s.uppercase().filter { it.isLetterOrDigit() }
        .map { when (it) { 'O', 'Q', 'D' -> '0'; 'I', 'L', '|' -> '1'; 'S' -> '5'; 'B' -> '8'; 'Z' -> '2'; 'G' -> '6'; else -> it } }
        .joinToString("")

    /** A read line with its box in the coordinates of the bitmap given to [read]. */
    private class Line(val text: String, val box: Rect?)

    private suspend fun ocr(b: Bitmap, dx: Int = 0, dy: Int = 0, scale: Float = 1f): List<Line> {
        val text = suspendCancellableCoroutine { c ->
            recognizer.process(InputImage.fromBitmap(b, 0))
                .addOnSuccessListener { c.resume(it) }
                .addOnFailureListener { c.resumeWithException(it) }
        }
        return text.textBlocks.flatMap { it.lines }.map { l ->
            Line(l.text, l.boundingBox?.let { r -> Rect((r.left / scale).toInt() + dx, (r.top / scale).toInt() + dy, (r.right / scale).toInt() + dx, (r.bottom / scale).toInt() + dy) })
        }
    }

    /**
     * Boards are often small in a wide record shot, and the recognizer shrinks large images, so the text is read in two
     * passes (measured on 205 archive photos: readable boards with a correct read 28 → 35 of 43, see accuracy/README):
     *  1. four overlapping tiles (60% of each side) of a ~3200 px copy, to find where text is;
     *  2. each text cluster is cut out with a margin, enlarged to 1200 px and read again.
     * All lines from both passes are compared with the expected context.
     */
    suspend fun read(bitmap: Bitmap, expectedContext: String): Result {
        val t0 = System.currentTimeMillis()
        val tw = (bitmap.width * 0.6).toInt(); val th = (bitmap.height * 0.6).toInt()
        val all = mutableListOf<Line>()
        for (x in listOf(0, bitmap.width - tw)) for (y in listOf(0, bitmap.height - th))
            all += ocr(Bitmap.createBitmap(bitmap, x, y, tw, th), x, y)
        val clusters = mutableListOf<Rect>()
        all.mapNotNull { it.box }.sortedByDescending { it.height() }.forEach { r ->
            val pad = r.height() * 3
            val c = clusters.firstOrNull { Rect(it).apply { inset(-pad, -pad) }.intersect(r) }
            if (c != null) c.union(r) else clusters += Rect(r)
        }
        val crops = mutableListOf<Rect>()
        clusters.take(4).forEach { c ->
            val pad = maxOf(c.width(), c.height()) / 4
            val r = Rect(c).apply { inset(-pad, -pad) }
            if (r.intersect(0, 0, bitmap.width, bitmap.height) && r.width() > 8 && r.height() > 8) {
                crops += Rect(r)
                var crop = Bitmap.createBitmap(bitmap, r.left, r.top, r.width(), r.height())
                val k = 1200f / maxOf(crop.width, crop.height)
                if (k > 1f) crop = Bitmap.createScaledBitmap(crop, (crop.width * k).toInt(), (crop.height * k).toInt(), true)
                all += ocr(crop, r.left, r.top, if (k > 1f) k else 1f)
                // Boards photographed sideways: the same crop, contrast-stretched, read at 90° and 270°.
                // Measured on 463 archive photos (accuracy/README): matching boards 39 → 43, wrong boards caught 6 → 9.
                val st = stretch(crop)
                for (deg in floatArrayOf(90f, 270f)) {
                    val rot = Bitmap.createBitmap(st, 0, 0, st.width, st.height, android.graphics.Matrix().apply { postRotate(deg) }, true)
                    all += ocr(rot).map { Line(it.text, null) }
                }
            }
        }
        val lines = all.filter { it.text.isNotBlank() && !scaleLabel.matches(it.text.trim().uppercase()) }
        val ms = System.currentTimeMillis() - t0
        val texts = lines.map { it.text }.distinct()
        fun box(l: Line) = l.box?.let {
            intArrayOf(it.top * 1000 / bitmap.height, it.left * 1000 / bitmap.width, it.bottom * 1000 / bitmap.height, it.right * 1000 / bitmap.width)
        }
        val v = verdict(lines.map { it.text }, expectedContext)
        val at = v.second?.let { t -> lines.firstOrNull { it.text == t } }
        return Result(v.first, v.second.orEmpty(), texts, at?.let(::box), ms, crops)
    }

    /** Gray, 2%-clipped contrast stretch (helps faded handwriting). */
    private fun stretch(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val g = IntArray(w * h) { val c = px[it]; (299 * ((c shr 16) and 255) + 587 * ((c shr 8) and 255) + 114 * (c and 255)) / 1000 }
        val sorted = g.sortedArray(); val lo = sorted[g.size / 50]; val hi = maxOf(sorted[g.size - 1 - g.size / 50], lo + 1)
        return Bitmap.createBitmap(IntArray(w * h) { val v = ((g[it] - lo) * 255 / (hi - lo)).coerceIn(0, 255); (0xFF shl 24) or (v shl 16) or (v shl 8) or v }, w, h, Bitmap.Config.ARGB_8888)
    }

    private val DIG = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', '|' to '1', 'S' to '5', 'B' to '8', 'Z' to '2', 'G' to '6', 'T' to '7')

    /** OCR-tolerant number ("I2" → 12, "3i009" → 31009); null when the token is not a number. */
    private fun numTok(raw: String): String? {
        val s = raw.uppercase().trim('.', ',', ':', ';', '#', '(', ')', '[', ']', '>', '<')
        if (s.isEmpty() || !s.all { it.isDigit() || it in DIG }) return null
        if (s.none { it.isDigit() } && s.length > 2) return null
        return s.map { DIG[it] ?: it }.joinToString("")
    }

    private fun editDistance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var p = d[0]; d[0] = i
            for (j in 1..b.length) { val t = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, p + if (a[i - 1] == b[j - 1]) 0 else 1); p = t }
        }
        return d[b.length]
    }

    /**
     * Compares read lines with the expected context ("Locus 12", "Feat. 30019", "1012"). Returns the verdict and the
     * line it is based on. Measured on 245 archive photos (accuracy/README): on 40 well-taken photos whose board matches
     * the log, false "board reads …" warnings fell from 31 to 1, because a warning now needs the same field with another
     * number (Locus 5 for Locus 7) or a long number one or two digits off (31009 for 30019), not any line with digits
     * such as a date. A number with digits dropped by the recognizer ("Locus 2" for Locus 21) is not a conflict.
     */
    fun verdict(raw: List<String>, expectedContext: String): Pair<Verdict, String?> {
        val lines = raw.filter { it.isNotBlank() && !scaleLabel.matches(it.trim().uppercase()) }
        val exp = norm(expectedContext)
        val m = Regex("""^\s*([A-Za-z.# ]*?)[\s.#]*([0-9][0-9A-Za-z\-/.]*)\s*$""").find(expectedContext)
        val word = m?.groupValues?.get(1)?.trim(' ', '.', '#')?.uppercase().orEmpty()
        val num = (m?.groupValues?.get(2) ?: expectedContext).filter { it.isDigit() }
        // 1. Exact: the whole context, or a number of 3+ digits, appears in a line.
        lines.firstOrNull { exp.isNotEmpty() && norm(it).contains(exp) }?.let { return Verdict.MATCH to it }
        lines.firstOrNull { num.length >= 3 && it.filter(Char::isDigit).contains(num) }?.let { return Verdict.MATCH to it }
        // 2. The context's label word (fuzzy: "Locws", "LOcUs") followed by a number, also across a line break.
        val seen = mutableListOf<Triple<String, String, Boolean>>() // number, line, written with real digits only
        lines.forEachIndexed { li, l ->
            val toks = l.replace("#", " # ").split(Regex("""[\s#:.,]+""")).filter { it.isNotEmpty() }
            toks.forEachIndexed { i, t ->
                val w = t.takeWhile { it.isLetter() }.uppercase()
                if (word.isNotEmpty() && w.length >= 2 && editDistance(w.take(word.length), word) <= maxOf(1, word.length / 3)) {
                    val rest = t.drop(w.length)
                    val next = toks.getOrNull(i + 1) ?: lines.getOrNull(li + 1)?.trim()?.split(Regex("""\s+"""))?.firstOrNull().orEmpty()
                    val raw = if (rest.isNotEmpty()) rest else next
                    numTok(raw)?.let { seen += Triple(it, l, raw.trim('.', ',', ':', ';', '#', '(', ')', '[', ']').all(Char::isDigit)) }
                }
            }
        }
        seen.firstOrNull { it.first == num }?.let { return Verdict.MATCH to it.second }
        fun dropped(a: String, b: String): Boolean { var k = 0; for (c in b) if (k < a.length && a[k] == c) k++; return a.length < b.length && k == a.length }
        // Only a number written in real digits can contradict the context; "4o" or "|L" may be a misread.
        if (num.isNotEmpty()) seen.firstOrNull { it.third && !dropped(it.first, num) }?.let { return Verdict.MISMATCH to it.second }
        // 3. A long numeric context: a number of the same length one or two digits off is a conflict (30884 vs 30894).
        if (num.length >= 4) for (l in lines) {
            val fixed = Regex("""[0-9A-Za-z|]+""").replace(l.replace(",", "")) { r -> if (r.value.count(Char::isDigit) >= 2) numTok(r.value) ?: r.value else r.value }
                .replace(Regex("""\s"""), "")
            Regex("""\d{${num.length}}""").findAll(fixed).forEach { n ->
                val diff = n.value.zip(num).count { (a, b) -> a != b }
                if (diff in 1..2) return Verdict.MISMATCH to l
            }
        }
        val any = lines.firstOrNull { l -> l.count { it.isLetterOrDigit() } >= 3 }
        return if (any != null) Verdict.NOT_SEEN to null else Verdict.NOTHING to null
    }
}
