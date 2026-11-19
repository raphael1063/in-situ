package com.lrlr.digphotocheck.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.lrlr.digphotocheck.check.PhotoChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Photos and their check results, all in app storage (filesDir/photos + filesDir/records.json). Offline.
 * The original JPEG is saved first; checks run afterwards in an app-wide scope, one photo at a time.
 */
class PhotoRepository(private val ctx: Context, private val guides: GuideStore) {
    private val prefs = ctx.getSharedPreferences("capture", Context.MODE_PRIVATE)
    private val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
    private val index = File(ctx.filesDir, "records.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val write = Mutex()
    private val checkQueue = Mutex()

    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<PhotoRecord>> = _records

    init {
        // A check interrupted by process death is restarted.
        _records.value.filter { it.state == RecordState.CHECKING }.forEach { recheck(it.id) }
    }

    /** What the recorder set on the capture screen; kept across app restarts like a paper register's current line. */
    data class CaptureMeta(val type: String, val site: String, val cloudAllowed: Boolean, val context: String, val shot: Int,
                           val shotType: String, val bearing: Int, val retakeOf: String = "", val shotPrefix: String = "")

    companion object { const val AUTO_SHOT = -1 }

    var lastContext: String
        get() = prefs.getString("context", "") ?: ""
        set(v) = prefs.edit().putString("context", v).apply()
    var lastShotType: String
        get() = prefs.getString("shotType", ShotTypes.all.first().id) ?: ShotTypes.all.first().id
        set(v) = prefs.edit().putString("shotType", v).apply()

    /** Next free shot number for the site and shot prefix (each photographer/camera prefix runs its own sequence). */
    fun nextShot(site: String, all: List<PhotoRecord> = _records.value, prefix: String = guides.guide.value.rules.shotPrefix) =
        (all.filter { it.site == site && it.shotPrefix == prefix }.maxOfOrNull { it.shot } ?: 0) + 1

    /** Shot labels (prefix + number) used more than once on this site (shown as a warning in the register). */
    fun duplicateShots(site: String, all: List<PhotoRecord>): Set<String> =
        all.filter { it.site == site && it.shot > 0 }.groupBy { it.shotLabel }.filterValues { it.size > 1 }.keys

    /** Register file name: SITE-CONTEXT-0001.jpg (unique on disk). */
    fun newPhotoFile(site: String = "", context: String = "", shot: Int = 0, prefix: String = ""): File {
        fun code(s: String) = s.uppercase(Locale.US).replace(Regex("[^A-Z0-9]+"), "").take(12)
        val base = if (shot > 0) listOf(code(site).ifEmpty { "SITE" }, code(context).ifEmpty { "X" }, shotLabel(prefix, shot)).joinToString("-")
                   else "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        var f = File(dir, "$base.jpg"); var n = 2
        while (f.exists()) f = File(dir, "${base}_${n++}.jpg")
        return f
    }
    fun file(r: PhotoRecord) = File(dir, r.fileName)

    /** Called right after ImageCapture saved [file]: the record exists (and is persisted) before any check runs. */
    fun onSaved(file: File, m: CaptureMeta): String {
        val r = PhotoRecord(file.nameWithoutExtension, file.name, m.type, m.site, System.currentTimeMillis(), m.cloudAllowed,
            context = m.context, shot = m.shot, shotType = m.shotType, bearing = m.bearing, retakeOf = m.retakeOf, shotPrefix = m.shotPrefix)
        scope.launch {
            update { l ->
                // shot = AUTO_SHOT: take the next free number inside the write lock (imports saved back to back).
                val rr = if (m.shot == AUTO_SHOT) r.copy(shot = nextShot(r.site, l, r.shotPrefix)) else r
                l.map { if (it.id == m.retakeOf) it.copy(decision = Decision.RETAKE) else it } + rr
            }
            check(r.id)
        }
        return r.id
    }

    /** Debug import path (no register fields from the capture screen). */
    fun onSaved(file: File, type: String, site: String, cloudAllowed: Boolean): String =
        onSaved(file, CaptureMeta(type, site, cloudAllowed, lastContext, AUTO_SHOT, lastShotType, -1, shotPrefix = guides.guide.value.rules.shotPrefix))

    /**
     * Everything a desk review needs, in one zip for sharing: register.csv, records.json (all check results and boxes),
     * guide.json (the guide the checks used) and photos/ (the original JPEGs).
     */
    fun exportBundle(site: String, guideJson: String, labelOf: (String) -> String): File {
        val csv = exportCsv(site, labelOf)
        val rows = _records.value.filter { it.site == site }
        val day = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "in-situ-${site.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')}-$day.zip")
        java.util.zip.ZipOutputStream(f.outputStream().buffered()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("register.csv", csv.readBytes())
            put("records.json", JSONArray(rows.map { it.toJson() }).toString(1).toByteArray())
            put("guide.json", guideJson.toByteArray())
            rows.forEach { r -> file(r).takeIf { it.isFile }?.let { put("photos/${r.fileName}", it.readBytes()) } }
        }
        return f
    }

