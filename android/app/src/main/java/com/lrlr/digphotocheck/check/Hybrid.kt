package com.lrlr.digphotocheck.check

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.content
import com.lrlr.digphotocheck.Ai
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * On-device first, cloud only with the site's consent.
 *
 * All checks use InferenceMode.ONLY_ON_DEVICE (not PREFER_ON_DEVICE, which would send every on-device failure to the
 * cloud on its own). The app decides:
 *  - BUSY (ML Kit GenAiException code 9) or quota (27): wait and retry on device, up to [BUSY_RETRIES] times.
 *  - Refusal (code 4), repeated BUSY, model unavailable or any other on-device error: cloud (ONLY_IN_CLOUD,
 *    [Ai.CLOUD_MODEL]) if the site allows it; otherwise no cloud call, the result is "not checked on device".
 * One on-device call at a time (Nano runs one photo at a time anyway).
 */
@OptIn(PublicPreviewAPI::class)
object Hybrid {
    private const val TAG = "DigHybrid"
    const val BUSY_RETRIES = 3
    const val CLOUD_TIMEOUT_MS = 45_000L
    private val BUSY_WAIT_MS = longArrayOf(2_000, 4_000, 8_000)

    sealed interface Outcome {
        val ms: Long
        data class Answer(val text: String, val source: String, override val ms: Long, val note: String = "") : Outcome
        /** On-device could not answer and the cloud was not allowed (or failed). */
        data class NotChecked(val reason: String, override val ms: Long) : Outcome
    }

    private val lock = Mutex()
    private val models = HashMap<Triple<InferenceMode, String, Int>, GenerativeModel>()

    private fun model(mode: InferenceMode, system: String, maxTokens: Int) = synchronized(models) {
        models.getOrPut(Triple(mode, system, maxTokens)) {
            // Cloud calls get a 45 s request timeout (SDK default 180 s): one hung request blocked the photo queue for 3 min.
            Ai.model(mode, system = system, maxOutputTokens = maxTokens, timeoutMs = if (mode == InferenceMode.ONLY_IN_CLOUD) CLOUD_TIMEOUT_MS else null)
        }
    }

    suspend fun ask(image: Bitmap, prompt: String, system: String, maxTokens: Int, cloudAllowed: Boolean): Outcome = lock.withLock {
        val t0 = SystemClock.elapsedRealtime()
        val c = content { image(image); text(prompt) }
        var busy = 0
        var reason: String
        while (true) {
            try {
                val r = model(InferenceMode.ONLY_ON_DEVICE, system, maxTokens).generateContent(c)
                Log.i(TAG, "on-device answer inferenceSource=${r.inferenceSource} ${SystemClock.elapsedRealtime() - t0} ms")
                return@withLock Outcome.Answer(r.text.orEmpty(), r.inferenceSource.toString(), SystemClock.elapsedRealtime() - t0,
                    if (busy > 0) "on device after $busy busy retries" else "")
            } catch (t: Throwable) {
                val code = genAiCode(t)
                Log.w(TAG, "on-device failed code=$code ${t.javaClass.simpleName}: ${t.message?.take(160)}")
                if ((code == 9 || code == 27) && busy < BUSY_RETRIES) { delay(BUSY_WAIT_MS[busy]); busy++; continue }
                reason = when (code) {
                    4 -> "Nano declined this photo"
                    9, 27 -> "Nano stayed busy"
                    null -> "On-device model not available (${t.javaClass.simpleName})"
                    else -> "On-device error $code"
                }
                break
            }
        }
        if (!cloudAllowed) {
            Log.i(TAG, "no cloud call (site consent off): $reason")
            return@withLock Outcome.NotChecked(reason, SystemClock.elapsedRealtime() - t0)
        }
        cloud(c, system, maxTokens, t0, reason)
    }

    private suspend fun cloud(c: com.google.firebase.ai.type.Content, system: String, maxTokens: Int, t0: Long, why: String): Outcome {
        repeat(2) { attempt ->
            Log.i(TAG, "cloud call ${Ai.CLOUD_MODEL} attempt ${attempt + 1} ($why)")
            try {
                val r = model(InferenceMode.ONLY_IN_CLOUD, system, maxTokens).generateContent(c)
                Log.i(TAG, "cloud answer inferenceSource=${r.inferenceSource} ${SystemClock.elapsedRealtime() - t0} ms")
                return Outcome.Answer(r.text.orEmpty(), r.inferenceSource.toString(), SystemClock.elapsedRealtime() - t0, "$why → cloud")
            } catch (t: Throwable) {
                Log.w(TAG, "cloud failed: ${t.javaClass.simpleName}: ${t.message?.take(200)}")
                val msg = t.message.orEmpty()
                val overloaded = msg.contains("503") || msg.contains("high demand", true) || msg.contains("overloaded", true) ||
                    t.javaClass.simpleName == "RequestTimeoutException" // retried once

                if (attempt == 0 && overloaded) delay(5_000)
                else return Outcome.NotChecked("$why; cloud failed (${t.javaClass.simpleName})", SystemClock.elapsedRealtime() - t0)
            }
        }
        return Outcome.NotChecked("$why; cloud busy", SystemClock.elapsedRealtime() - t0)
    }

    /** ML Kit GenAiException.errorCode from the cause chain (reflection: ML Kit is not a direct dependency). */
    fun genAiCode(t: Throwable): Int? {
        var c: Throwable? = t
        while (c != null) {
            if (c.javaClass.name.endsWith("GenAiException"))
                return runCatching { c.javaClass.getMethod("getErrorCode").invoke(c) as Int }.getOrNull()
            c = c.cause
        }
        return null
    }

    /** Cloud-only text+images call (site guide generation). Caller must have the user's explicit confirmation. */
    suspend fun cloudOnly(images: List<Bitmap>, prompt: String, maxTokens: Int = 700): String {
        val c = content { images.forEach { image(it) }; text(prompt) }
        return model(InferenceMode.ONLY_IN_CLOUD, "", maxTokens).generateContent(c).text.orEmpty()
    }
}
