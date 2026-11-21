package com.lrlr.digphotocheck.check

import com.lrlr.digphotocheck.data.CheckResult
import com.lrlr.digphotocheck.data.CheckSource
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.GuideType
import com.lrlr.digphotocheck.data.Need
import com.lrlr.digphotocheck.data.ProjectRules
import com.lrlr.digphotocheck.data.ShotTypes
import com.lrlr.digphotocheck.vision.BoardReader
import com.lrlr.digphotocheck.vision.Gray
import com.lrlr.digphotocheck.vision.Quality
import com.lrlr.digphotocheck.vision.ScaleColour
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
        "\"scale_visible\": true or false (is any measuring scale visible: a ruler, ranging rod, scale bar, tape, or a small " +
        "arrow-shaped plate painted in black-and-white blocks?), \"object_cut_off\": true or false " +
        "(is any find cut off by the image edge?)}."
    const val BOXES = "Detect every archaeological find (artifact or human bone) in this photo. Answer only with JSON: " +
        "[{\"box_2d\": [y_min, x_min, y_max, x_max], \"label\": string}] with coordinates normalized to 0-1000, or [] if there is none."
    /** North arrow (not from the D2 measurements; blind question, no site context). */
    /** Variant N1 of the north experiment (accuracy/README): names the forms field arrows take. */
    const val NORTH = "Look for a north arrow in this archaeology photo. Field north arrows come in several forms: a small flat plate or bar " +
        "with a pointed arrowhead at one end (often painted in black-and-white blocks like a scale, sometimes with the letter N), " +
        "a separate arrow-shaped marker, an arrow drawn or printed on the ID board, or a compass. A straight ruler or ranging pole " +
        "with no arrowhead is not a north arrow. Answer with only a JSON object: {\"north_arrow_visible\": true or false}."
    /** Board transcription for text areas OCR found but could not confirm (accuracy/README, board-read set). */
    const val BOARD_READ = "This is a close crop from an archaeology photo, usually showing the ID board (a small slate or whiteboard with the " +
        "site, trench, locus or feature number written on it). Transcribe exactly what is written, line by line. If no writing is visible, " +
        "return an empty list. Answer with only a JSON object: {\"lines\": [strings]}."
    const val MAX_TOKENS = 256

    fun typeSystem(t: GuideType) = "${t.context}\n\n$STRICT"
}

/** Safe frame rule from experiment J (variant B): 5% inner frame on the 0-1000 grid. */
enum class Framing(val text: String, val status: CheckStatus) {
    OK("Margin OK", CheckStatus.OK),
    ADD_MARGIN("Add margin", CheckStatus.WARN),
    CUT("Possibly cut off", CheckStatus.WARN),
    // Nano gave no usable boxes. On 40 well-taken archive photos this happened 16 times, so it is not shown as a warning.
    UNCLEAR("Framing not judged", CheckStatus.OK);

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

/**
 * Runs the post-capture checks on the saved JPEG and reports each result as it arrives. Which marks a shot needs
 * (scale, ID board, north arrow) comes from the project settings in the guide (ShotRule); find and framing checks
 * only run on find shots.
 */
class PhotoChecker(siteCloudAllowed: Boolean, private val rules: ProjectRules = ProjectRules(), private val typeId: String = "") {
    /** Human remains stay on the phone when the project says so, whatever the site's cloud consent. */
    private val keptOnPhone = rules.keepHumanRemainsOnDevice && typeId == "burial" && siteCloudAllowed
    private val cloudAllowed = siteCloudAllowed && !keptOnPhone

    class Final(val scaleBox: IntArray?, val findBoxes: List<IntArray>)

