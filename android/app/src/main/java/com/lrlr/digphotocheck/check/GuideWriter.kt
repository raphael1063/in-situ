package com.lrlr.digphotocheck.check

import android.graphics.Bitmap
import android.os.SystemClock

/**
 * Cloud step of the hybrid: before going to the field, the cloud model looks at a few reference photos of one find
 * type at this site (plus a few photos with no find) and writes the appearance text that Gemini Nano gets as
 * background on the phone, offline, for every photo of that type. Same recipe as experiment D2 (photo-informed
 * context + the recorder's own sentence), now written by the Firebase AI Logic cloud model instead of a stand-in.
 */
object GuideWriter {
    fun prompt(label: String, sentence: String, nFind: Int, nEmpty: Int): String {
        val imgs = if (nEmpty > 0) "Images 1 to $nFind show $label finds as they appear at this site. Images ${nFind + 1} to ${nFind + nEmpty} " +
            "are from the same site with no find in the frame." else "All images show $label finds as they appear at this site."
        return "You are preparing a field guide for a small on-device vision model that will check new record photos at one " +
            "archaeological excavation site, offline. $imgs The recorder describes the finds as: \"$sentence\" (the model also gets " +
            "that sentence separately).\n\nWrite a plain English appearance description of 6 to 12 short lines: what these finds look like " +
            "in photos at this site (colour, shape, size cues, surface, how they lie in the soil or on a background, how a partly " +
            "covered, dirty or partly visible find looks), what they are commonly confused with at this site and how to tell them apart, " +
            "and what scales are used. Add one careful line about photos with no find that does not describe an empty frame in a way " +
            "that would make a small, dirty, partly buried or edge-of-frame find look like nothing. Describe only what you can see in " +
            "these photos. Describe appearance only: do not write instructions about how to answer, and do not use braces, brackets, " +
            "the word json, or the words true and false."
    }

    private val banned = Regex("""[{}\[\]]|\bjson\b|\btrue\b|\bfalse\b|\banswer\b|\brespond|\boutput\b|\bformat\b""", RegexOption.IGNORE_CASE)

    /** Same validation as the D2 contexts: plain appearance text, no answer-format instructions. */
    fun valid(text: String) = text.lines().count { it.isNotBlank() } >= 4 && !banned.containsMatchIn(text)

    /** Strip markdown bullets/headers the cloud model sometimes adds. */
    fun clean(text: String) = text.lines().map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("• ").trim('*', ' ') }
        .filter { it.isNotBlank() && !it.startsWith("#") }.joinToString("\n")

    data class Draft(val text: String, val ms: Long, val attempts: Int)

    /** Calls the cloud model (only after the user confirmed sending the reference photos). One retry if the text breaks the rules. */
    suspend fun write(find: List<Bitmap>, empty: List<Bitmap>, label: String, sentence: String): Draft {
        val t0 = SystemClock.elapsedRealtime()
        var last = ""
        for (attempt in 1..2) {
            last = clean(Hybrid.cloudOnly(find + empty, prompt(label, sentence, find.size, empty.size)))
            if (valid(last)) return Draft(last, SystemClock.elapsedRealtime() - t0, attempt)
        }
        throw IllegalStateException("The cloud draft broke the guide rules twice: ${last.take(160)}")
    }
}
