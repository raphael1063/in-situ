package com.lrlr.digphotocheck.data

import org.json.JSONArray
import org.json.JSONObject

/** Guidance status of one check. Never a verdict: the photo is always saved. */
enum class CheckStatus { RUNNING, OK, WARN, UNKNOWN }

/** Where a check ran. */
enum class CheckSource(val label: String) {
    RULE("Rule · on device"), NANO("Nano · on device"), CLOUD("Cloud"), NONE("Not checked");
}

data class CheckResult(
    val key: String,          // focus, light, scale, type, frame
    val title: String,        // "Scale", "Find", ...
    val status: CheckStatus,
    val text: String,         // short chip text, e.g. "Scale found"
    val detail: String = "",  // longer explanation / raw answer
    val source: CheckSource = CheckSource.NONE,
    val ms: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("title", title).put("status", status.name).put("text", text)
        .put("detail", detail).put("source", source.name).put("ms", ms)

    companion object {
        fun fromJson(o: JSONObject) = CheckResult(
            o.getString("key"), o.getString("title"), CheckStatus.valueOf(o.getString("status")), o.getString("text"),
            o.optString("detail"), CheckSource.valueOf(o.optString("source", "NONE")), o.optLong("ms"),
        )
    }
}

enum class RecordState { CHECKING, DONE }
/** What the person did after the checks. KEPT is shown as "Reviewed"; RETAKE keeps the original and links the new shot. */
/** VOID: a shot struck from the register (wrong shutter, finger over the lens); its number and line stay, never reused. */
enum class Decision { NONE, KEPT, RETAKE, VOID }

