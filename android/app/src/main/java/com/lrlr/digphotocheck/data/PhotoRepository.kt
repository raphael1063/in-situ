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
                           val shotType: String, val bearing: Int, val retakeOf: String = "", val shotPrefix: String = "",
                           val bearingTrue: Boolean = false, val bearingReliable: Boolean = true)

    companion object { const val AUTO_SHOT = -1 }

    /** Debug builds only (DebugLineReceiver): register line pushed from adb for screen-rig tests (context, shot type, find type). */
    val debugLine = MutableStateFlow<Triple<String, String, String>?>(null)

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
            context = m.context, shot = m.shot, shotType = m.shotType, bearing = m.bearing, retakeOf = m.retakeOf, shotPrefix = m.shotPrefix, photographer = photographer,
            bearingTrue = m.bearingTrue, bearingReliable = m.bearingReliable)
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

    /**
     * Import JPEGs taken on a separate camera (card reader or the camera maker's app put them on the phone). The file
     * is copied unchanged; the register keeps its original name, camera and capture time (EXIF), and the checks run on
     * smaller copies like phone shots. Numbers continue the current sequence, in capture-time order.
     */
    fun importCameraPhotos(uris: List<android.net.Uri>, m: CaptureMeta): Int {
        val cr = ctx.contentResolver
        data class In(val uri: android.net.Uri, val name: String, val taken: Long, val camera: String, val size: String)
        val ins = uris.mapNotNull { u ->
            runCatching {
                val name = cr.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "camera.jpg"
                val exif = cr.openInputStream(u)!!.use { androidx.exifinterface.media.ExifInterface(it) }
                val taken = exifTime(exif) ?: System.currentTimeMillis()
                val cam = listOfNotNull(exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE), exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL))
                    .joinToString(" ").trim()
                val w = exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_PIXEL_X_DIMENSION, 0).takeIf { it > 0 }
                    ?: exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_WIDTH, 0)
                val h = exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_PIXEL_Y_DIMENSION, 0).takeIf { it > 0 }
                    ?: exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_LENGTH, 0)
                In(u, name, taken, cam, if (w > 0 && h > 0) "${w}×${h}" else "")
            }.onFailure { Log.e("DigRepo", "import read failed $u", it) }.getOrNull()
        }.sortedBy { it.taken }
        var shot = if (m.shot > 0) m.shot else nextShot(m.site, _records.value, m.shotPrefix)
        val recs = ins.mapNotNull { i ->
            runCatching {
                val f = newPhotoFile(m.site, m.context, shot, m.shotPrefix)
                cr.openInputStream(i.uri)!!.use { src -> f.outputStream().use { src.copyTo(it) } }
                PhotoRecord(f.nameWithoutExtension, f.name, m.type, m.site, i.taken, m.cloudAllowed, context = m.context, shot = shot++,
                    shotType = m.shotType, bearing = -1, shotPrefix = m.shotPrefix, photographer = photographer, origin = "camera", originalName = i.name, camera = i.camera, imageSize = i.size)
            }.onFailure { Log.e("DigRepo", "import copy failed ${i.name}", it) }.getOrNull()
        }
        scope.launch { update { it + recs }; recs.forEach { check(it.id) } }
        return recs.size
    }

    /** Edits a person makes to a register line (caption, photographer, bearing). */
    fun editLine(id: String, caption: String, photographer: String, bearing: Int?, context: String? = null, shot: Int? = null, shotType: String? = null) = scope.launch {
        var contextChanged = false
        update { l -> l.map { if (it.id != id) it else {
            contextChanged = context != null && context.trim() != it.context
            it.copy(caption = caption.trim(), photographer = photographer.trim(),
                bearing = bearing ?: it.bearing, bearingEdited = it.bearingEdited || (bearing != null && bearing != it.bearing),
                context = context?.trim() ?: it.context, shot = shot ?: it.shot, shotType = shotType ?: it.shotType)
        } } }
        // The board is compared with the context, so a corrected context is checked again.
        if (contextChanged) recheck(id)
    }

    /** A person's answer to one check ("wrong" / "right"), or null to clear it. */
    fun answer(id: String, key: String, verdict: String?) = scope.launch {
        update { l -> l.map { if (it.id != id) it else it.copy(human = if (verdict == null) it.human - key else it.human + (key to verdict)) } }
    }

    var photographer: String
        get() = prefs.getString("photographer", "") ?: ""
        set(v) = prefs.edit().putString("photographer", v).apply()

    /** Debug import path (no register fields from the capture screen). */
    fun onSaved(file: File, type: String, site: String, cloudAllowed: Boolean): String =
        onSaved(file, CaptureMeta(type, site, cloudAllowed, lastContext, AUTO_SHOT, lastShotType, -1, shotPrefix = guides.guide.value.rules.shotPrefix))

    /**
     * Everything a desk review needs, in one zip for sharing: register.csv, records.json (all check results and boxes),
     * guide.json (the guide the checks used) and photos/ (the original JPEGs).
     */
    /** Export progress, kept outside the screen so a rotation or tab change does not cancel a long export. */
    sealed interface ExportState {
        data class Running(val done: Int, val total: Int) : ExportState
        data class Ready(val file: File) : ExportState
        data class Failed(val message: String) : ExportState
    }
    val export = kotlinx.coroutines.flow.MutableStateFlow<ExportState?>(null)

    fun startExport(site: String, guideJson: String, labelOf: (String) -> String) {
        if (export.value is ExportState.Running) return
        export.value = ExportState.Running(0, 0)
        scope.launch {
            export.value = runCatching { ExportState.Ready(exportBundle(site, guideJson, labelOf) { d, t -> export.value = ExportState.Running(d, t) }) }
                .getOrElse { ExportState.Failed(it.message ?: it.javaClass.simpleName) }
        }
    }

    /**
     * Writes the export zip off the main thread (a season can be thousands of photos and gigabytes). Earlier exports
     * are removed from the cache first, photos are stored without recompression, and the file only appears under its
     * final name once complete.
     */
    suspend fun exportBundle(site: String, guideJson: String, labelOf: (String) -> String, onProgress: (Int, Int) -> Unit = { _, _ -> }): File =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            dir.listFiles()?.filter { it.name.endsWith(".zip") || it.name.endsWith(".part") }?.forEach { it.delete() }
            val csv = exportCsv(site, labelOf)
            val rows = _records.value.filter { it.site == site }
            val day = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val f = File(dir, "in-situ-${site.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')}-$day.zip")
            val part = File(dir, f.name + ".part")
            java.util.zip.ZipOutputStream(part.outputStream().buffered(1 shl 16)).use { z ->
                fun put(name: String, bytes: ByteArray) { z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(bytes); z.closeEntry() }
                put("register.csv", csv.readBytes())
                put("records.json", JSONArray(rows.map { it.toJson() }).toString(1).toByteArray())
                put("guide.json", guideJson.toByteArray())
                z.setLevel(java.util.zip.Deflater.NO_COMPRESSION) // JPEGs are already compressed
                rows.forEachIndexed { i, r ->
                    file(r).takeIf { it.isFile }?.let { src ->
                        z.putNextEntry(java.util.zip.ZipEntry("photos/${r.fileName}")); src.inputStream().use { it.copyTo(z) }; z.closeEntry()
                    }
                    if (i % 20 == 0 || i == rows.size - 1) onProgress(i + 1, rows.size)
                }
            }
            check(part.renameTo(f)) { "could not finish the export file" }
            f
        }

    /** Photo register as CSV (one row per photo, register order), written to cache for sharing. */
    fun exportCsv(site: String, labelOf: (String) -> String): File {
        val rows = _records.value.filter { it.site == site }.sortedWith(compareBy({ it.shot }, { it.createdAt }))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val dup = duplicateShots(site, rows)
        val out = StringBuilder("shot_label,shot,file,site,context,shot_type,find_type,bearing_deg,direction,taken_at,check_status,warnings,decision,retake_of_shot,board_read,cloud_allowed,duplicate_shot,caption,photographer,origin,original_file,camera,image_size,bearing_source,north_ref,bearing_reliable,human_review\n")
        rows.forEach { r ->
            val status = when { r.state == RecordState.CHECKING -> "checking"; r.notCheckedOnDevice -> "not checked on device"; r.hasIssues -> "has warnings"; else -> "looks good" }
            val warn = r.checks.filter { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }.joinToString("; ") { it.text }
            val human = r.human.entries.joinToString("; ") { (k, v) -> "${r.checks.firstOrNull { it.key == k }?.text ?: k}: $v" }
            out.append(listOf(q(r.shotLabel.removePrefix("#")), r.shot.toString(), q(r.fileName), q(r.site), q(r.context), q(ShotTypes.of(r.shotType).label), q(labelOf(r.type)),
                if (r.bearing >= 0) r.bearing.toString() else "", compass8(r.bearing), time.format(Date(r.createdAt)), status, q(warn),
                when (r.decision) { Decision.KEPT -> "reviewed"; Decision.RETAKE -> "retaken"; Decision.VOID -> "void" + (if (r.voidReason.isNotBlank()) ": ${r.voidReason}" else "") + (if (r.imageDeleted) " (image deleted)" else ""); else -> "" },
                rows.firstOrNull { it.id == r.retakeOf }?.shot?.toString().orEmpty(),
                q(r.checks.firstOrNull { it.key == "board" }?.detail?.substringAfter("Read \"", "")?.substringBefore("\"").orEmpty()
                    .ifEmpty { r.checks.firstOrNull { it.key == "board" }?.text?.removePrefix("Board reads ").orEmpty() }),
                r.cloudAllowed.toString(), (r.shotLabel in dup).toString(), q(r.caption), q(r.photographer), r.origin, q(r.originalName), q(r.camera), r.imageSize,
                if (r.bearing < 0) "" else if (r.bearingEdited) "entered" else "phone sensor (suggested)",
                if (r.bearing < 0) "" else if (r.bearingTrue) "true" else "magnetic", (r.bearingReliable || r.bearingEdited).toString(), q(human)).joinToString(",")).append('\n')
        }
        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "photo-register-${site.replace(Regex("[^A-Za-z0-9]+"), "_")}.csv")
        f.writeText(out.toString())
        return f
    }

    fun recheck(id: String) = scope.launch {
        update { l -> l.map { if (it.id == id) it.copy(state = RecordState.CHECKING, checks = emptyList()) else it } }
        check(id)
    }

    /** Strikes a shot from the register; the line and number stay. [deleteImage] also removes the photo file. */
    fun voidShot(id: String, reason: String, deleteImage: Boolean) = scope.launch {
        update { l -> l.map { r ->
            if (r.id != id) r else {
                val gone = deleteImage && File(dir, r.fileName).delete()
                r.copy(decision = Decision.VOID, voidReason = reason.trim(), imageDeleted = r.imageDeleted || gone)
            }
        } }
    }

    fun unvoid(id: String) = scope.launch { update { l -> l.map { if (it.id == id && it.decision == Decision.VOID) it.copy(decision = Decision.NONE) else it } } }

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

/** Camera time from EXIF ("yyyy:MM:dd HH:mm:ss", with OffsetTimeOriginal when the camera wrote one), else null. */
internal fun exifTime(exif: androidx.exifinterface.media.ExifInterface): Long? {
    val raw = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME) ?: return null
    val off = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL) ?: exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME)
    return runCatching {
        if (off != null) java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ssXXX", java.util.Locale.US).parse(raw.trim() + off.trim())!!.time
        else java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).parse(raw.trim())!!.time
    }.getOrNull()
}
