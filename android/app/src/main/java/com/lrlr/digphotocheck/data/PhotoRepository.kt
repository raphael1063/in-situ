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
class PhotoRepository(ctx: Context, private val guides: GuideStore) {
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

    fun newPhotoFile(): File = File(dir, "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + ".jpg")
    fun file(r: PhotoRecord) = File(dir, r.fileName)

    /** Called right after ImageCapture saved [file]: the record exists (and is persisted) before any check runs. */
    fun onSaved(file: File, type: String, site: String, cloudAllowed: Boolean): String {
        val r = PhotoRecord(file.nameWithoutExtension, file.name, type, site, System.currentTimeMillis(), cloudAllowed)
        scope.launch { update { it + r }; check(r.id) }
        return r.id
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
            val fin = PhotoChecker(r.cloudAllowed).run(file(r), type) { c -> update { l -> l.map { if (it.id == id) it.withCheck(c) else it } } }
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
