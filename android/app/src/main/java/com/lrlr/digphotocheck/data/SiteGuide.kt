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

data class SiteGuide(val site: String, val source: String, val createdAt: String, val types: List<GuideType>) {
    fun type(id: String) = types.firstOrNull { it.id == id } ?: types.first()

    fun toJson(): JSONObject = JSONObject().put("site", site).put("source", source).put("createdAt", createdAt)
        .put("types", JSONArray(types.map { it.toJson() }))

    companion object {
        fun fromJson(o: JSONObject): SiteGuide {
            val t = o.getJSONArray("types")
            return SiteGuide(o.getString("site"), o.optString("source"), o.optString("createdAt"), (0 until t.length()).map {
                val x = t.getJSONObject(it)
                GuideType(x.getString("id"), x.getString("label"), x.getString("appearance"), x.optString("userSentence"))
            })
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
