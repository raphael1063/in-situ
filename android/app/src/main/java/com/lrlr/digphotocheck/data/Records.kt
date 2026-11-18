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
enum class Decision { NONE, KEPT, RETAKE }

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
) {
    /** Any warning, unknown result or a check that could not run → a person should look at it. */
    val needsReview: Boolean
        get() = state == RecordState.DONE && checks.any { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }

    val notCheckedOnDevice: Boolean get() = checks.any { it.source == CheckSource.NONE && it.status == CheckStatus.UNKNOWN }

    fun withCheck(c: CheckResult) = copy(checks = checks.filter { it.key != c.key } + c)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("file", fileName).put("type", type).put("site", site)
        .put("createdAt", createdAt).put("cloudAllowed", cloudAllowed).put("state", state.name).put("decision", decision.name)
        .put("checks", JSONArray(checks.map { it.toJson() }))
        .put("findBoxes", JSONArray(findBoxes.map { JSONArray(it.toList()) }))
        .put("scaleBox", scaleBox?.let { JSONArray(it.toList()) }).put("totalMs", totalMs)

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
            )
        }
    }
}