    suspend fun run(file: File, type: GuideType, shotType: String, context: String, onResult: suspend (CheckResult) -> Unit): Final {
        val rule = rules.rule(ShotTypes.of(shotType).id)
        val wantFind = ShotTypes.checksFind(shotType)
        // 1. rule checks on an 800 px copy
        val small = Gray.decodeUpright(file, 800)
        val g = Gray.fromBitmap(small)
        val q = Quality.features(g.px, g.w, g.h)
        val qc = Quality.centre(g.px, g.w, g.h)
        val blurry = q.lapVar < Quality.SAVED_BLUR_LAPVAR && qc.lapVar < Quality.SAVED_BLUR_LAPVAR
        val dark = q.mean < Quality.SAVED_DARK_MEAN
        onResult(CheckResult("focus", "Focus", if (blurry) CheckStatus.WARN else CheckStatus.OK,
            if (blurry) "Check focus" else "Focus OK", "Laplacian variance %.0f, centre %.0f (threshold %.0f)".format(q.lapVar, qc.lapVar, Quality.SAVED_BLUR_LAPVAR), CheckSource.RULE))
        onResult(CheckResult("light", "Light", if (dark) CheckStatus.WARN else CheckStatus.OK,
            if (dark) "Photo looks dark" else "Light OK", "Mean brightness %.0f (threshold %.0f)".format(q.mean, Quality.SAVED_DARK_MEAN), CheckSource.RULE))

        // ID board (ML Kit, bundled model, offline). A mismatch is always reported; "not read" only when the project requires a board.
        if (rule.board != Need.OFF && context.isNotBlank()) runCatching {
            val big = Gray.decodeUpright(file, 3200)
            val b = readBoardWithNano(big, BoardReader.read(big, context), context)
            when (b.verdict) {
                BoardReader.Verdict.MATCH -> onResult(CheckResult("board", "ID board", CheckStatus.OK, "Board matches",
                    "Read \"${b.read}\" · context set to $context", CheckSource.RULE, b.ms))
                BoardReader.Verdict.MISMATCH -> onResult(CheckResult("board", "ID board", CheckStatus.WARN, "Board reads ${b.read}",
                    "The board reads \"${b.read}\" but the context is set to $context. Check the board or the register line. All text read: ${b.all.joinToString(" | ")}",
                    CheckSource.RULE, b.ms))
                // Text read but the context number not found: usually the recognizer missed it, so no warning.
                BoardReader.Verdict.NOT_SEEN -> onResult(CheckResult("board", "ID board", CheckStatus.OK, "Board read",
                    "Text was read but $context was not found on it; check by eye if needed. All text read: ${b.all.joinToString(" | ")}", CheckSource.RULE, b.ms))
                BoardReader.Verdict.NOTHING -> if (rule.board == Need.REQUIRED) onResult(CheckResult("board", "ID board", CheckStatus.WARN,
                    "ID board not read", "This project needs an ID board (site code and context $context) in ${ShotTypes.of(shotType).label} shots. " +
                        "None could be read; it may be missing, too small or at an angle.", CheckSource.RULE, b.ms))
            }
        }.onFailure { android.util.Log.w("DigCheck", "board OCR failed", it) }

        val needNano = wantFind || rule.scale == Need.REQUIRED || rule.north != Need.OFF
        val sc = if (rule.scale != Need.OFF || wantFind) ScaleColour.detect(Gray.decodeUpright(file, 1600)) else null
        if (sc != null && sc.present && rule.scale != Need.OFF)
            onResult(CheckResult("scale", "Scale", CheckStatus.OK, "Scale found", "Found by the pattern detector (${sc.kinds.joinToString()})", CheckSource.RULE, sc.ms))
        val askScale = rule.scale == Need.REQUIRED && sc?.present != true
        if (askScale) onResult(CheckResult("scale", "Scale", CheckStatus.RUNNING, "Checking scale…", source = CheckSource.NANO))
        if (!needNano) return Final(sc?.box, emptyList())

        // 2. Nano questions on a 1024 px copy
        // Dim photos are lifted (contrast stretch + gamma) before Nano sees them; on 46 dim archive photos this found
        // 3 more scales and 1 more north arrow with no new false alarm (accuracy/README).
        val img = Gray.decodeUpright(file, 1024).let { if (q.mean < 90) Gray.lift(it, q.mean) else it }
        if (keptOnPhone) android.util.Log.i("DigCheck", "human remains: checks kept on the phone (project setting)")
        if (rule.north != Need.OFF) onResult(CheckResult("north", "North arrow", CheckStatus.RUNNING, "Checking north arrow…", source = CheckSource.NANO))
        if (wantFind) {
            onResult(CheckResult("type", "Find", CheckStatus.RUNNING, "Checking find…", source = CheckSource.NANO))
            onResult(CheckResult("frame", "Framing", CheckStatus.RUNNING, "Checking framing…", source = CheckSource.NANO))
            onResult(typeResult(Hybrid.ask(img, Prompts.CHECK, Prompts.typeSystem(type), Prompts.MAX_TOKENS, cloudAllowed), type))
        }
        if (askScale) onResult(scaleResult(Hybrid.ask(img, Prompts.CHECK, "", Prompts.MAX_TOKENS, cloudAllowed)))
        if (rule.north != Need.OFF) northResult(askNorth(file, img, retryOnTiles = rule.north == Need.REQUIRED), rule.north)?.let { onResult(it) }
        if (!wantFind) return Final(sc?.box, emptyList())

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
        return Final(sc?.box, boxes.orEmpty())
    }

