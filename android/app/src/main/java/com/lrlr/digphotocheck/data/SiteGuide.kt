package com.lrlr.digphotocheck.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One record type in the site guide: appearance text (written by the cloud from reference photos) + the user's sentence. */
data class GuideType(val id: String, val label: String, val appearance: String, val userSentence: String) {
    /** Same shape as the D2 contexts: photo-based context + "What the user says about this site: " + sentence. */
    val context: String
        get() = if (userSentence.isBlank()) appearance else "$appearance\n\nWhat the user says about this site: $userSentence"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("label", label).put("appearance", appearance).put("userSentence", userSentence)
}

/** How strictly one mark is needed in one shot type. Projects differ (there is no universal rule), so it is set per project. */
enum class Need { REQUIRED, OPTIONAL, OFF }

/** Marks a shot type needs in frame: scale, ID board (site code + context number) and north arrow. */
data class ShotRule(val scale: Need, val board: Need, val north: Need) {
    fun toJson(): JSONObject = JSONObject().put("scale", scale.name.lowercase()).put("board", board.name.lowercase()).put("north", north.name.lowercase())
    companion object {
        private fun need(o: JSONObject, k: String, d: Need) = runCatching { Need.valueOf(o.optString(k, d.name).uppercase()) }.getOrDefault(d)
        fun fromJson(o: JSONObject, d: ShotRule) = ShotRule(need(o, "scale", d.scale), need(o, "board", d.board), need(o, "north", d.north))
    }
}

/**
 * Project settings written on the desk app (web) and carried in guide.json.
 * Defaults follow common archive-shot practice (information board + north arrow + scale for record shots, e.g. the
 * Surrey Archaeological Society manual); a project changes them to match its own written scheme.
 */
data class ProjectRules(
    val shots: Map<String, ShotRule> = DEFAULT_SHOTS,
    val shotPrefix: String = "",               // e.g. photographer or camera code: "A" -> A-0001
    val keepHumanRemainsOnDevice: Boolean = true, // photos expected to show human remains never go to the cloud
    val siteLat: Double? = null, val siteLon: Double? = null, // for true-north bearings (offline declination)
) {
    fun rule(shotType: String) = shots[shotType] ?: DEFAULT_SHOTS[shotType] ?: DEFAULT_SHOTS.getValue("find")
    fun toJson(): JSONObject = JSONObject().put("shotPrefix", shotPrefix).put("keepHumanRemainsOnDevice", keepHumanRemainsOnDevice)
        .put("siteLat", siteLat).put("siteLon", siteLon)
        .put("shots", JSONObject().apply { shots.forEach { (k, v) -> put(k, v.toJson()) } })
    companion object {
        val DEFAULT_SHOTS = mapOf(
            "find" to ShotRule(Need.REQUIRED, Need.OPTIONAL, Need.OPTIONAL),
            "pre" to ShotRule(Need.REQUIRED, Need.REQUIRED, Need.REQUIRED),
            "mid" to ShotRule(Need.REQUIRED, Need.REQUIRED, Need.REQUIRED),
            "post" to ShotRule(Need.REQUIRED, Need.REQUIRED, Need.REQUIRED),
            "section" to ShotRule(Need.REQUIRED, Need.REQUIRED, Need.OPTIONAL),
            "working" to ShotRule(Need.OFF, Need.OFF, Need.OFF),
        )
        fun fromJson(o: JSONObject?): ProjectRules {
            if (o == null) return ProjectRules()
            val s = o.optJSONObject("shots")
            return ProjectRules(
                DEFAULT_SHOTS.mapValues { (k, d) -> s?.optJSONObject(k)?.let { ShotRule.fromJson(it, d) } ?: d },
                o.optString("shotPrefix").trim().uppercase().filter { it.isLetterOrDigit() }.take(4),
                o.optBoolean("keepHumanRemainsOnDevice", true),
                o.optDouble("siteLat").takeIf { !it.isNaN() && it in -90.0..90.0 },
                o.optDouble("siteLon").takeIf { !it.isNaN() && it in -180.0..180.0 },
            )
        }
    }
}

/** Shot number as shown and filed: optional prefix + 4 digits ("A-0012" or "0012"). */
fun shotLabel(prefix: String, n: Int) = if (prefix.isBlank()) "%04d".format(n) else "$prefix-%04d".format(n)

data class SiteGuide(val site: String, val source: String, val createdAt: String, val types: List<GuideType>, val rules: ProjectRules = ProjectRules()) {
    fun type(id: String) = types.firstOrNull { it.id == id } ?: types.first()

    fun toJson(): JSONObject = JSONObject().put("site", site).put("source", source).put("createdAt", createdAt)
        .put("types", JSONArray(types.map { it.toJson() })).put("project", rules.toJson())

    companion object {
        fun fromJson(o: JSONObject): SiteGuide {
            val t = o.getJSONArray("types")
            return SiteGuide(o.getString("site"), o.optString("source"), o.optString("createdAt"), (0 until t.length()).map {
                val x = t.getJSONObject(it)
                GuideType(x.getString("id"), x.getString("label"), x.getString("appearance"), x.optString("userSentence"))
            }, ProjectRules.fromJson(o.optJSONObject("project")))
        }
    }
}

/**
 * Site guide stored locally (filesDir/guide.json), seeded from the bundled sample (assets/sample_guide.json,
 * the experiment D2 per-type contexts). Works fully offline.
 */
class GuideStore(private val ctx: Context) {
    private val file = File(ctx.filesDir, "guide.json")
    private val _guide = MutableStateFlow(load())
    val guide: StateFlow<SiteGuide> = _guide

    private fun load(): SiteGuide = runCatching { SiteGuide.fromJson(JSONObject(file.readText())) }.getOrElse { bundled() }

    fun bundled(): SiteGuide = SiteGuide.fromJson(JSONObject(ctx.assets.open("sample_guide.json").bufferedReader().readText()))

    fun save(g: SiteGuide) { file.writeText(g.toJson().toString(1)); _guide.value = g }

    /** Guide written on the desk app (web) or elsewhere: must parse and have the same type ids as the current guide. */
    fun import(json: String): String? = runCatching {
        val g = SiteGuide.fromJson(JSONObject(json))
        require(g.types.isNotEmpty()) { "no find types" }
        require(g.types.all { it.appearance.isNotBlank() }) { "a find type has no text" }
        save(g); null
    }.getOrElse { "Not a valid guide file: ${it.message}" }

    fun setSitePosition(lat: Double?, lon: Double?) { val g = _guide.value; save(g.copy(rules = g.rules.copy(siteLat = lat, siteLon = lon))) }

    fun resetToSample() { file.delete(); _guide.value = bundled() }

    /** Replace one type's appearance text (e.g. from cloud guide generation) and mark the guide as edited. */
    fun updateType(id: String, appearance: String, userSentence: String, source: String) {
        val g = _guide.value
        save(g.copy(source = source, types = g.types.map { if (it.id == id) it.copy(appearance = appearance, userSentence = userSentence) else it }))
    }
}

/**
 * Per-site cloud consent. null = not asked yet for this site. Stored in SharedPreferences, keyed by site name.
 * Off: photos the phone can't check are only saved (marked for manual review). On: they are sent to the cloud model.
 */
class ConsentStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("consent", Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun cloudAllowed(site: String): Boolean? = if (prefs.contains(key(site))) prefs.getBoolean(key(site), false) else null
    fun set(site: String, allowed: Boolean) { prefs.edit().putBoolean(key(site), allowed).apply(); _version.value++ }
    private fun key(site: String) = "cloud:$site"
}
