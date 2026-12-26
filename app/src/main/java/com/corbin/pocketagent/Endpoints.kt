package com.corbin.pocketagent

/** One model endpoint the app can talk to. */
data class Endpoint(
    val provider: String, // "gemini", "nvidia", "kitani" or "custom"
    val displayName: String,
    val baseUrl: String,
    val key: String,
    val model: String,
    val supportsImages: Boolean = provider == "gemini" || provider == "custom"
)

object Endpoints {
    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val NVIDIA_BASE = "https://integrate.api.nvidia.com/v1"
    // Kitani free tier: 200 requests/day, 20/min, no card. Model is an abliterated Qwen4 35B.
    const val KITANI_BASE = "https://api.kitani.ai/v1"
    const val KITANI_MODEL = "qwen/qwen4-35b-a3b-abliterated"
    // Pollinations Free API Classic image route: no key, one image per 45 s, sana model, 768x768 max.
    const val POLLINATIONS_IMAGE_BASE = "https://image.pollinations.ai/prompt/"
    const val POLLINATIONS_MODEL = "sana"

    // On 2026-12-24: gemini-2.5-flash returned HTTP 404 ("no longer available to new users",
    // use gemini-3.5-flash-lite) and meta/llama-3.3-70b-instruct on NVIDIA returned HTTP 410
    // (end of life). The built-in endpoints now use the models the providers list as live.
    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
    const val NVIDIA_MODEL = "qwen/qwen4-35b-a3b"

    fun gemini(key: String, model: String = GEMINI_MODEL): Endpoint? {
        val k = key.trim()
        if (k.isEmpty()) return null
        return Endpoint("gemini", "Gemini", GEMINI_BASE, k, model.trim().ifBlank { GEMINI_MODEL })
    }

    fun nvidia(key: String, model: String = NVIDIA_MODEL): Endpoint? {
        val k = key.trim()
        if (k.isEmpty()) return null
        val m = model.trim().ifBlank { NVIDIA_MODEL }
        return Endpoint("nvidia", "NVIDIA", NVIDIA_BASE, k, m, supportsImages = modelLooksVision(m))
    }

    /** Hard-wired free Abliterated model. Null when this build has no Kitani key. */
    fun kitani(key: String, model: String = KITANI_MODEL): Endpoint? {
        val k = key.trim()
        if (k.isEmpty()) return null
        return Endpoint("kitani", "Kitani", KITANI_BASE, k, model.trim().ifBlank { KITANI_MODEL }, supportsImages = false)
    }

    /** NVIDIA fallback only takes images when the model id says it is a vision model. */
    fun modelLooksVision(model: String): Boolean {
        val m = model.lowercase()
        return m.contains("vision") || m.contains("-vl") || m.contains("vl-") || m.contains("multimodal") || m.contains("llava")
    }

    /** Endpoints that can take an image message, in normal try order. */
    fun forAttachments(endpoints: List<Endpoint>, hasImages: Boolean): List<Endpoint> =
        if (!hasImages) endpoints else endpoints.filter { it.supportsImages }

    /** Built-in model for normal mode: Gemini first, then NVIDIA. Null if this build has no key. */
    fun normal(geminiKey: String, nvidiaKey: String): Endpoint? = normalAll(geminiKey, nvidiaKey).firstOrNull()

    /** All built-in endpoints to try in order: Gemini first, then NVIDIA, then Kitani. */
    fun normalAll(geminiKey: String, nvidiaKey: String, kitaniKey: String = ""): List<Endpoint> =
        listOfNotNull(gemini(geminiKey), nvidia(nvidiaKey), kitani(kitaniKey))

    /**
     * Custom OpenAI-compatible endpoint for abliterated mode.
     * Returns null unless base URL, key and model are all set.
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

    fun pollinationsImageUrl(prompt: String, seed: Long, width: Int = 768, height: Int = width): String {
        val encoded = java.net.URLEncoder.encode(prompt.trim(), "UTF-8").replace("+", "%20")
        return POLLINATIONS_IMAGE_BASE + encoded + "?width=${width.coerceIn(256, 768)}&height=${height.coerceIn(256, 768)}&seed=$seed&nologo=true"
    }
}
