package com.lrlr.digphotocheck.check

import com.lrlr.digphotocheck.data.CheckResult
import com.lrlr.digphotocheck.data.CheckSource
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.GuideType
import com.lrlr.digphotocheck.data.ShotTypes
import com.lrlr.digphotocheck.vision.BoardReader
import com.lrlr.digphotocheck.vision.Gray
import com.lrlr.digphotocheck.vision.Quality
import com.lrlr.digphotocheck.vision.ScaleDetector
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Prompts measured in experiment D2 (q1 type with context + strict line, q2 scale blind, q3 boxes). */
object Prompts {
    const val STRICT = "Important: only report what you can actually see in this photo. If no find is clearly visible, say none. " +
        "If no scale is clearly visible, say false. Do not assume something is present because it is typical for this site."
    const val CHECK = "Check this archaeology photo before it is saved. Answer with only a JSON object: {\"find_present\": true or false " +
        "(is any archaeological find, artifact or human bone visible?), \"main_find\": short string naming the main find, or \"none\", " +
        "\"scale_visible\": true or false (is any measuring scale, ruler, scale bar or ranging rod visible?), \"object_cut_off\": true or false " +
        "(is any find cut off by the image edge?)}."
    const val BOXES = "Detect every archaeological find (artifact or human bone) in this photo. Answer only with JSON: " +
        "[{\"box_2d\": [y_min, x_min, y_max, x_max], \"label\": string}] with coordinates normalized to 0-1000, or [] if there is none."
    const val MAX_TOKENS = 256

    fun typeSystem(t: GuideType) = "${t.context}\n\n$STRICT"
}

/** Safe frame rule from experiment J (variant B): 5% inner frame on the 0-1000 grid. */
enum class Framing(val text: String, val status: CheckStatus) {
    OK("Margin OK", CheckStatus.OK),
    ADD_MARGIN("Add margin", CheckStatus.WARN),
    CUT("Possibly cut off", CheckStatus.WARN),
    UNCLEAR("Framing unclear", CheckStatus.UNKNOWN);

    companion object {
        const val SAFE = 50      // 5% of 1000
        const val EDGE = 3       // box touching the image edge (<= 3 or >= 997)
        fun of(boxes: List<IntArray>?): Framing = when {
            boxes.isNullOrEmpty() -> UNCLEAR
            boxes.any { b -> b.min() <= EDGE || b.max() >= 1000 - EDGE } -> CUT
            boxes.all { b -> b.min() >= SAFE && b.max() <= 1000 - SAFE } -> OK
            else -> ADD_MARGIN
        }
    }
}

/** Runs the post-capture checks on the saved JPEG and reports each result as it arrives. */
class PhotoChecker(private val cloudAllowed: Boolean) {

    class Final(val scaleBox: IntArray?, val findBoxes: List<IntArray>)

    suspend fun run(file: File, type: GuideType, shotType: String, context: String, onResult: suspend (CheckResult) -> Unit): Final {
        val wantScale = ShotTypes.checksScale(shotType)
        val wantFind = ShotTypes.checksFind(shotType)
        // 1. rule checks on an 800 px copy
        val small = Gray.decodeUpright(file, 800)
        val g = Gray.fromBitmap(small)
        val q = Quality.features(g.px, g.w, g.h)
        onResult(CheckResult("focus", "Focus", if (q.blurry) CheckStatus.WARN else CheckStatus.OK,
            if (q.blurry) "Check focus" else "Focus OK", "Laplacian variance %.0f (guide threshold %.0f)".format(q.lapVar, Quality.BLUR_LAPVAR), CheckSource.RULE))
        onResult(CheckResult("light", "Light", if (q.dark) CheckStatus.WARN else CheckStatus.OK,
            if (q.dark) "Photo looks dark" else "Light OK", "Mean brightness %.0f".format(q.mean), CheckSource.RULE))
        // ID board (ML Kit, bundled model, offline): only reported when board-like text is read.
        if (ShotTypes.of(shotType).id != "working" && context.isNotBlank()) runCatching {
            val b = BoardReader.read(Gray.decodeUpright(file, 1600), context)
            when (b.verdict) {
                BoardReader.Verdict.MATCH -> onResult(CheckResult("board", "ID board", CheckStatus.OK, "Board matches",
                    "Read \"${b.read}\" · context set to $context", CheckSource.RULE, b.ms))
                BoardReader.Verdict.MISMATCH -> onResult(CheckResult("board", "ID board", CheckStatus.WARN, "Board reads ${b.read}",
                    "The board reads \"${b.read}\" but the context is set to $context. Check the board or the register line. All text read: ${b.all.joinToString(" | ")}",
                    CheckSource.RULE, b.ms))
                BoardReader.Verdict.NOTHING -> {}
            }
        }.onFailure { android.util.Log.w("DigCheck", "board OCR failed", it) }
        if (!wantScale && !wantFind) return Final(null, emptyList())
        val sc = ScaleDetector.detect(g.px, g.w, g.h)
        if (wantScale && sc.present) onResult(CheckResult("scale", "Scale", CheckStatus.OK, "Scale found", "Found by the pattern detector (${sc.kinds.joinToString()})", CheckSource.RULE, sc.ms))
        else if (wantScale) onResult(CheckResult("scale", "Scale", CheckStatus.RUNNING, "Checking scale…", source = CheckSource.NANO))

        // 2. Nano questions on a 1024 px copy
        val img = Gray.decodeUpright(file, 1024)
        if (!wantFind) {
            if (wantScale && !sc.present) onResult(scaleResult(Hybrid.ask(img, Prompts.CHECK, "", Prompts.MAX_TOKENS, cloudAllowed)))
            return Final(sc.box.takeIf { wantScale }, emptyList())
        }
        onResult(CheckResult("type", "Find", CheckStatus.RUNNING, "Checking find…", source = CheckSource.NANO))
        onResult(CheckResult("frame", "Framing", CheckStatus.RUNNING, "Checking framing…", source = CheckSource.NANO))

        val q1 = Hybrid.ask(img, Prompts.CHECK, Prompts.typeSystem(type), Prompts.MAX_TOKENS, cloudAllowed)
        onResult(typeResult(q1, type))

        if (!sc.present) {
            val q2 = Hybrid.ask(img, Prompts.CHECK, "", Prompts.MAX_TOKENS, cloudAllowed)
            onResult(scaleResult(q2))
        }

        val q3 = Hybrid.ask(img, Prompts.BOXES, "", Prompts.MAX_TOKENS, cloudAllowed)
        val boxes = (q3 as? Hybrid.Outcome.Answer)?.let { parseBoxes(it.text) }
        val fr = if (q3 is Hybrid.Outcome.Answer) Framing.of(boxes) else Framing.UNCLEAR
        onResult(
            when (q3) {
                is Hybrid.Outcome.NotChecked -> notChecked("frame", "Framing", q3)
                is Hybrid.Outcome.Answer -> CheckResult("frame", "Framing", fr.status, fr.text,
                    if (boxes == null) "Could not read the answer" else "${boxes.size} find box(es); 5% safe frame" + note(q3), src(q3), q3.ms)
            }
        )
        return Final(sc.box, boxes.orEmpty())
    }

