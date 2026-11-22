package com.lrlr.digphotocheck

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import org.json.JSONArray
import java.io.File

/**
 * Debug-only: feed stored photos into the same post-capture pipeline as the shutter (copy into app photo storage →
 * PhotoRepository.onSaved → checks), so refusal/consent paths can be tested with known photos.
 *
 *   am start -n com.lrlr.digphotocheck/.DebugImportActivity --es files hybrid16.txt [--es dir bulk] [--es cloud on|off] [--es type burial]
 *
 * files: a list file (one name per line) or comma-separated names, in the app's external files dir/<dir>.
 * cloud: optional; sets this site's consent first (same store as the consent dialog / settings switch).
 * type: record type id; default = labels.json "ctx" of the photo (D2 context), else the first guide type.
 * Then opens MainActivity (checks only run reliably while the app is in the foreground).
 */
class DebugImportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DigApp
        val dir = File(getExternalFilesDir(null), intent.getStringExtra("dir") ?: "bulk")
        // Optional: switch to a guide file first (sample exports): --es guideFile sample-guide.json
        intent.getStringExtra("guideFile")?.let { g -> app.guides.import(File(dir, g).readText())?.let { Log.e(TAG, "guide: $it") } }
        val site = app.guides.guide.value.site
        when (intent.getStringExtra("cloud")) {
            "on" -> app.consent.set(site, true)
            "off" -> app.consent.set(site, false)
        }
        val cloud = app.consent.cloudAllowed(site)
        val uid = android.os.Process.myUid()
        Log.i(TAG, "start cloudAllowed=$cloud uidTx=${android.net.TrafficStats.getUidTxBytes(uid)} uidRx=${android.net.TrafficStats.getUidRxBytes(uid)}")
        if (cloud == null) { Log.e(TAG, "site consent not set; pass --es cloud on|off"); finish(); return }
        val spec = intent.getStringExtra("files").orEmpty()
        val names = File(dir, spec).takeIf { spec.endsWith(".txt") && it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val ctx = runCatching {
            val a = JSONArray(File(dir, "labels.json").readText())
            (0 until a.length()).associate { a.getJSONObject(it).let { o -> o.getString("file") to o.optString("ctx") } }
        }.getOrElse { emptyMap() }
        val guide = app.guides.guide.value
        for (n in names) {
            val src = File(dir, n)
            if (!src.isFile) { Log.e(TAG, "missing $src"); continue }
            var dst = app.photos.newPhotoFile()
            while (dst.exists()) { Thread.sleep(2); dst = app.photos.newPhotoFile() }
            src.copyTo(dst)
            val type = intent.getStringExtra("type") ?: ctx[n]?.takeIf { t -> guide.types.any { it.id == t } } ?: guide.types.first().id
            // Optional per-run register line (screen-free archive tests): --es context X --es shotType mid
            intent.getStringExtra("context")?.let { app.photos.lastContext = it }
            intent.getStringExtra("shotType")?.let { app.photos.lastShotType = it }
            val id = app.photos.onSaved(dst, type, site, cloud)
            Log.i(TAG, "imported $n as $id type=$type cloudAllowed=$cloud")
            Thread.sleep(5) // distinct file names / createdAt order
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private companion object { const val TAG = "DigImport" }
}
