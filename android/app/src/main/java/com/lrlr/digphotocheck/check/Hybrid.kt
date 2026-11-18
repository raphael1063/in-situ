package com.lrlr.digphotocheck.check

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.content
import com.lrlr.digphotocheck.Ai
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * On-device first; the site's cloud consent picks the Firebase AI Logic inference mode.
 *
 *  - Consent ON  → InferenceMode.PREFER_ON_DEVICE. Gemini Nano answers when it can; when it can't (declines the
 *    photo, is busy, or isn't on this phone) the Firebase SDK itself sends the same request to [Ai.CLOUD_MODEL].
 *    The response's inferenceSource tells us which side answered. Cloud overload/timeout is retried once.
 *  - Consent OFF → InferenceMode.ONLY_ON_DEVICE. BUSY (ML Kit GenAiException code 9) or quota (27) is retried on
 *    device up to [BUSY_RETRIES] times; anything else means "not checked on device" and nothing leaves the phone.
 * One call at a time (Nano runs one photo at a time anyway).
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
            // Any mode that can reach the cloud gets a 45 s request timeout (SDK default 180 s): one hung cloud
            // request blocked the photo queue for 3 min.
            Ai.model(mode, system = system, maxOutputTokens = maxTokens,
                timeoutMs = if (mode == InferenceMode.ONLY_ON_DEVICE) null else CLOUD_TIMEOUT_MS)
        }
    }

    suspend fun ask(image: Bitmap, prompt: String, system: String, maxTokens: Int, cloudAllowed: Boolean): Outcome = lock.withLock {
        val c = content { image(image); text(prompt) }
        if (cloudAllowed) preferOnDevice(c, system, maxTokens) else onlyOnDevice(c, system, maxTokens)
    }

    private fun isCloud(source: Any?) = source.toString().contains("CLOUD", true)

    /** Consent ON: the SDK's own hybrid routing (Nano first, cloud when Nano can't answer). */
    private suspend fun preferOnDevice(c: Content, system: String, maxTokens: Int): Outcome {
        val t0 = SystemClock.elapsedRealtime()
        repeat(2) { attempt ->
            try {
                val r = model(InferenceMode.PREFER_ON_DEVICE, system, maxTokens).generateContent(c)
                val ms = SystemClock.elapsedRealtime() - t0
                Log.i(TAG, "prefer-on-device answer inferenceSource=${r.inferenceSource} $ms ms")
                return Outcome.Answer(r.text.orEmpty(), r.inferenceSource.toString(), ms,
                    if (isCloud(r.inferenceSource)) "Nano couldn't answer → cloud" else "")
            } catch (t: Throwable) {
                Log.w(TAG, "prefer-on-device failed: code=${genAiCode(t)} ${t.javaClass.simpleName}: ${t.message?.take(200)}")
                val msg = t.message.orEmpty()
                val overloaded = msg.contains("503") || msg.contains("high demand", true) || msg.contains("overloaded", true) ||
                    t.javaClass.simpleName == "RequestTimeoutException"
                if (attempt == 0 && overloaded) delay(5_000)
                else return Outcome.NotChecked("Phone and cloud couldn't check it (${t.javaClass.simpleName})", SystemClock.elapsedRealtime() - t0)
            }
        }
        return Outcome.NotChecked("Cloud busy", SystemClock.elapsedRealtime() - t0)
    }

    /** Consent OFF: Nano only; nothing is sent. */
    private suspend fun onlyOnDevice(c: Content, system: String, maxTokens: Int): Outcome {
        val t0 = SystemClock.elapsedRealtime()
        var busy = 0
        while (true) {
            try {
                val r = model(InferenceMode.ONLY_ON_DEVICE, system, maxTokens).generateContent(c)
                Log.i(TAG, "on-device answer inferenceSource=${r.inferenceSource} ${SystemClock.elapsedRealtime() - t0} ms")
                return Outcome.Answer(r.text.orEmpty(), r.inferenceSource.toString(), SystemClock.elapsedRealtime() - t0,
                    if (busy > 0) "on device after $busy busy retries" else "")
            } catch (t: Throwable) {
                val code = genAiCode(t)
                Log.w(TAG, "on-device failed code=$code ${t.javaClass.simpleName}: ${t.message?.take(160)}")
                if ((code == 9 || code == 27) && busy < BUSY_RETRIES) { delay(BUSY_WAIT_MS[busy]); busy++; continue }
                val reason = when (code) {
                    4 -> "Nano declined this photo"
                    9, 27 -> "Nano stayed busy"
                    null -> "On-device model not available (${t.javaClass.simpleName})"
                    else -> "On-device error $code"
                }
                Log.i(TAG, "no cloud call (site consent off): $reason")
                return Outcome.NotChecked(reason, SystemClock.elapsedRealtime() - t0)
            }
        }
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