    private fun typeResult(o: Hybrid.Outcome, t: GuideType): CheckResult {
        if (o is Hybrid.Outcome.NotChecked) return notChecked("type", "Find", o)
        o as Hybrid.Outcome.Answer
        val j = parseObject(o.text) ?: return CheckResult("type", "Find", CheckStatus.UNKNOWN, "Can't tell", "Unreadable answer: ${o.text.take(120)}", src(o), o.ms)
        val present = j.optBoolean("find_present", false)
        val name = j.optString("main_find", "none").ifBlank { "none" }
        return if (!present || name.equals("none", true))
            CheckResult("type", "Find", CheckStatus.WARN, "Find not confirmed", "Expected: ${t.label}. The find could not be confirmed in the photo; check it is in view." + note(o), src(o), o.ms)
        else CheckResult("type", "Find", CheckStatus.OK, "Find: $name", "Expected: ${t.label}. Compare with the find in the photo." + note(o), src(o), o.ms)
    }

    private fun scaleResult(o: Hybrid.Outcome): CheckResult {
        if (o is Hybrid.Outcome.NotChecked) return notChecked("scale", "Scale", o)
        o as Hybrid.Outcome.Answer
        val j = parseObject(o.text)
        val v = j?.opt("scale_visible") as? Boolean
            ?: return CheckResult("scale", "Scale", CheckStatus.UNKNOWN, "Can't tell", "Unreadable answer: ${o.text.take(120)}", src(o), o.ms)
        return if (v) CheckResult("scale", "Scale", CheckStatus.OK, "Scale seen", "Pattern detector found none; Nano sees a scale." + note(o), src(o), o.ms)
        else CheckResult("scale", "Scale", CheckStatus.WARN, "Scale not confirmed", "No scale could be confirmed. If there is none, add a scale or ranging rod and retake." + note(o), src(o), o.ms)
    }

    private fun notChecked(key: String, title: String, o: Hybrid.Outcome.NotChecked) = CheckResult(
        key, title, CheckStatus.UNKNOWN, "Not checked on device — saved",
        o.reason + if (cloudAllowed) "" else ". Cloud checks are off for this site, so the photo was only saved. Review it by hand.",
        CheckSource.NONE, o.ms,
    )

    private fun src(o: Hybrid.Outcome.Answer) = if (o.source.contains("CLOUD", true)) CheckSource.CLOUD else CheckSource.NANO
    private fun note(o: Hybrid.Outcome.Answer) = if (o.note.isNotEmpty()) " (${o.note})" else ""

    companion object {
        /** Strips ```json fences (cloud answers) and returns the first JSON object. */
        fun parseObject(text: String): JSONObject? {
            val s = text.indexOf('{'); val e = text.lastIndexOf('}')
            if (s < 0 || e <= s) return null
            return runCatching { JSONObject(text.substring(s, e + 1)) }.getOrNull()
        }

        /** Parses [{"box_2d": [y0,x0,y1,x1], ...}]; null when the answer is not a readable list. */
        fun parseBoxes(text: String): List<IntArray>? {
            val s = text.indexOf('['); val e = text.lastIndexOf(']')
            if (s < 0 || e <= s) return null
            val a = runCatching { JSONArray(text.substring(s, e + 1)) }.getOrNull() ?: return null
            return (0 until a.length()).mapNotNull { i ->
                val b = a.optJSONObject(i)?.optJSONArray("box_2d") ?: return@mapNotNull null
                if (b.length() != 4) null else IntArray(4) { b.optDouble(it, Double.NaN).let { v -> if (v.isNaN()) return@mapNotNull null else v.toInt() } }
            }
        }
    }
}
