package com.corbin.pocketagent

enum class Mode { NORMAL, ABLITERATED }

sealed class UiItem {
    data class User(val text: String, val attachName: String? = null) : UiItem()
    data class Agent(val text: String, val isError: Boolean = false, val offerSkill: Boolean = false) : UiItem()
    data class Step(
        val label: String,
        val state: StepState,
        val thinking: String = "",
        val result: String = "",
        val raw: String = ""
    ) : UiItem()
    data class Ask(val id: Long, val question: String, var answer: String? = null) : UiItem()
    data class PhoneSetup(val text: String) : UiItem()
    data class FileOffer(val name: String) : UiItem()
    data class Welcome(val text: String) : UiItem()
    data class Suggestion(val id: Long, val text: String) : UiItem()
    data class Browser(
        val url: String,
        val status: String,
        val action: String,
        val takenOver: Boolean,
        val expanded: Boolean
    ) : UiItem()
    data class Approval(
        val id: Long, val action: String, val target: String, val detail: String,
        var status: String = "waiting", val payload: String = "", val restored: Boolean = false
    ) : UiItem()
    data class Handoff(
        val pieceId: String,
        val callerBotId: Long,
        val targetBotId: Long,
        val targetName: String,
        val task: String,
        val status: String
    ) : UiItem()
    data object Typing : UiItem()
}

enum class StepState { RUNNING, DONE, FAILED }

data class ChatMessage(
    val role: String,
    val content: String,
    val attachments: List<Attachment> = emptyList()
)

/**
 * In-memory session state for both modes.
 * Normal mode keeps its chat while the app stays open (and mirrors it to the memory database).
 * Abliterated (incognito) mode keeps nothing after you leave the mode or close the app.
 * Nothing here is ever written to disk.
 */
class SessionStore {
    var mode: Mode = Mode.NORMAL
        private set

    private val normalItems = mutableListOf<UiItem>()
    private val normalHistory = mutableListOf<ChatMessage>()
    private val incognitoItems = mutableListOf<UiItem>()
    private val incognitoHistory = mutableListOf<ChatMessage>()

    fun items(): MutableList<UiItem> = if (mode == Mode.NORMAL) normalItems else incognitoItems
    fun history(): MutableList<ChatMessage> = if (mode == Mode.NORMAL) normalHistory else incognitoHistory
    fun isIncognito(): Boolean = mode == Mode.ABLITERATED

    /** Switch mode. Leaving abliterated wipes its chat, steps and history. */
    fun enterMode(newMode: Mode) {
        if (mode == Mode.ABLITERATED && newMode != Mode.ABLITERATED) wipeIncognito()
        mode = newMode
    }

    /** Call when the app goes to the background or closes: the incognito session is dropped. */
    fun onAppLeft() {
        wipeIncognito()
    }

    fun wipeIncognito() {
        incognitoItems.clear()
        incognitoHistory.clear()
    }

    /** Call when the Activity is destroyed: nothing from an Abliterated chat may survive it. */
    fun onActivityDestroyed() {
        wipeIncognito()
    }
}

/**
 * Pure Abliterated chat reset and close rules. They touch only the in-memory incognito lists and
 * the temporary incognito folder. Normal mode, SQLite and SharedPreferences are never touched here.
 */
object AbliteratedRules {
    /** Clears the Abliterated transcript and context, deletes its temp files and returns the fresh welcome state. */
    fun reset(store: SessionStore, tempDir: java.io.File, greeting: String) {
        if (!store.isIncognito()) return
        store.wipeIncognito()
        tempDir.deleteRecursively()
        store.items().add(UiItem.Welcome(greeting))
    }

    /** Wipes all Abliterated data (transcript, context, temp files) with no welcome line. */
    fun destroy(store: SessionStore, tempDir: java.io.File) {
        store.wipeIncognito()
        tempDir.deleteRecursively()
    }
}