    /**
     * North arrows are small in wide record shots, so a "no" on the whole photo is asked again on four overlapping
     * quarters (60% of each side, ~1024 px each), stopping at the first "yes". Measured on 245 archive photos
     * (accuracy/README): arrows found 27 → 57 of 126, false alarms 0 → 4 of 75.
     */
    private suspend fun askNorth(file: File, whole: android.graphics.Bitmap, retryOnTiles: Boolean): Hybrid.Outcome {
        val first = Hybrid.ask(whole, Prompts.NORTH, "", Prompts.MAX_TOKENS, cloudAllowed)
        // Only a required arrow is worth up to four more model calls; an optional one is just not reported.
        if (!retryOnTiles || first !is Hybrid.Outcome.Answer || parseObject(first.text)?.opt("north_arrow_visible") != false) return first
        val big = Gray.decodeUpright(file, 1707)
        val tw = (big.width * 0.6).toInt(); val th = (big.height * 0.6).toInt()
        var ms = first.ms
        for ((x, y) in listOf(0 to 0, big.width - tw to 0, 0 to big.height - th, big.width - tw to big.height - th)) {
            val o = Hybrid.ask(android.graphics.Bitmap.createBitmap(big, x, y, tw, th), Prompts.NORTH, "", Prompts.MAX_TOKENS, cloudAllowed)
            if (o is Hybrid.Outcome.Answer) {
                ms += o.ms
                if (parseObject(o.text)?.opt("north_arrow_visible") == true) return o.copy(ms = ms)
            }
        }
        return first.copy(ms = ms)
    }

    /**
     * When OCR read text but did not confirm the context, the two tallest text areas are cut out and Nano transcribes
     * them; the verdict is then taken on OCR and Nano lines together. Measured on 245 archive photos (accuracy/README):
     * on well-taken photos board matches 23 → 38 of 40 with no new false mismatch; 4 more wrong boards caught.
     */
    private suspend fun readBoardWithNano(big: android.graphics.Bitmap, b: BoardReader.Result, context: String): BoardReader.Result {
        if (b.verdict != BoardReader.Verdict.MISMATCH && b.verdict != BoardReader.Verdict.NOT_SEEN || b.crops.isEmpty()) return b
        val lines = b.all.toMutableList(); var ms = b.ms
        for (r in b.crops.take(2)) {
            var crop = android.graphics.Bitmap.createBitmap(big, r.left, r.top, r.width(), r.height())
            val k = 768f / maxOf(crop.width, crop.height)
            crop = android.graphics.Bitmap.createScaledBitmap(crop, maxOf(1, (crop.width * k).toInt()), maxOf(1, (crop.height * k).toInt()), true)
            val o = Hybrid.ask(crop, Prompts.BOARD_READ, "", Prompts.MAX_TOKENS, cloudAllowed)
            if (o is Hybrid.Outcome.Answer) {
                ms += o.ms
                parseObject(o.text)?.optJSONArray("lines")?.let { a -> for (i in 0 until a.length()) lines += a.optString(i) }
            }
        }
        val (v, at) = BoardReader.verdict(lines, context)
        return b.copy(verdict = v, read = at ?: b.read, all = lines.distinct(), ms = ms)
    }

    /** Optional arrows are only reported when seen. */
    private suspend fun northResult(o: Hybrid.Outcome, need: Need): CheckResult? {
        if (o is Hybrid.Outcome.NotChecked) return if (need == Need.REQUIRED) notChecked("north", "North arrow", o) else
            CheckResult("north", "North arrow", CheckStatus.OK, "North arrow optional", o.reason, CheckSource.NONE, o.ms)
        o as Hybrid.Outcome.Answer
        val v = parseObject(o.text)?.opt("north_arrow_visible") as? Boolean
            ?: return CheckResult("north", "North arrow", CheckStatus.UNKNOWN, "North arrow: can't tell", "Unreadable answer: ${o.text.take(120)}", src(o), o.ms)
        return when {
            v -> CheckResult("north", "North arrow", CheckStatus.OK, "North arrow seen", "A north arrow is visible." + note(o), src(o), o.ms)
            need == Need.REQUIRED -> CheckResult("north", "North arrow", CheckStatus.WARN, "North arrow not confirmed",
                "This project needs a north arrow in this kind of shot. Place it just above the scale, pointing north, and retake if there is none." + note(o), src(o), o.ms)
            else -> CheckResult("north", "North arrow", CheckStatus.OK, "No north arrow (optional)", "Not required for this shot type." + note(o), src(o), o.ms)
        }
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
        key, title, CheckStatus.UNKNOWN, "$title: not checked on device",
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
