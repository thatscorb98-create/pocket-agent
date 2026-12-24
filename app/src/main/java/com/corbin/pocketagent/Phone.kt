package com.corbin.pocketagent

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Pure safety and cap rules for screen control. Unit-testable without Android. */
object PhoneRules {
    const val TIME_CAP_MS = 60_000L
    const val MAX_TEXT = 3500
    const val MAX_ELEMENTS = 90

    private val CARD_TERMS = Regex(
        "(?i)(card\\s*number|credit\\s*card|debit\\s*card|cvv|cvc|security\\s*code|sort\\s*code|" +
            "routing\\s*number|iban|social\\s*security|\\bssn\\b|bank\\s*account|account\\s*number|" +
            "payment\\s*card|online\\s*banking|mobile\\s*banking|\\bbank\\b|\\bbanking\\b|\\bpayment\\b|" +
            "enter\\s+(your\\s+)?(pin|password|passcode)|password\\s*:|passcode\\s*:)"
    )

    private val FIELD_HINT = Regex("(?i)(password|passcode|\\bpin\\b|card\\s*number|credit\\s*card|cvv|cvc|security\\s*code)")

    /** True when the screen looks like a password, card or banking screen. */
    fun isSensitive(text: String, hasPasswordField: Boolean): Boolean =
        hasPasswordField || CARD_TERMS.containsMatchIn(text)

    /** True when a field hint or label looks like a secret or card entry. */
    fun isSensitiveFieldHint(hint: String): Boolean = FIELD_HINT.containsMatchIn(hint)

    fun normalizeForCompare(items: List<String>): List<String> =
        items.map { it.replace(Regex("\\s+"), " ").trim().lowercase() }.filter { it.isNotEmpty() }
}

/** 60-second cap and hard stop for one phone job. Pure so unit tests can check it. */
class PhoneSession(private val capMs: Long = PhoneRules.TIME_CAP_MS) {
    var active: Boolean = false
        private set
    private var startedAt: Long = 0L
    private var halted: Boolean = false

    /** Starts the cap on the first phone action of a job. */
    fun start(now: Long) {
        if (!active) {
            active = true
            startedAt = now
            halted = false
        }
    }

    fun expired(now: Long): Boolean = active && now - startedAt >= capMs

    fun remaining(now: Long): Long = if (!active) capMs else (capMs - (now - startedAt)).coerceAtLeast(0L)

    fun halt() {
        halted = true
    }

    fun isHalted(): Boolean = halted

    fun end() {
        active = false
        startedAt = 0L
        halted = false
    }
}

/** Tool-facing phone operations. The real one is PhoneAccessibilityService. */
interface PhoneOps {
    fun isEnabled(): Boolean
    suspend fun readScreen(): String
    suspend fun tapText(text: String): String
    suspend fun tapXy(x: Int, y: Int): String
    suspend fun swipe(direction: String): String
    suspend fun back(): String
    suspend fun home(): String
    suspend fun recents(): String
    suspend fun openApp(name: String): String
}

/**
 * Connects the agent tools to the AccessibilityService.
 * Off by default: screen control only works after Corbin turns the service on in Settings.
 * The 60-second cap starts on the first phone tool call of a job; the STOP button calls halt().
 */
object PhoneBridge : PhoneOps {
    const val OFF_MESSAGE = "Error: Screen control is off. Open Settings > Accessibility > Fixer Screen Control to turn it on."
    const val SENSITIVE_MESSAGE = "Error: This screen looks like a password or payment screen. Fixer will not touch it."
    const val CAP_MESSAGE = "Error: phone job time cap reached (60 seconds)."
    const val STOPPED_MESSAGE = "Error: screen control was stopped."

    @Volatile
    var service: PhoneAccessibilityService? = null

    @Volatile
    var enabledCheck: () -> Boolean = { false }

    @Volatile
    var onWorkingChanged: ((Boolean) -> Unit)? = null

    val session = PhoneSession()
    private val main = Handler(Looper.getMainLooper())

    fun working(): Boolean = session.active

    override fun isEnabled(): Boolean = try {
        enabledCheck()
    } catch (e: Exception) {
        false
    }

    private suspend fun run(block: suspend PhoneAccessibilityService.() -> String): String {
        if (!isEnabled()) return OFF_MESSAGE
        if (session.isHalted()) return STOPPED_MESSAGE
        session.start(System.currentTimeMillis())
        if (session.expired(System.currentTimeMillis())) return CAP_MESSAGE
        var svc = service
        var tries = 0
        while (svc == null && tries < 15) {
            delay(100)
            svc = service
            tries++
        }
        if (svc == null) return "Error: Screen control is on, but it is not connected yet. Open Fixer again."
        val wasActive = session.active
        if (wasActive) {
            try {
                main.post { onWorkingChanged?.invoke(true) }
            } catch (e: Exception) {
            }
        }
        val result = try {
            withTimeoutOrNull(20_000) { svc.block() } ?: "Error: screen control did not answer in time."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Error: ${e.message ?: "screen control failed"}"
        }
        if (result.startsWith("Error: This screen looks like")) session.halt()
        return result
    }

    fun endJob() {
        session.end()
        try {
            main.post { onWorkingChanged?.invoke(false) }
        } catch (e: Exception) {
        }
    }

    fun halt() {
        session.halt()
    }

    override suspend fun readScreen(): String = run { doReadScreen() }
    override suspend fun tapText(text: String): String = run { doTapText(text) }
    override suspend fun tapXy(x: Int, y: Int): String = run { doTapXy(x, y) }
    override suspend fun swipe(direction: String): String = run { doSwipe(direction) }
    override suspend fun back(): String = run { doBack() }
    override suspend fun home(): String = run { doHome() }
    override suspend fun recents(): String = run { doRecents() }
    override suspend fun openApp(name: String): String = run { doOpenApp(name) }
}
