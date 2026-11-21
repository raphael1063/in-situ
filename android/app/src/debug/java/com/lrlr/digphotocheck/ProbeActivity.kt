package com.lrlr.digphotocheck

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ondevice.DownloadStatus
import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Debug-only measurement mode (port of nano-probe's qset phase onto Firebase AI Logic).
 *   am start -S -n com.lrlr.digphotocheck/.ProbeActivity --es phase status [--es opt STABLE|PREVIEW|PREVIEW_FAST]
 *   am start -S -n com.lrlr.digphotocheck/.ProbeActivity --es phase qset --es set <set.json> --es files <list.txt>
 *        [--es dir bulk] [--es opt STABLE] [--es mode ONLY_ON_DEVICE|PREFER_ON_DEVICE|...] [--es model <cloud model>]
 *   am start -S -n com.lrlr.digphotocheck/.ProbeActivity --es phase cloud [--es image <file in bulk/>] [--es model <cloud model>]
 * Cloud calls need App Check: the debug build uses the debug provider, whose secret must be registered (see AppCheckSetup).
 * Inputs live in the app's external files dir (bulk/labels.json, set JSON, photo list, photos).
 * Output: <phase>-<time>.json in the external files dir, same row shape as nano-probe plus inferenceSource.
 * The activity keeps the screen on: on-device inference only runs while the app is in the foreground.
 */
@OptIn(PublicPreviewAPI::class)
class ProbeActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var tv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tv = TextView(this).apply { textSize = 12f; setPadding(24, 48, 24, 24) }
        setContentView(ScrollView(this).apply { addView(tv) })
        val phase = intent.getStringExtra("phase") ?: "status"
        scope.launch {
            val out = JSONObject().put("phase", phase).put("startedAt", now()).put("batteryStart", battery())
                .put("sdk", "firebase-bom 35.2.0 (firebase-ai 18.2.0, appcheck 20.1.0) + firebase-ai-ondevice 16.0.0-beta08").put("cloudModel", Ai.CLOUD_MODEL)
            try {
                when (phase) {
                    "status" -> status(out)
                    "qset" -> qsetPhase(out)
                    "cloud" -> cloudPhase(out)
                    "ocr" -> ocrPhase(out)
                    else -> out.put("error", "unknown phase")
                }
            } catch (t: Throwable) {
                out.put("fatal", err(t))
            }
            out.put("batteryEnd", battery()).put("endedAt", now())
            val f = File(getExternalFilesDir(null), "$phase-${stamp()}.json")
            f.writeText(out.toString(2))
            log("DONE ${f.absolutePath}")
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ---------- phases ----------

    /** Model status for each on-device option, download if needed, model name, warm-up and one short call. */
    private suspend fun status(out: JSONObject) {
        val st = FirebaseAIOnDevice.checkStatus()
        out.put("firebaseAIOnDeviceStatus", name(st)); log("FirebaseAIOnDevice.checkStatus=${name(st)}")
        if (st == OnDeviceModelStatus.DOWNLOADABLE || st == OnDeviceModelStatus.DOWNLOADING) {
            val events = JSONArray(); val d0 = SystemClock.elapsedRealtime()
            FirebaseAIOnDevice.download().collect { ds ->
                val e = JSONObject().put("tMs", SystemClock.elapsedRealtime() - d0).put("type", ds.javaClass.simpleName)
                when (ds) {
                    is DownloadStatus.DownloadStarted -> e.put("bytes", ds.bytesToDownload)
                    is DownloadStatus.DownloadInProgress -> e.put("bytes", ds.totalBytesDownloaded)
                    is DownloadStatus.DownloadFailed -> e.put("err", ds.toString())
                    else -> {}
                }
                if (ds !is DownloadStatus.DownloadInProgress || events.length() % 20 == 0) events.put(e)
                log("download $e")
            }
            out.put("download", events).put("statusAfter", name(FirebaseAIOnDevice.checkStatus()))
        }
        val opts = intent.getStringExtra("opt")?.let { listOf(it) } ?: listOf("STABLE", "PREVIEW", "PREVIEW_FAST")
        val per = JSONObject()
        for (o in opts) {
            val m = Ai.model(InferenceMode.ONLY_ON_DEVICE, Ai.option(o), maxOutputTokens = 64)
            val ext = m.onDeviceExtension
            val r = JSONObject()
            r.put("extStatus", runCatching { ext?.checkStatus().toString() }.getOrElse { "ERR ${it.message}" })
            r.put("modelName", runCatching { ext?.getModelName() }.getOrElse { "ERR ${it.message}" })
            val w0 = SystemClock.elapsedRealtime()
            val w = runCatching { ext?.warmUp() }
            r.put("warmUpMs", SystemClock.elapsedRealtime() - w0).put("warmUpErr", w.exceptionOrNull()?.let { err(it) })
            r.put("firstCall", timed(m, content { text("Say hello in five words.") }))
            per.put(o, r); log("opt $o $r")
        }
        out.put("options", per)
    }

    /**
     * qset: runs a question set over the photos listed in <dir>/<files>, same format as nano-probe.
     * Set JSON: {"contexts": {rctx: text}, "calls": [{"id", "system" ({CTX} allowed, "" = none), "prompt", "max_tokens"}]}.
     * One GenerativeModel per (system instruction, max tokens), since config is fixed per instance. ~1s between calls.
     */
    private suspend fun qsetPhase(out: JSONObject) {
        val dir = File(getExternalFilesDir(null), intent.getStringExtra("dir") ?: "bulk")
        val setName = intent.getStringExtra("set") ?: error("--es set required")
        val qs = JSONObject(File(dir, setName).readText())
        val files = File(dir, intent.getStringExtra("files") ?: error("--es files required")).readLines()
            .map { it.trim() }.filter { it.isNotEmpty() }
        val labels = JSONArray(File(dir, "labels.json").readText())
        val rctx = (0 until labels.length()).associate { labels.getJSONObject(it).let { l -> l.getString("file") to l.getString("rctx") } }
        val ctxs = qs.optJSONObject("contexts") ?: JSONObject()
        val calls = qs.getJSONArray("calls")
        val mode = Ai.mode(intent.getStringExtra("mode")); val opt = Ai.option(intent.getStringExtra("opt"))
        val cm = intent.getStringExtra("model") ?: Ai.CLOUD_MODEL
        out.put("cloudModel", cm).put("appCheckProvider", AppCheckSetup.PROVIDER)
        out.put("set", setName).put("filesList", intent.getStringExtra("files")).put("setJson", qs)
            .put("mode", mode.toString()).put("modelOption", opt.toString())
        val models = HashMap<Pair<String, Int>, GenerativeModel>()
        val rows = JSONArray()
        fun tempC10() = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        files.forEachIndexed { i, file ->
            // Long runs overheat the phone (charging stops near 50 C): pause above 45 C until under 40 C.
            if (tempC10() > 450) { log("cooling ${tempC10()}"); while (tempC10() > 400) delay(60_000) }
            val bmp = BitmapFactory.decodeFile(File(dir, file).absolutePath)
            for (c in 0 until calls.length()) {
                val call = calls.getJSONObject(c)
                val sys = call.optString("system", "").replace("{CTX}", ctxs.optString(rctx[file] ?: "", "")).trim()
                val maxTok = call.optInt("max_tokens", 256)
                val m = models.getOrPut(sys to maxTok) { Ai.model(mode, opt, sys, maxTok, cm) }
                if (i == 0 && c == 0) out.put("modelName", runCatching { m.onDeviceExtension?.getModelName() }.getOrNull())
                // Optional reference image (one-shot): "ref" = file in the same dir, "refText" = what it shows.
                val ref = call.optString("ref", "").takeIf { it.isNotEmpty() }?.let { BitmapFactory.decodeFile(File(dir, it).absolutePath) }
                val r = patient(m, if (ref == null) content { image(bmp); text(call.getString("prompt")) }
                    else content { text(call.optString("refText", "Example:")); image(ref); text(call.optString("photoText", "Photo to check:")); image(bmp); text(call.getString("prompt")) })
                    .put("file", file).put("call", call.getString("id"))
                rows.put(r)
                delay(1_000)
            }
            if (i % 5 == 0) log("qset $setName ${i + 1}/${files.size} last=${rows.optJSONObject(rows.length() - 1)?.optString("inferenceSource")}")
        }
        out.put("rows", rows)
    }

    /**
     * ocr: board-reading variants over <dir>/<files> (no model calls, runs on any device).
     *   am start -S -n com.lrlr.digphotocheck/.ProbeActivity --es phase ocr --es dir archive --es files <list.txt>
     * Variants: r1600 (current), r3200, tiles (2x2 overlapping tiles of a 3200 px copy, each OCR'd on its own).
     */
    private suspend fun ocrPhase(out: JSONObject) {
        val dir = File(getExternalFilesDir(null), intent.getStringExtra("dir") ?: "archive")
        val files = File(dir, intent.getStringExtra("files") ?: error("--es files required")).readLines().map { it.trim() }.filter { it.isNotEmpty() }
        val rec = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
        suspend fun ocr(b: android.graphics.Bitmap): List<String> = kotlinx.coroutines.suspendCancellableCoroutine { c ->
            rec.process(com.google.mlkit.vision.common.InputImage.fromBitmap(b, 0))
                .addOnSuccessListener { t -> c.resumeWith(Result.success(t.textBlocks.flatMap { it.lines }.map { it.text })) }
                .addOnFailureListener { c.resumeWith(Result.success(emptyList())) }
        }
        suspend fun ocrLines(b: android.graphics.Bitmap): List<com.google.mlkit.vision.text.Text.Line> = kotlinx.coroutines.suspendCancellableCoroutine { c ->
            rec.process(com.google.mlkit.vision.common.InputImage.fromBitmap(b, 0))
                .addOnSuccessListener { t -> c.resumeWith(Result.success(t.textBlocks.flatMap { it.lines })) }
                .addOnFailureListener { c.resumeWith(Result.success(emptyList())) }
        }
        val rows = JSONArray()
        files.forEachIndexed { i, f ->
            val file = File(dir, f)
            val row = JSONObject().put("file", f)
            for ((name, run) in listOf<Pair<String, suspend () -> List<String>>>(
                "r1600" to { ocr(com.lrlr.digphotocheck.vision.Gray.decodeUpright(file, 1600)) },
                "r3200" to { ocr(com.lrlr.digphotocheck.vision.Gray.decodeUpright(file, 3200)) },
                "tiles" to {
                    val b = com.lrlr.digphotocheck.vision.Gray.decodeUpright(file, 3200)
                    val tw = (b.width * 0.6).toInt(); val th = (b.height * 0.6).toInt()
                    val lines = mutableListOf<String>()
                    for (x in listOf(0, b.width - tw)) for (y in listOf(0, b.height - th))
                        lines += ocr(android.graphics.Bitmap.createBitmap(b, x, y, tw, th))
                    lines
                },
                "tiles3" to {
                    // 3x3 overlapping tiles; small photos are first scaled up so a tile is >= 1000 px.
                    var b = com.lrlr.digphotocheck.vision.Gray.decodeUpright(file, 3200)
                    if (maxOf(b.width, b.height) < 2400) { val k = 2400f / maxOf(b.width, b.height); b = android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) }
                    val tw = (b.width * 0.42).toInt(); val th = (b.height * 0.42).toInt()
                    val lines = mutableListOf<String>()
                    for (x in listOf(0, (b.width - tw) / 2, b.width - tw)) for (y in listOf(0, (b.height - th) / 2, b.height - th))
                        lines += ocr(android.graphics.Bitmap.createBitmap(b, x, y, tw, th))
                    lines
                },
                "zoom" to {
                    // Two passes: 2x2 tiles find where text is, then each text cluster is cut from the 3200 px copy,
                    // scaled so the crop's long side is 1200 px, and read again.
                    val b = com.lrlr.digphotocheck.vision.Gray.decodeUpright(file, 3200)
                    val tw = (b.width * 0.6).toInt(); val th = (b.height * 0.6).toInt()
                    val boxes = mutableListOf<android.graphics.Rect>(); val lines = mutableListOf<String>()
                    for (x in listOf(0, b.width - tw)) for (y in listOf(0, b.height - th)) {
                        val t = ocrLines(android.graphics.Bitmap.createBitmap(b, x, y, tw, th))
                        t.forEach { l -> lines += l.text; l.boundingBox?.let { r -> r.offset(x, y); boxes += r } }
                    }
                    // Merge nearby boxes into clusters.
                    val clusters = mutableListOf<android.graphics.Rect>()
                    boxes.sortedByDescending { it.height() }.forEach { r ->
                        val pad = r.height() * 3
                        val c = clusters.firstOrNull { android.graphics.Rect(it).apply { inset(-pad, -pad) }.intersect(r) }
                        if (c != null) c.union(r) else clusters += android.graphics.Rect(r)
                    }
                    clusters.take(4).forEach { c ->
                        val pad = maxOf(c.width(), c.height()) / 4
                        val r = android.graphics.Rect(c).apply { inset(-pad, -pad) }
                        r.intersect(0, 0, b.width, b.height)
                        row.put("crops", (row.optJSONArray("crops") ?: JSONArray()).put(JSONArray(listOf(r.left * 1000 / b.width, r.top * 1000 / b.height, r.right * 1000 / b.width, r.bottom * 1000 / b.height))))
                        if (r.width() > 8 && r.height() > 8) {
                            var crop = android.graphics.Bitmap.createBitmap(b, r.left, r.top, r.width(), r.height())
                            val k = 1200f / maxOf(crop.width, crop.height)
                            if (k > 1f) crop = android.graphics.Bitmap.createScaledBitmap(crop, (crop.width * k).toInt(), (crop.height * k).toInt(), true)
                            lines += ocr(crop)
                            // Post-processing variants of the same crop, each recorded separately.
                            for ((pn, pb) in ppVariants(crop)) {
                                val arr = row.optJSONObject("pp")?.optJSONArray(pn) ?: JSONArray()
                                ocr(pb).forEach { arr.put(it) }
                                row.put("pp", (row.optJSONObject("pp") ?: JSONObject()).put(pn, arr))
                            }
                        }
                    }
                    lines
                },
            )) {
                val t0 = SystemClock.elapsedRealtime()
                val lines = runCatching { run() }.getOrElse { listOf("ERR ${it.message}") }
                row.put(name, JSONObject().put("lines", JSONArray(lines)).put("ms", SystemClock.elapsedRealtime() - t0))
            }
            rows.put(row)
            if (i % 10 == 0) log("ocr ${i + 1}/${files.size}")
        }
        out.put("rows", rows)
    }

    private fun ppVariants(src: android.graphics.Bitmap): List<Pair<String, android.graphics.Bitmap>> {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val g = IntArray(w * h) { val c = px[it]; (299 * ((c shr 16) and 255) + 587 * ((c shr 8) and 255) + 114 * (c and 255)) / 1000 }
        val sorted = g.sortedArray(); val lo = sorted[g.size / 50]; val hi = maxOf(sorted[g.size - 1 - g.size / 50], lo + 1)
        fun mk(f: (Int) -> Int) = android.graphics.Bitmap.createBitmap(IntArray(w * h) { val v = f(g[it]).coerceIn(0, 255); (0xFF shl 24) or (v shl 16) or (v shl 8) or v }, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val contrast = mk { (it - lo) * 255 / (hi - lo) }
        val invert = mk { 255 - (it - lo) * 255 / (hi - lo) }
        val mean = g.average()
        val binar = mk { if (it > mean) 255 else 0 }
        fun rot(b: android.graphics.Bitmap, d: Float) = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(d) }, true)
        val big = android.graphics.Bitmap.createScaledBitmap(contrast, w * 2, h * 2, true)
        return listOf("contrast" to contrast, "invert" to invert, "binary" to binar, "rot90" to rot(contrast, 90f), "rot270" to rot(contrast, 270f), "up2x" to big)
    }

    /** Cloud sanity check: ONLY_IN_CLOUD text call, and one image call if --es image is given. */
    private suspend fun cloudPhase(out: JSONObject) {
        val cm = intent.getStringExtra("model") ?: Ai.CLOUD_MODEL
        out.put("cloudModel", cm).put("appCheckProvider", AppCheckSetup.PROVIDER)
        val m = Ai.model(InferenceMode.ONLY_IN_CLOUD, cloudModel = cm)
        val rows = JSONArray()
        rows.put(overloadRetry(m, content { text("Reply with exactly: OK") }).put("kind", "text"))
        log("cloud text ${rows.optJSONObject(0)}")
        intent.getStringExtra("image")?.let { name ->
            val bmp = BitmapFactory.decodeFile(File(File(getExternalFilesDir(null), "bulk"), name).absolutePath)
            val r = overloadRetry(m, content {
                image(bmp)
                text("Check this archaeology photo. Answer with only a JSON object: {\"find_present\": true or false, \"main_find\": short string or \"none\", \"scale_visible\": true or false}.")
            }).put("kind", "image").put("file", name)
            rows.put(r); log("cloud image $r")
        }
        out.put("rows", rows)
    }

    // ---------- helpers ----------

    /** Non-streaming call; on cloud "high demand"/503/429 waits 20s and retries (max 6), recording each attempt's error. */
    private suspend fun overloadRetry(m: GenerativeModel, c: Content): JSONObject {
        val attempts = JSONArray()
        while (true) {
            val r = timed(m, c, stream = false)
            val msg = r.optJSONObject("error")?.optString("message").orEmpty()
            val overloaded = msg.contains("high demand", true) || msg.contains("overloaded", true) ||
                msg.contains("503") || msg.contains("429") || msg.contains("Deadline expired", true) || msg.contains("RESOURCE_EXHAUSTED")
            if (!overloaded || attempts.length() >= 6) return r.put("overloadRetries", attempts.length()).put("overloadErrors", attempts)
            attempts.put(JSONObject().put("totalMs", r.optLong("totalMs")).put("message", msg.take(160)))
            log("cloud overloaded, retry ${attempts.length()} in 20s")
            delay(20_000)
        }
    }

    /** Like timed(), but on BUSY/quota waits 30s and retries (max 40 times), recording the wait. */
    private suspend fun patient(m: GenerativeModel, c: Content): JSONObject {
        var waited = 0L; var tries = 0
        while (true) {
            val r = timed(m, c)
            val e = r.optJSONObject("error")
            val code = e?.optInt("code", -999)
            val busy = code == 9 || code == 27 || (e?.optString("chain")?.contains("BUSY", ignoreCase = true) == true)
            if (e != null && busy && tries < 40) {
                if (tries == 0) log("quota/busy code=$code, waiting")
                tries++; delay(30_000); waited += 30_000; continue
            }
            return r.put("busyRetries", tries).put("busyWaitMs", waited)
        }
    }

    /** Streams when [stream] so the first chunk time can be recorded (same timing method as nano-probe). */
    private suspend fun timed(m: GenerativeModel, c: Content, stream: Boolean = true): JSONObject {
        val r = JSONObject()
        val t0 = SystemClock.elapsedRealtime()
        val sb = StringBuilder()
        var ttft = -1L
        var finish: String? = null
        val sources = LinkedHashSet<String>()
        try {
            if (stream) {
                m.generateContentStream(c).collect { resp ->
                    if (ttft < 0) ttft = SystemClock.elapsedRealtime() - t0
                    sources.add(resp.inferenceSource.toString())
                    resp.candidates.firstOrNull()?.let { cand ->
                        cand.content.parts.forEach { p -> (p as? com.google.firebase.ai.type.TextPart)?.let { sb.append(it.text) } }
                        cand.finishReason?.let { finish = it.name }
                    }
                }
            } else {
                val resp = m.generateContent(c)
                sources.add(resp.inferenceSource.toString())
                sb.append(resp.text ?: "")
                finish = resp.candidates.firstOrNull()?.finishReason?.name
            }
        } catch (t: Throwable) {
            r.put("error", err(t))
        }
        val total = SystemClock.elapsedRealtime() - t0
        if (ttft >= 0) r.put("ttftMs", ttft)
        r.put("totalMs", total).put("chars", sb.length).put("text", sb.toString()).put("finishReason", finish)
            .put("inferenceSource", sources.joinToString("+").ifEmpty { null })
        return r
    }

    /** Records the exception chain; pulls ML Kit GenAiException.errorCode by reflection (not a direct dependency). */
    private fun err(t: Throwable): JSONObject {
        val o = JSONObject().put("class", t.javaClass.name).put("message", t.message?.take(1200))
        val chain = StringBuilder()
        var c: Throwable? = t
        while (c != null) {
            chain.append(c.javaClass.simpleName).append(": ").append(c.message?.take(160)).append(" <- ")
            if (c.javaClass.name.endsWith("GenAiException")) {
                runCatching { o.put("code", c.javaClass.getMethod("getErrorCode").invoke(c)) }
                runCatching { o.put("aiCoreCode", c.javaClass.getMethod("getAiCoreErrorCode").invoke(c)) }
            }
            c = c.cause
        }
        return o.put("chain", chain.toString().take(900))
    }

    private fun name(s: OnDeviceModelStatus) = when (s) {
        OnDeviceModelStatus.AVAILABLE -> "AVAILABLE"; OnDeviceModelStatus.DOWNLOADABLE -> "DOWNLOADABLE"
        OnDeviceModelStatus.DOWNLOADING -> "DOWNLOADING"; OnDeviceModelStatus.UNAVAILABLE -> "UNAVAILABLE"; else -> s.toString()
    }

    private fun battery(): JSONObject {
        val bm = getSystemService(BatteryManager::class.java)
        return JSONObject().put("level", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("charging", bm.isCharging)
    }

    private fun now() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date())
    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    private suspend fun log(s: String) {
        Log.i("DIGPROBE", s)
        withContext(Dispatchers.Main) { tv.append(s.take(400) + "\n") }
    }
}