    /** Photo register as CSV (one row per photo, register order), written to cache for sharing. */
    fun exportCsv(site: String, labelOf: (String) -> String): File {
        val rows = _records.value.filter { it.site == site }.sortedWith(compareBy({ it.shot }, { it.createdAt }))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val dup = duplicateShots(site, rows)
        val out = StringBuilder("shot_label,shot,file,site,context,shot_type,find_type,bearing_deg,direction,taken_at,check_status,warnings,decision,retake_of_shot,board_read,cloud_allowed,duplicate_shot\n")
        rows.forEach { r ->
            val status = when { r.state == RecordState.CHECKING -> "checking"; r.notCheckedOnDevice -> "not checked on device"; r.hasIssues -> "has warnings"; else -> "looks good" }
            val warn = r.checks.filter { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }.joinToString("; ") { it.text }
            out.append(listOf(q(r.shotLabel.removePrefix("#")), r.shot.toString(), q(r.fileName), q(r.site), q(r.context), q(ShotTypes.of(r.shotType).label), q(labelOf(r.type)),
                if (r.bearing >= 0) r.bearing.toString() else "", compass8(r.bearing), time.format(Date(r.createdAt)), status, q(warn),
                when (r.decision) { Decision.KEPT -> "reviewed"; Decision.RETAKE -> "retaken"; else -> "" },
                rows.firstOrNull { it.id == r.retakeOf }?.shot?.toString().orEmpty(),
                q(r.checks.firstOrNull { it.key == "board" }?.detail?.substringAfter("Read \"", "")?.substringBefore("\"").orEmpty()
                    .ifEmpty { r.checks.firstOrNull { it.key == "board" }?.text?.removePrefix("Board reads ").orEmpty() }),
                r.cloudAllowed.toString(), (r.shotLabel in dup).toString()).joinToString(",")).append('\n')
        }
        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "photo-register-${site.replace(Regex("[^A-Za-z0-9]+"), "_")}.csv")
        f.writeText(out.toString())
        return f
    }

    fun recheck(id: String) = scope.launch {
        update { l -> l.map { if (it.id == id) it.copy(state = RecordState.CHECKING, checks = emptyList()) else it } }
        check(id)
    }

    fun decide(id: String, d: Decision) = scope.launch { update { l -> l.map { if (it.id == id) it.copy(decision = d) else it } } }

    fun today(all: List<PhotoRecord>): List<PhotoRecord> {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return all.filter { it.createdAt >= c.timeInMillis }.sortedByDescending { it.createdAt }
    }

    private suspend fun check(id: String) = checkQueue.withLock {
        val r = _records.value.firstOrNull { it.id == id } ?: return@withLock
        val t0 = SystemClock.elapsedRealtime()
        val type = guides.guide.value.type(r.type)
        try {
            val fin = PhotoChecker(r.cloudAllowed, guides.guide.value.rules, r.type).run(file(r), type, r.shotType, r.context) { c -> update { l -> l.map { if (it.id == id) it.withCheck(c) else it } } }
            update { l -> l.map { if (it.id == id) it.copy(state = RecordState.DONE, scaleBox = fin.scaleBox, findBoxes = fin.findBoxes, totalMs = SystemClock.elapsedRealtime() - t0) else it } }
            _records.value.firstOrNull { it.id == id }?.let { d ->
                val uid = android.os.Process.myUid()
                Log.i("DigCheck", "done ${d.id} cloudAllowed=${d.cloudAllowed} total=${d.totalMs} ms " +
                    "uidTx=${android.net.TrafficStats.getUidTxBytes(uid)} uidRx=${android.net.TrafficStats.getUidRxBytes(uid)} " + d.checks.joinToString(" ") { "${it.key}:${it.source}:${it.status}:${it.ms}" })
            }
        } catch (t: Throwable) {
            Log.e("DigRepo", "check failed", t)
            update { l -> l.map { rec ->
                if (rec.id != id) rec else rec.copy(state = RecordState.DONE, totalMs = SystemClock.elapsedRealtime() - t0,
                    checks = rec.checks.map { if (it.status == CheckStatus.RUNNING) it.copy(status = CheckStatus.UNKNOWN, text = "Can't tell", detail = "Check failed: ${t.message}") else it })
            } }
        }
    }

    private suspend fun update(f: (List<PhotoRecord>) -> List<PhotoRecord>) = write.withLock {
        val next = f(_records.value)
        _records.value = next
        runCatching {
            val tmp = File(index.parentFile, "records.json.tmp")
            tmp.writeText(JSONArray(next.map { it.toJson() }).toString())
            tmp.renameTo(index)
        }.onFailure { Log.e("DigRepo", "save failed", it) }
    }

    private fun load(): List<PhotoRecord> = runCatching {
        val a = JSONArray(index.readText()); (0 until a.length()).map { PhotoRecord.fromJson(a.getJSONObject(it)) }
    }.getOrElse { emptyList() }
}
