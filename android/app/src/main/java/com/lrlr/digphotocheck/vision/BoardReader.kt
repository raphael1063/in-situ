package com.lrlr.digphotocheck.vision

import android.graphics.Bitmap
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

    enum class Verdict { MATCH, MISMATCH, NOTHING }
    data class Result(val verdict: Verdict, val read: String, val all: List<String>, val box: IntArray?, val ms: Long)

    // Scale-bar and ruler labels are text too; they are not board text.
    private val scaleLabel = Regex("""^\d{0,3}\s*(CM|CMS|MM|M|IN|INCH(ES)?)$|^(CM|MM)\s*\d{0,3}$""")

    /** OCR-tolerant form: letters and digits only, with the usual look-alikes folded together. */
    fun norm(s: String): String = s.uppercase().filter { it.isLetterOrDigit() }
        .map { when (it) { 'O', 'Q', 'D' -> '0'; 'I', 'L', '|' -> '1'; 'S' -> '5'; 'B' -> '8'; 'Z' -> '2'; 'G' -> '6'; else -> it } }
        .joinToString("")

    suspend fun read(bitmap: Bitmap, expectedContext: String): Result {
        val t0 = System.currentTimeMillis()
        val text = suspendCancellableCoroutine { c ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { c.resume(it) }
                .addOnFailureListener { c.resumeWithException(it) }
        }
        val lines = text.textBlocks.flatMap { it.lines }
            .filter { it.text.isNotBlank() && !scaleLabel.matches(it.text.trim().uppercase()) }
        val exp = norm(expectedContext)
        val expDigits = expectedContext.filter { it.isDigit() }
        fun box(l: com.google.mlkit.vision.text.Text.Line) = l.boundingBox?.let {
            intArrayOf(it.top * 1000 / bitmap.height, it.left * 1000 / bitmap.width, it.bottom * 1000 / bitmap.height, it.right * 1000 / bitmap.width)
        }
        val ms = System.currentTimeMillis() - t0
        // The whole board may be split over lines ("T3" / "1012"), so also test the joined text.
        val joined = norm(lines.joinToString("") { it.text })
        val hit = lines.firstOrNull { exp.isNotEmpty() && norm(it.text).contains(exp) }
            ?: lines.firstOrNull { expDigits.length >= 3 && it.text.filter(Char::isDigit).contains(expDigits) }
        if (hit != null || (exp.length >= 3 && joined.contains(exp)))
            return Result(Verdict.MATCH, hit?.text ?: expectedContext, lines.map { it.text }, hit?.let(::box), ms)
        // Board-like text: short lines with at least two digits (context, find or site numbers).
        val cand = lines.filter { l -> l.text.length in 2..24 && l.text.count(Char::isDigit) >= 2 }
            .maxByOrNull { it.text.count(Char::isDigit) }
        return if (cand != null) Result(Verdict.MISMATCH, cand.text, lines.map { it.text }, box(cand), ms)
        else Result(Verdict.NOTHING, "", lines.map { it.text }, null, ms)
    }
}
