package com.lrlr.digphotocheck

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import com.lrlr.digphotocheck.check.GuideWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Debug-only: write the whole site guide with the cloud model from the D2 reference photos (TUNE half, fixed rule:
 * 3 per type + 3 empty), exactly as the Guide screen does for one type, and save it to external files/guide-gen-*.json
 * so it can be measured with the probe. Does not change the app's stored guide unless --ez apply true.
 *
 *   am start -n com.lrlr.digphotocheck/.DebugGuideActivity [--ez apply true]
 */
class DebugGuideActivity : ComponentActivity() {
    private val refs = mapOf(
        "hoard" to listOf("coin_02", "coin_04", "coin_05"), "burial" to listOf("burial_02", "burial_03", "burial_05"),
        "metal" to listOf("metal_03", "metal_05", "metal_06"), "lithic" to listOf("lithic_01", "lithic_03", "lithic_04"),
        "pottery" to listOf("pottery_01", "pottery_02", "pottery_05"))
    private val empties = listOf("empty_02", "empty_03", "empty_07")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = application as DigApp
        val dir = File(getExternalFilesDir(null), "bulk")
        fun bmp(n: String) = BitmapFactory.decodeFile(File(dir, "$n.jpg").absolutePath)
        lifecycleScope.launch {
            val out = JSONObject(); val meta = JSONObject()
            val guide = app.guides.bundled()
            for ((id, names) in refs) {
                val t = guide.type(id)
                try {
                    val d = withContext(Dispatchers.Default) { GuideWriter.write(names.map(::bmp), empties.map(::bmp), t.label, t.userSentence) }
                    out.put(id, d.text); meta.put(id, JSONObject().put("ms", d.ms).put("attempts", d.attempts))
                    Log.i(TAG, "type=$id ms=${d.ms} attempts=${d.attempts}\n${d.text}")
                    if (intent.getBooleanExtra("apply", false)) app.guides.updateType(id, d.text, t.userSentence, "Written by ${Ai.CLOUD_MODEL} from reference photos")
                } catch (e: Throwable) { Log.e(TAG, "type=$id failed", e); meta.put(id, JSONObject().put("error", e.toString())) }
            }
            val f = File(getExternalFilesDir(null), "guide-gen-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".json")
            f.writeText(JSONObject().put("model", Ai.CLOUD_MODEL).put("contexts", out).put("meta", meta).toString(1))
            Log.i(TAG, "done ${f.name}")
            finish()
        }
    }
    private companion object { const val TAG = "DigGuide" }
}
