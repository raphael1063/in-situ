package com.lrlr.digphotocheck

import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.content

/**
 * Firebase AI Logic entry point (Gemini Developer API backend + hybrid on-device Gemini Nano).
 * A GenerativeModel's config is fixed for its lifetime, so callers create one per (mode, system instruction, max tokens).
 */
@OptIn(PublicPreviewAPI::class)
object Ai {
    /** Cloud model behind PREFER_ON_DEVICE (site consent on) and guide generation (Gemini Developer API, "billing not required"). gemini-3.8-flash had a 20/day free limit (experiments/firebase-D1). */
    const val CLOUD_MODEL = "gemini-3.5-flash-lite"

    fun option(name: String?): OnDeviceModelOption = when (name?.uppercase()) {
        "PREVIEW" -> OnDeviceModelOption.PREVIEW
        "PREVIEW_FAST" -> OnDeviceModelOption.PREVIEW_FAST
        else -> OnDeviceModelOption.STABLE
    }

    fun mode(name: String?): InferenceMode = when (name?.uppercase()) {
        "PREFER_ON_DEVICE" -> InferenceMode.PREFER_ON_DEVICE
        "PREFER_IN_CLOUD" -> InferenceMode.PREFER_IN_CLOUD
        "ONLY_IN_CLOUD" -> InferenceMode.ONLY_IN_CLOUD
        else -> InferenceMode.ONLY_ON_DEVICE
    }

    fun model(
        mode: InferenceMode,
        option: OnDeviceModelOption = OnDeviceModelOption.STABLE,
        system: String? = null,
        maxOutputTokens: Int? = null,
        cloudModel: String = CLOUD_MODEL,
        timeoutMs: Long? = null,
    ): GenerativeModel = Firebase.ai(
        backend = GenerativeBackend.googleAI(),
        // Limited-use App Check tokens (recommended in firebase.google.com/docs/ai-logic/app-check) so replay
        // protection can be turned on later without an app update.
        useLimitedUseAppCheckTokens = true,
    ).generativeModel(
        modelName = cloudModel,
        systemInstruction = system?.takeIf { it.isNotBlank() }?.let { content { text(it) } },
        requestOptions = timeoutMs?.let { RequestOptions(timeoutInMillis = it) } ?: RequestOptions(),
        onDeviceConfig = OnDeviceConfig(mode = mode, maxOutputTokens = maxOutputTokens, modelOption = option),
    )
}
