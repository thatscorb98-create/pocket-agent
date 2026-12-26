package com.corbin.pocketagent

/**
 * Pure rules for automatic model fallback (piece 26).
 * The order is: the chosen model first, then Gemini, then NVIDIA, then Kitani.
 * A provider that failed in this turn is skipped for the rest of the turn, so it cannot loop.
 */
object FallbackRules {
    private val NORMAL_RANK = mapOf("gemini" to 1, "nvidia" to 2, "kitani" to 3)

    fun key(ep: Endpoint): String = ep.provider.trim().lowercase() + ":" + ep.model.trim().lowercase()

    /** Chosen model first, then Gemini, NVIDIA, Kitani. Unknown providers keep their relative order at the end. */
    fun order(chosen: Endpoint?, allowed: List<Endpoint>): List<Endpoint> {
        val out = mutableListOf<Endpoint>()
        val seen = mutableSetOf<String>()
        fun add(ep: Endpoint?) {
            if (ep == null) return
            val k = key(ep)
            if (seen.add(k)) out.add(ep)
        }
        add(chosen)
        allowed.sortedWith(compareBy({ NORMAL_RANK[it.provider.trim().lowercase()] ?: 99 }, { allowed.indexOf(it) }))
            .forEach { add(it) }
        return out
    }

    /** Removes providers that already failed this turn. */
    fun remaining(ordered: List<Endpoint>, failed: Set<String>): List<Endpoint> =
        ordered.filter { key(it) !in failed }

    /** True when a failure should get one short retry on the same model before switching. */
    fun isRetryable(message: String?): Boolean {
        val m = (message ?: "").lowercase()
        return listOf(
            "429", "503", "500", "502", "504", "quota", "rate limit", "rate-limit",
            "high demand", "overloaded", "timeout", "timed out", "temporar",
            "empty answer", "empty reply", "unreadable", "network", "connection",
            "connect", "refused", "unreachable", "reset", "host"
        ).any { m.contains(it) }
    }

    /** Short plain reason, never a raw error or JSON dump. */
    fun plainReason(message: String?): String {
        val m = (message ?: "").lowercase()
        return when {
            m.contains("429") || m.contains("rate limit") || m.contains("rate-limit") || m.contains("quota") -> "busy or rate limited"
            m.contains("503") || m.contains("overloaded") || m.contains("high demand") -> "busy right now"
            m.contains("timeout") || m.contains("timed out") -> "timed out"
            m.contains("empty answer") || m.contains("empty reply") -> "gave an empty reply"
            m.contains("unreadable") -> "sent an unreadable reply"
            m.contains("network") || m.contains("connection") || m.contains("connect") || m.contains("refused") ||
                m.contains("unreachable") || m.contains("reset") || m.contains("host") -> "had a connection problem"
            m.contains("500") || m.contains("502") || m.contains("504") -> "had a server error"
            m.contains("401") || m.contains("403") || m.contains("key") -> "could not sign in"
            else -> "did not answer"
        }
    }

    /** One plain step line shown in the chat when the app switches model. */
    fun switchLine(from: String, message: String?, to: String): String {
        val reason = plainReason(message)
        return if (reason == "did not answer") "$from did not answer. Switching to $to and trying again."
        else "$from did not answer ($reason). Switching to $to and trying again."
    }

    /** One plain final line when every allowed model failed. */
    fun finalLine(lastProvider: String?, message: String?): String {
        val reason = plainReason(message)
        val who = lastProvider?.takeIf { it.isNotBlank() }
        return if (who != null) "I could not get an answer from any model. Last reason: $who $reason."
        else "I could not get an answer from any model. Last reason: $reason."
    }
}