data class PhotoRecord(
    val id: String,
    val fileName: String,
    val type: String,           // record type id picked on the context sheet (pottery, lithic, ...)
    val site: String,
    val createdAt: Long,
    val cloudAllowed: Boolean,  // site consent at capture time
    val state: RecordState = RecordState.CHECKING,
    val decision: Decision = Decision.NONE,
    val checks: List<CheckResult> = emptyList(),
    val findBoxes: List<IntArray> = emptyList(), // Nano boxes, [y_min, x_min, y_max, x_max] 0-1000
    val scaleBox: IntArray? = null,              // rule scale box, same convention
    val totalMs: Long = 0,
    // Photo register fields (field practice: every record shot is logged with context, shot number, shot type, direction).
    val context: String = "",   // context / trench number typed by the recorder
    val shot: Int = 0,          // shot number, unique per site
    val shotType: String = "",  // ShotTypes id
    val bearing: Int = -1,      // degrees from north the camera faced (or the phone's top for overhead shots); -1 unknown
    val retakeOf: String = "",  // id of the photo this one replaces (the original is kept, marked RETAKE)
    val shotPrefix: String = "", // project shot prefix at capture time (A -> A-0012)
    // Photos taken on a separate camera and imported: kept as the original file, with its name, camera and time.
    val origin: String = "phone",  // "phone" (taken in the app) or "camera" (imported JPEG)
    val originalName: String = "",
    val camera: String = "",       // EXIF make/model
    val imageSize: String = "",    // original pixel size, e.g. 6000×4000 (checks run on smaller copies)
    val caption: String = "",
    val photographer: String = "",
    val bearingEdited: Boolean = false, // bearing typed by a person rather than taken from the phone sensor
    val bearingTrue: Boolean = false,     // true north (site declination applied) vs magnetic north
    val bearingReliable: Boolean = true,  // magnetometer was calibrated (accuracy MEDIUM/HIGH) at the shutter
    val voidReason: String = "",          // why the shot was voided (optional)
    val imageDeleted: Boolean = false,    // image file removed after voiding; the register line stays
    /** Person's verdict per check key: "wrong" (the check was wrong) or "right" (confirmed). The machine result is kept. */
    val human: Map<String, String> = emptyMap(),
) {
    val bearingLabel: String get() = if (bearing < 0) "—" else "${compass8(bearing)} %03d°%s".format(bearing, if (bearingTrue) "T" else "M") +
        if (!bearingReliable && !bearingEdited) "?" else ""
    val shotLabel: String get() = if (shot > 0) "#" + shotLabel(shotPrefix, shot) else "—"
    /** Any warning, unknown result or a check that could not run → a person should look at it. */
    val needsReview: Boolean
        get() = state == RecordState.DONE && decision == Decision.NONE && hasIssues

    /** Any warning or unknown result, whether or not a person has dealt with it yet. */
    val hasIssues: Boolean get() = openIssues.isNotEmpty()

    /** Warnings and unknowns a person has not answered yet. */
    val openIssues: List<CheckResult> get() = checks.filter { (it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN) && it.key !in human }

    val notCheckedOnDevice: Boolean get() = checks.any { it.source == CheckSource.NONE && it.status == CheckStatus.UNKNOWN }

    fun withCheck(c: CheckResult) = copy(checks = checks.filter { it.key != c.key } + c)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("file", fileName).put("type", type).put("site", site)
        .put("createdAt", createdAt).put("cloudAllowed", cloudAllowed).put("state", state.name).put("decision", decision.name)
        .put("checks", JSONArray(checks.map { it.toJson() }))
        .put("findBoxes", JSONArray(findBoxes.map { JSONArray(it.toList()) }))
        .put("scaleBox", scaleBox?.let { JSONArray(it.toList()) }).put("totalMs", totalMs)
        .put("context", context).put("shot", shot).put("shotType", shotType).put("bearing", bearing).put("retakeOf", retakeOf).put("shotPrefix", shotPrefix)
        .put("origin", origin).put("originalName", originalName).put("camera", camera).put("imageSize", imageSize)
        .put("caption", caption).put("photographer", photographer).put("bearingEdited", bearingEdited)
        .put("bearingTrue", bearingTrue).put("bearingReliable", bearingReliable)
        .put("voidReason", voidReason).put("imageDeleted", imageDeleted)
        .put("human", JSONObject(human as Map<*, *>))

    companion object {
        private fun box(a: JSONArray) = IntArray(4) { a.getInt(it) }
        fun fromJson(o: JSONObject): PhotoRecord {
            val ch = o.optJSONArray("checks") ?: JSONArray()
            val fb = o.optJSONArray("findBoxes") ?: JSONArray()
            return PhotoRecord(
                o.getString("id"), o.getString("file"), o.getString("type"), o.optString("site"), o.getLong("createdAt"),
                o.optBoolean("cloudAllowed"), RecordState.valueOf(o.optString("state", "DONE")),
                Decision.valueOf(o.optString("decision", "NONE")),
                (0 until ch.length()).map { CheckResult.fromJson(ch.getJSONObject(it)) },
                (0 until fb.length()).map { box(fb.getJSONArray(it)) },
                o.optJSONArray("scaleBox")?.let { box(it) }, o.optLong("totalMs"),
                o.optString("context"), o.optInt("shot"), o.optString("shotType"), o.optInt("bearing", -1), o.optString("retakeOf"), o.optString("shotPrefix"),
                o.optString("origin", "phone"), o.optString("originalName"), o.optString("camera"), o.optString("imageSize"),
                o.optString("caption"), o.optString("photographer"), o.optBoolean("bearingEdited"),
                o.optBoolean("bearingTrue"), o.optBoolean("bearingReliable", true),
                o.optString("voidReason"), o.optBoolean("imageDeleted"),
                o.optJSONObject("human")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap(),
            )
        }
    }
}

/** Shot types used on excavation photo registers (pre-/mid-/post-excavation context shots, sections, finds in situ). */
object ShotTypes {
    data class Shot(val id: String, val label: String, val short: String)
    val all = listOf(
        Shot("find", "Find in situ", "Find"),
        Shot("pre", "Context · pre-ex", "Pre-ex"),
        Shot("mid", "Context · mid-ex", "Mid-ex"),
        Shot("post", "Context · post-ex", "Post-ex"),
        Shot("section", "Section", "Section"),
        Shot("working", "Working shot", "Working"),
    )
    fun of(id: String) = all.firstOrNull { it.id == id } ?: all.first()

    /** Which checks a shot type gets. Only find shots are checked for the find and its framing; context and section
     *  shots need a scale but not an individual find; working shots only get focus and light. */
    fun checksFind(id: String) = of(id).id == "find"
    fun checksScale(id: String) = of(id).id != "working"
}

/** 8-point compass label for a bearing in degrees, e.g. 47 → "NE". */
fun compass8(deg: Int): String = if (deg < 0) "—" else listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((deg + 22) % 360) / 45]
