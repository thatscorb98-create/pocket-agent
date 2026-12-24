package com.corbin.pocketagent

import android.content.Context

/** Built-in keys injected at build time from the build environment. Empty when the build had no key. */
object BuiltInKeys {
    val gemini: String get() = BuildConfig.GOOGLE_GEMINI_API_KEY
    val nvidia: String get() = BuildConfig.NVIDIA_API_KEY

    fun normalEndpoint(): Endpoint? {
        // Local test hook only: a debug build can point Normal mode at a fake local server.
        // Release builds from CI leave MOCK_BASE_URL empty, so this does nothing in production.
        val mock = BuildConfig.MOCK_BASE_URL.trim()
        if (mock.isNotEmpty()) return Endpoints.custom(mock, "mock-key", "mock-model")
        return Endpoints.normal(gemini, nvidia)
    }

    fun hasAny(): Boolean = normalEndpoint() != null

    /** Short status for the Settings screen. Never shows the key itself. */
    fun statusLine(): String {
        val ep = normalEndpoint() ?: return "Built-in model key: missing in this build"
        return "Built-in model key: ${ep.displayName} (${ep.model})"
    }
}

/** Custom OpenAI-compatible endpoint for abliterated mode. Saved on the phone only. */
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
