package com.corbin.pocketagent

/** One model endpoint the app can talk to. */
data class Endpoint(
    val provider: String, // "gemini", "nvidia" or "custom"
    val displayName: String,
    val baseUrl: String,
    val key: String,
    val model: String
)

object Endpoints {
    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val NVIDIA_BASE = "https://integrate.api.nvidia.com/v1"
    const val GEMINI_MODEL = "gemini-2.5-flash"
    const val NVIDIA_MODEL = "meta/llama-3.3-70b-instruct"

    fun gemini(key: String, model: String = GEMINI_MODEL): Endpoint? {
        val k = key.trim()
        if (k.isEmpty()) return null
        return Endpoint("gemini", "Gemini", GEMINI_BASE, k, model.trim().ifBlank { GEMINI_MODEL })
    }

    fun nvidia(key: String, model: String = NVIDIA_MODEL): Endpoint? {
        val k = key.trim()
        if (k.isEmpty()) return null
        return Endpoint("nvidia", "NVIDIA", NVIDIA_BASE, k, model.trim().ifBlank { NVIDIA_MODEL })
    }

    /** Built-in model for normal mode: Gemini first, then NVIDIA. Null if this build has no key. */
    fun normal(geminiKey: String, nvidiaKey: String): Endpoint? =
        gemini(geminiKey) ?: nvidia(nvidiaKey)

    /**
     * Custom OpenAI-compatible endpoint for abliterated mode.
     * Returns null unless base URL, key and model are all set, so the mode stays off.
     */
    fun custom(baseUrl: String, key: String, model: String): Endpoint? {
        val u = baseUrl.trim().trimEnd('/')
        val k = key.trim()
        val m = model.trim()
        if (u.isEmpty() || k.isEmpty() || m.isEmpty()) return null
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null
        return Endpoint("custom", "Custom", u, k, m)
    }

    fun chatCompletionsUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/') + "/chat/completions"

    fun geminiUrl(baseUrl: String, model: String): String =
        baseUrl.trim().trimEnd('/') + "/models/" + model.trim() + ":generateContent"
}
