package com.corbin.pocketagent

import android.content.Context

/** Built-in keys injected at build time from the build environment. Empty when the build had no key. */
object BuiltInKeys {
    val gemini: String get() = BuildConfig.GOOGLE_GEMINI_API_KEY
    val nvidia: String get() = BuildConfig.NVIDIA_API_KEY
    val kitani: String get() = BuildConfig.KITANI_API_KEY
    val stripeRestricted: String get() = BuildConfig.STRIPE_RESTRICTED_KEY
    val stripeWebhook: String get() = BuildConfig.STRIPE_WEBHOOK_SECRET
    val agentmail: String get() = BuildConfig.AGENTMAIL_API_KEY
    val tavily: String get() = BuildConfig.TAVILY_API_KEY

    /** Hides any built-in key from text that may be shown or logged. */
    fun mask(text: String): String {
        var out = text
        for (k in listOf(stripeRestricted, stripeWebhook, agentmail, tavily, gemini, nvidia, kitani)) {
            val v = k.trim()
            if (v.length >= 6) out = out.replace(v, "[hidden]")
        }
        out = out.replace(Regex("sk_(live|test)_[A-Za-z0-9]+"), "[hidden]")
        out = out.replace(Regex("whsec_[A-Za-z0-9]+"), "[hidden]")
        out = out.replace(Regex("tvly-[A-Za-z0-9_-]+"), "[hidden]")
        out = out.replace(Regex("am_[A-Za-z0-9_-]+"), "[hidden]")
        return out
    }

    /** Presence-only status for the LRW keys. Never shows a key. */
    fun lrwStatusLine(): String {
        fun one(name: String, v: String) = name + ": " + if (v.isNotBlank()) "present" else "MISSING"
        return listOf(
            one("Tavily", tavily),
            one("Stripe", stripeRestricted),
            one("Stripe webhook", stripeWebhook),
            one("AgentMail", agentmail)
        ).joinToString(" · ")
    }

    /** All built-in endpoints in try order. */
    fun normalEndpoints(): List<Endpoint> {
        // Local test hook only: a debug build can point Normal mode at a fake local server.
        // Release builds from CI leave MOCK_BASE_URL empty, so this does nothing in production.
        val mock = BuildConfig.MOCK_BASE_URL.trim()
        if (mock.isNotEmpty()) return listOfNotNull(Endpoints.custom(mock, "mock-key", "mock-model"))
        return Endpoints.normalAll(gemini, nvidia, kitani)
    }

    fun normalEndpoint(): Endpoint? = normalEndpoints().firstOrNull()

    /** Hard-wired free Abliterated endpoint. No phone setup is needed when the build has its key. */
    fun abliteratedEndpoint(): Endpoint? {
        Endpoints.kitani(kitani)?.let { return it }
        // Local emulator proof only: a debug build pointed at the fake local server can also enter Abliterated mode.
        val mock = BuildConfig.MOCK_BASE_URL.trim()
        if (mock.isNotEmpty()) return Endpoints.custom(mock, "mock-key", "mock-model")
        return null
    }

    fun hasAny(): Boolean = normalEndpoint() != null

    fun hasAbliterated(): Boolean = abliteratedEndpoint() != null

    /** Short status for the Settings screen. Never shows the key itself. */
    fun statusLine(): String {
        val all = normalEndpoints()
        val normal = if (all.isEmpty()) {
            "Normal: missing built-in key in this build"
        } else {
            "Normal: " + all.joinToString(" then ") { "${it.displayName} (${it.model})" }
        }
        val ab = Endpoints.kitani(kitani)
        val ablit = if (ab == null) {
            "Abliterated: missing built-in key in this build"
        } else {
            "Abliterated: ${ab.displayName} (${ab.model}) built in"
        }
        return "$normal\n$ablit"
    }
}

/** Optional custom OpenAI-compatible endpoint for abliterated mode. Saved on the phone only. */
object CustomEndpointStore {
    private const val PREFS = "pocket_custom"
    private const val K_URL = "base_url"
    private const val K_KEY = "api_key"
    private const val K_MODEL = "model"

    data class Raw(val baseUrl: String, val key: String, val model: String)

    fun raw(context: Context): Raw {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Raw(
            baseUrl = p.getString(K_URL, "") ?: "",
            key = p.getString(K_KEY, "") ?: "",
            model = p.getString(K_MODEL, "") ?: ""
        )
    }

    /** Null unless base URL, key and model are all set. */
    fun endpoint(context: Context): Endpoint? {
        val r = raw(context)
        return Endpoints.custom(r.baseUrl, r.key, r.model)
    }

    fun save(context: Context, baseUrl: String, key: String, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_URL, baseUrl.trim())
            .putString(K_KEY, key.trim())
            .putString(K_MODEL, model.trim())
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
