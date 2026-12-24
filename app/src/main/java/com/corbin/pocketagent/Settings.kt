package com.corbin.pocketagent

import android.content.Context

/** App settings stored in private SharedPreferences on the phone. Keys never touch the repo. */
data class AppSettings(
    val provider: String, // "gemini" or "nvidia"
    val geminiKey: String,
    val geminiModel: String,
    val nvidiaKey: String,
    val nvidiaModel: String,
    val maxSteps: Int
) {
    fun activeKey(): String = if (provider == "nvidia") nvidiaKey else geminiKey
    fun activeModel(): String = if (provider == "nvidia") nvidiaModel else geminiModel
    fun isConfigured(): Boolean = activeKey().isNotBlank()

    companion object {
        const val PREFS = "pocket_settings"
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_NVIDIA_MODEL = "meta/llama-3.3-70b-instruct"

        fun load(context: Context): AppSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AppSettings(
                provider = p.getString("provider", "gemini") ?: "gemini",
                geminiKey = p.getString("gemini_key", "") ?: "",
                geminiModel = p.getString("gemini_model", DEFAULT_GEMINI_MODEL) ?: DEFAULT_GEMINI_MODEL,
                nvidiaKey = p.getString("nvidia_key", "") ?: "",
                nvidiaModel = p.getString("nvidia_model", DEFAULT_NVIDIA_MODEL) ?: DEFAULT_NVIDIA_MODEL,
                maxSteps = p.getInt("max_steps", 8).coerceIn(1, 20)
            )
        }

        fun save(context: Context, s: AppSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("provider", s.provider)
                .putString("gemini_key", s.geminiKey)
                .putString("gemini_model", s.geminiModel)
                .putString("nvidia_key", s.nvidiaKey)
                .putString("nvidia_model", s.nvidiaModel)
                .putInt("max_steps", s.maxSteps.coerceIn(1, 20))
                .apply()
        }
    }
}
