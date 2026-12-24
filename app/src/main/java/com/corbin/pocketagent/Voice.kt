package com.corbin.pocketagent

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/** Speaker toggle, remembered across restarts. Default is on. */
object VoicePrefs {
    private const val PREFS = "pocket_voice"
    private const val K_SPEAKER = "speaker_on"
    private const val K_MIC_ASKED = "mic_asked"

    fun speakerEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_SPEAKER, true)

    fun setSpeakerEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_SPEAKER, on).apply()
    }

    fun micAsked(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_MIC_ASKED, false)

    fun setMicAsked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_MIC_ASKED, true).apply()
    }
}

/** Rules for turning a final answer into a short spoken line. Pure so unit tests can check it. */
object SpeechText {
    const val REST_LINE = "The rest is in the chat."

    /** Plain text with markdown marks removed, so the voice does not read stars and brackets. */
    fun plain(answer: String): String {
        var s = answer
        s = s.replace(Regex("```[a-zA-Z]*"), " ").replace("```", " ")
        s = s.replace(Regex("`([^`]*)`"), "$1")
        s = s.replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")
        s = s.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        s = s.replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
        s = s.replace("**", "").replace("__", "")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }

    /** First two sentences of an answer. If there is more, say the rest is in the chat. */
    fun shortForSpeech(answer: String): String {
        val clean = plain(answer)
        if (clean.isEmpty()) return ""
        val parts = clean.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
        if (parts.size > 2) {
            return parts.take(2).joinToString(" ").trim() + " " + REST_LINE
        }
        if (clean.length > 320) {
            val cut = clean.take(320).substringBeforeLast(' ', clean.take(320)).trimEnd(',', ';', ':', ' ')
            return "$cut. $REST_LINE"
        }
        return clean
    }
}

/** Android TextToSpeech wrapper. On-device only; no network key. */
class TtsSpeaker(context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var pendingText: String? = null
    private var onStartCb: (() -> Unit)? = null
    private var onDoneCb: (() -> Unit)? = null
    private var onErrorCb: (() -> Unit)? = null

    init {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts
                    if (engine != null) {
                        val lang = engine.setLanguage(Locale.US)
                        ready = true
                        log("tts ready lang=${if (lang >= 0) "ok" else "unsupported"}")
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                onStartCb?.invoke()
                            }

                            override fun onDone(utteranceId: String?) {
                                onDoneCb?.invoke()
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                log("tts error")
                                onErrorCb?.invoke()
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                log("tts error code=$errorCode")
                                onErrorCb?.invoke()
                            }
                        })
                        val text = pendingText
                        pendingText = null
                        if (text != null) speakNow(text)
                    } else {
                        failed = true
                        onErrorCb?.invoke()
                    }
                } else {
                    failed = true
                    log("tts init failed status=$status")
                    onErrorCb?.invoke()
                }
            }
        } catch (e: Exception) {
            failed = true
            log("tts unavailable: ${e.message ?: "unknown"}")
            onErrorCb?.invoke()
        }
    }

    fun isReady(): Boolean = ready

    fun speak(text: String, onStart: () -> Unit, onDone: () -> Unit, onError: () -> Unit) {
        if (text.isBlank()) return
        onStartCb = onStart
        onDoneCb = onDone
        onErrorCb = onError
        if (failed) {
            onError()
            return
        }
        if (!ready) {
            pendingText = text
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        try {
            val r = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fixer-answer")
            log("speak len=${text.length} result=$r")
            if (r == TextToSpeech.ERROR) onErrorCb?.invoke()
        } catch (e: Exception) {
            log("speak failed: ${e.message ?: "unknown"}")
            onErrorCb?.invoke()
        }
    }

    fun stop() {
        pendingText = null
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        ready = false
    }

    private fun log(msg: String) {
        try {
            Log.i("FixerVoice", msg)
        } catch (e: Exception) {
        }
    }
}
