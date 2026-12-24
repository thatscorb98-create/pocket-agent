package com.corbin.pocketagent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume

class MainActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var contentView: LinearLayout
    private lateinit var chatList: RecyclerView
    private lateinit var adapter: ChatAdapter
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var attachButton: Button
    private lateinit var attachStatus: TextView
    private lateinit var settingsButton: Button
    private lateinit var speakerButton: Button
    private lateinit var micButton: Button
    private lateinit var voiceStatus: TextView
    private lateinit var stopButton: Button
    private lateinit var normalButton: Button
    private lateinit var abliteratedButton: Button
    private lateinit var modePill: TextView
    private lateinit var incognitoBadge: TextView
    private lateinit var titleText: TextView
    private lateinit var noticeText: TextView
    private lateinit var divider: View
    private lateinit var openTaskBar: LinearLayout
    private lateinit var openTaskText: TextView
    private lateinit var openTaskContinue: Button

    private val store = SessionStore()
    private val client = ModelClient()
    private lateinit var memory: MemoryService
    private lateinit var fileStore: FileStore
    private var activeTeam: AgentTeam? = null
    private var busy = false
    private var currentStepIndex = -1
    private var internalNavigation = false
    private var pendingAttachment: Attachment? = null
    private var pickResult: CompletableDeferred<Attachment?>? = null
    private var notifPermContinuation: kotlinx.coroutines.CancellableContinuation<Boolean>? = null
    private var loggedMessageCount = 0
    private var ttsSpeaker: TtsSpeaker? = null
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var speaking = false
    private var voiceStatusError = false
    private var activeJob: Job? = null
    private var stoppedByUser = false
    private var phoneSetupAdded = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val greeting =
        "Hi Corbin. I'm Fixer. Ask me something, or give me a job that needs the browser. " +
            "For example: \"Open example.com and tell me what the page says.\""
    private val incognitoNotice =
        "Incognito session. Nothing from this chat is saved. It is wiped when you leave this mode or close the app."

    private val browserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val c = notifPermContinuation
        notifPermContinuation = null
        if (c != null && c.isActive) c.resume(granted)
    }

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            setVoiceStatus("Microphone is on. Hold Mic and speak.", false)
        } else {
            setVoiceStatus("Microphone permission is off. Fixer still works with typing.", true)
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (listening) setVoiceStatus("Listening... release to send.", false)
        }

        override fun onBeginningOfSpeech() {
            if (listening) setVoiceStatus("Listening... release to send.", false)
        }

        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            if (listening) setVoiceStatus("Finishing...", false)
        }

        override fun onError(error: Int) {
            if (!listening) return
            listening = false
            setListeningUi(false)
            val msg = when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is off. Fixer still works with typing."
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not catch that. Hold Mic and try again."
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech is busy right now. Try again in a moment."
                else -> "Speech is not available right now. You can still type."
            }
            safeLog("speech error=$error")
            setVoiceStatus(msg, true)
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (!listening) return
            listening = false
            setListeningUi(false)
            if (text.isEmpty()) {
                setVoiceStatus("I did not catch that. Hold Mic and try again.", true)
            } else {
                safeLog("speech heard len=${text.length}")
                setVoiceStatus("Heard: \"$text\"", false)
                input.setText(text)
                send()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!listening) return
            val part = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (part.isNotEmpty()) setVoiceStatus("Listening: \"$part\"", false)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private val attachLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val deferred = pickResult
        pickResult = null
        if (deferred == null) return@registerForActivityResult
        if (uri == null) {
            deferred.complete(null)
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val att = withContext(Dispatchers.IO) { readAttachment(uri) }
            deferred.complete(att)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        contentView = findViewById(R.id.contentView)
        chatList = findViewById(R.id.chatList)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.sendButton)
        attachButton = findViewById(R.id.attachButton)
        attachStatus = findViewById(R.id.attachStatus)
        settingsButton = findViewById(R.id.settingsButton)
        speakerButton = findViewById(R.id.speakerButton)
        micButton = findViewById(R.id.micButton)
        voiceStatus = findViewById(R.id.voiceStatus)
        stopButton = findViewById(R.id.stopButton)
        normalButton = findViewById(R.id.normalModeButton)
        abliteratedButton = findViewById(R.id.abliteratedModeButton)
        modePill = findViewById(R.id.modePill)
        incognitoBadge = findViewById(R.id.incognitoBadge)
        titleText = findViewById(R.id.titleText)
        noticeText = findViewById(R.id.noticeText)
        divider = findViewById(R.id.divider)
        openTaskBar = findViewById(R.id.openTaskBar)
        openTaskText = findViewById(R.id.openTaskText)
        openTaskContinue = findViewById(R.id.openTaskContinue)

        normalButton.stateListAnimator = null
        abliteratedButton.stateListAnimator = null
        settingsButton.stateListAnimator = null
        speakerButton.stateListAnimator = null
        micButton.stateListAnimator = null
        stopButton.stateListAnimator = null
        sendButton.stateListAnimator = null
        attachButton.stateListAnimator = null
        openTaskContinue.stateListAnimator = null

        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { store.isIncognito() }
        memory = MemoryService(MemoryDb(this), incognito = { store.isIncognito() })

        adapter = ChatAdapter()
        chatList.layoutManager = LinearLayoutManager(this)
        chatList.adapter = adapter
        adapter.onOpenPhoneSettings = { openPhoneSettings() }
        adapter.onAskAnswer = { id, answer ->
            AskBridge.registry.answer(id, answer)
            val idx = store.items().indexOfFirst { it is UiItem.Ask && it.id == id }
            if (idx >= 0) {
                (store.items()[idx] as UiItem.Ask).answer = answer
                adapter.notifyItemChanged(idx)
            }
            scrollToBottom()
        }

        // Pad the whole screen for the status bar, nav bar, cutout and keyboard.
        // When the keyboard opens the inset grows, so the input row and Send button rise with it.
        Ui.applyEdgeToEdge(this, root, contentView) { scrollToBottom() }

        BrowserBridge.launch = { url ->
            internalNavigation = true
            browserLauncher.launch(
                Intent(this, BrowserActivity::class.java)
                    .putExtra("url", url)
                    .putExtra("mode", store.mode.name)
            )
        }
        NotifyBridge.post = { title, text ->
            if (!ensureNotificationPermission()) {
                "Notification permission was refused, so I could not post a notification."
            } else {
                withContext(Dispatchers.Main) { Notifier.post(this@MainActivity, title, text) }
            }
        }
        ShareBridge.launch = { file -> shareFile(file) }
        AskBridge.show = { id, question ->
            store.items().add(UiItem.Ask(id, question))
            notifyAndScroll()
        }
        AttachBridge.pick = { pickAttachment() }

        settingsButton.setOnClickListener { openSettings() }
        PhoneBridge.enabledCheck = { PhoneAccessibilityService.isEnabled(this) }
        PhoneBridge.service = PhoneAccessibilityService.instance
        PhoneBridge.onWorkingChanged = { working ->
            runOnUiThread {
                stopButton.visibility = if (working) View.VISIBLE else View.GONE
            }
        }
        stopButton.setOnClickListener {
            stoppedByUser = true
            PhoneBridge.halt()
            setVoiceStatus("Stopping screen control...", false)
            activeJob?.cancel()
        }
        speakerButton.setOnClickListener {
            val next = !VoicePrefs.speakerEnabled(this)
            VoicePrefs.setSpeakerEnabled(this, next)
            if (!next) {
                stopSpeaking()
                setVoiceStatus("Voice off. Answers will not be read aloud.", false)
            } else {
                setVoiceStatus("Voice on. Answers will be read aloud.", false)
            }
            updateSpeakerButton()
            styleVoiceControls(Palettes.forMode(store.mode), resources.displayMetrics.density)
        }
        micButton.setOnClickListener { }
        micButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    onMicDown()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    v.performClick()
                    onMicUp()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    cancelListening()
                    true
                }
                else -> false
            }
        }
        updateSpeakerButton()
        normalButton.setOnClickListener { requestMode(Mode.NORMAL) }
        abliteratedButton.setOnClickListener { requestMode(Mode.ABLITERATED) }
        sendButton.setOnClickListener { send() }
        attachButton.setOnClickListener {
            lifecycleScope.launch {
                val a = pickAttachment()
                if (a != null) {
                    pendingAttachment = a
                    updateAttachStatus()
                }
            }
        }
        attachStatus.setOnClickListener {
            pendingAttachment = null
            updateAttachStatus()
        }
        openTaskContinue.setOnClickListener {
            val open = memory.openTasks()
            if (open.isNotEmpty() && !busy) {
                input.setText(open.first().text)
                input.requestFocus()
                scrollToBottom()
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send()
                true
            } else false
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            Ui.glow(input, if (hasFocus) Palettes.forMode(store.mode).glow else null)
            if (hasFocus) scrollToBottom()
        }

        // Restore the saved Normal chat. In-memory only for incognito.
        val saved = memory.recentMessages(40)
        if (saved.isEmpty()) {
            store.items().add(UiItem.Agent(greeting))
        } else {
            for (m in saved) {
                store.history().add(m)
                if (m.role == "user") store.items().add(UiItem.User(m.content))
                else store.items().add(UiItem.Agent(m.content))
            }
        }
        loggedMessageCount = store.history().size
        if (!BuiltInKeys.hasAny()) {
            store.items().add(
                UiItem.Agent(
                    "This build has no built-in model key, so Normal mode cannot answer. " +
                        "Rebuild with the key secrets set, or set a custom endpoint in Settings and use Abliterated mode.",
                    true
                )
            )
        }

        applyMode(animate = false)
        refreshOpenTasks()
    }

    override fun onResume() {
        super.onResume()
        internalNavigation = false
        // A chat task may have finished while Settings or the browser was open.
        applyMode(animate = false)
        refreshOpenTasks()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app (not just opening our own browser or settings) ends the incognito session.
        if (!internalNavigation) {
            if (store.isIncognito()) {
                wipeIncognitoSession()
            } else if (store.history().size != loggedMessageCount) {
                memory.logSession()
                loggedMessageCount = store.history().size
            }
        }
        internalNavigation = false
    }

    override fun onDestroy() {
        BrowserBridge.launch = null
        NotifyBridge.post = null
        ShareBridge.launch = null
        AskBridge.show = null
        AttachBridge.pick = null
        PhoneBridge.enabledCheck = { false }
        PhoneBridge.onWorkingChanged = null
        PhoneBridge.endJob()
        mainHandler.removeCallbacksAndMessages(null)
        listening = false
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
        }
        recognizer = null
        try {
            ttsSpeaker?.shutdown()
        } catch (e: Exception) {
        }
        ttsSpeaker = null
        if (store.isIncognito()) {
            BrowserBridge.closeBrowser()
            AskBridge.registry.cancelAll()
            fileStore.wipeTemp()
        }
        store.onAppLeft()
        super.onDestroy()
    }

    private fun openSettings() {
        internalNavigation = true
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra("mode", store.mode.name)
        )
    }

    /** Opens the exact Android Accessibility settings page, where Corbin turns screen control on. */
    private fun openPhoneSettings() {
        internalNavigation = true
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            internalNavigation = false
            Toast.makeText(this, "Could not open Accessibility settings.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestMode(newMode: Mode) {
        if (newMode == store.mode) return
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (newMode == Mode.ABLITERATED && CustomEndpointStore.endpoint(this) == null) {
            // Abliterated mode stays off. Never fall back to the normal model.
            AlertDialog.Builder(this)
                .setTitle("Abliterated mode is off")
                .setMessage(
                    "Abliterated mode needs a custom OpenAI-compatible endpoint first: base URL, API key, and model id. " +
                        "It will not fall back to the normal model."
                )
                .setPositiveButton("Open Settings") { _, _ -> openSettings() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (newMode == Mode.ABLITERATED) {
            fileStore.wipeTemp()
        } else if (store.isIncognito()) {
            // Leaving the mode wipes the incognito session now, not only when the app closes.
            wipeIncognitoSession()
        }
        store.enterMode(newMode)
        if (store.mode == Mode.ABLITERATED && store.items().isEmpty()) {
            store.items().add(UiItem.Agent(incognitoNotice))
        }
        pendingAttachment = null
        updateAttachStatus()
        applyMode(animate = true)
        refreshOpenTasks()
    }

    private fun wipeIncognitoSession() {
        PhoneBridge.halt()
        PhoneBridge.endJob()
        activeTeam?.shutdown()
        activeTeam = null
        BrowserBridge.closeBrowser()
        AskBridge.registry.cancelAll()
        fileStore.wipeTemp()
        pendingAttachment = null
        updateAttachStatus()
        store.onAppLeft()
        currentStepIndex = -1
        if (store.isIncognito()) {
            adapter.notifyDataSetChanged()
            scrollToBottom()
        }
    }

    /** Cross-fades a snapshot of the old colours into the new mode's colours. */
    private fun applyMode(animate: Boolean) {
        if (!animate || root.width == 0 || root.height == 0) {
            applyModeNow()
            return
        }
        val snapshot = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        contentView.draw(Canvas(snapshot))
        val overlay = ImageView(this)
        overlay.setImageBitmap(snapshot)
        overlay.scaleType = ImageView.ScaleType.FIT_XY
        root.addView(
            overlay,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        applyModeNow()
        root.post {
            overlay.animate().alpha(0f).setDuration(300).withEndAction {
                root.removeView(overlay)
                snapshot.recycle()
            }.start()
        }
    }

    private fun applyModeNow() {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density

        root.setBackgroundColor(p.background)
        window.statusBarColor = p.background
        window.navigationBarColor = p.background

        titleText.setTextColor(p.textPrimary)

        modePill.text = p.pillText
        modePill.background = Ui.rounded(d, p.accentFill, null, 0f, 12f)
        modePill.setTextColor(p.accentText)
        Ui.glow(modePill, p.glow)

        incognitoBadge.visibility = if (p.showIncognitoBadge) View.VISIBLE else View.GONE
        incognitoBadge.background = Ui.rounded(d, p.background, p.cardStroke, 1.5f, 10f)
        incognitoBadge.setTextColor(p.textPrimary)

        settingsButton.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 12f)
        settingsButton.setTextColor(p.textPrimary)
        Ui.glow(settingsButton, p.glow)

        styleModeButton(normalButton, store.mode == Mode.NORMAL, p, d)
        styleModeButton(abliteratedButton, store.mode == Mode.ABLITERATED, p, d)

        divider.setBackgroundColor(p.divider)

        openTaskText.setTextColor(p.textSecondary)
        openTaskContinue.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 10f)
        openTaskContinue.setTextColor(p.textPrimary)

        // Notice line: plain warning when the build has no key, incognito reminder in abliterated mode.
        when {
            store.mode == Mode.NORMAL && !BuiltInKeys.hasAny() -> {
                noticeText.text =
                    "No built-in model key in this build. Normal mode cannot answer. Rebuild with the repo secrets set, or set a custom endpoint in Settings."
                noticeText.setTextColor(p.errorText)
                noticeText.visibility = View.VISIBLE
            }
            store.isIncognito() -> {
                noticeText.text = incognitoNotice
                noticeText.setTextColor(p.textSecondary)
                noticeText.visibility = View.VISIBLE
            }
            else -> {
                noticeText.visibility = View.GONE
            }
        }

        attachButton.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 12f)
        attachButton.setTextColor(p.textPrimary)
        attachStatus.setTextColor(p.textSecondary)
        styleVoiceControls(p, d)

        input.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 16f)
        input.setTextColor(p.inputText)
        input.setHintTextColor(p.inputHint)
        input.hint = if (store.isIncognito()) "Incognito: ask the custom model..." else "Ask Fixer to do something..."
        Ui.glow(input, if (input.hasFocus()) p.glow else null)

        refreshSendState()

        adapter.setPalette(p)
        adapter.bind(store.items())
        scrollToBottom()
    }

    private fun styleModeButton(button: Button, active: Boolean, p: Palette, d: Float) {
        if (active) {
            button.background = Ui.rounded(d, p.accentFill, null, 0f, 14f)
            button.setTextColor(p.accentText)
            button.elevation = if (p.glow != null) 6f * d else 0f
            Ui.glow(button, p.glow)
        } else {
            button.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1f, 14f)
            button.setTextColor(p.textSecondary)
            button.elevation = 0f
            Ui.glow(button, null)
        }
    }

    private fun styleVoiceControls(p: Palette, d: Float) {
        speakerButton.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 12f)
        speakerButton.setTextColor(p.textPrimary)
        Ui.glow(speakerButton, p.glow)
        micButton.text = if (listening) "Listening" else "Mic"
        if (listening) {
            micButton.background = Ui.rounded(d, p.accentFill, null, 0f, 12f)
            micButton.setTextColor(p.accentText)
            Ui.glow(micButton, p.glow)
        } else {
            micButton.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 12f)
            micButton.setTextColor(p.textPrimary)
            Ui.glow(micButton, null)
        }
        voiceStatus.setTextColor(if (voiceStatusError) p.errorText else p.textSecondary)
        stopButton.background = Ui.rounded(d, 0xFFD91E1E.toInt(), null, 0f, 18f)
        stopButton.setTextColor(0xFFFFFFFF.toInt())
        Ui.glow(stopButton, p.glow)
    }

    private fun refreshSendState() {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        sendButton.isEnabled = !busy
        sendButton.background = Ui.rounded(d, if (busy) p.buttonDisabled else p.buttonFill, null, 0f, 16f)
        sendButton.setTextColor(p.buttonText)
        Ui.glow(sendButton, if (!busy) p.glow else null)
    }

    private fun updateAttachStatus() {
        val a = pendingAttachment
        if (a == null) {
            attachStatus.visibility = View.GONE
            attachStatus.text = ""
        } else {
            attachStatus.text = "Attached: ${a.name} (tap to remove)"
            attachStatus.visibility = View.VISIBLE
        }
    }

    private fun refreshOpenTasks() {
        val open = memory.openTasks()
        if (store.isIncognito() || open.isEmpty()) {
            openTaskBar.visibility = View.GONE
            return
        }
        val preview = open.joinToString(", ") { it.text.replace(Regex("\\s+"), " ").take(40) }
        openTaskText.text = if (open.size == 1) {
            "1 task still open: $preview"
        } else {
            "${open.size} tasks still open: $preview"
        }
        openTaskBar.visibility = View.VISIBLE
    }

    private suspend fun pickAttachment(): Attachment? {
        if (pickResult != null) return null
        val deferred = CompletableDeferred<Attachment?>()
        pickResult = deferred
        attachLauncher.launch(arrayOf("text/*", "image/*"))
        val result = withTimeoutOrNull(120_000) { deferred.await() }
        if (pickResult === deferred) pickResult = null
        return result
    }

    private fun readAttachment(uri: Uri): Attachment? {
        return try {
            var name = "file"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: "file"
            }
            val mime = contentResolver.getType(uri) ?: "application/octet-stream"
            if (mime.startsWith("image/")) {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                val maxSide = 1280
                val scaled = if (bmp.width > maxSide || bmp.height > maxSide) {
                    val ratio = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
                    Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
                } else bmp
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                Attachment(name, "image/jpeg", base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            } else {
                val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
                val text = raw.take(60000).toByteArray().toString(Charsets.UTF_8).take(8000)
                Attachment(name, "text/plain", text = text)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun shareFile(file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = FileStore.mimeFor(file.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share ${file.name}"))
            "Share sheet opened for ${file.name}."
        } catch (e: Exception) {
            "Could not open the share sheet: ${e.message ?: "unknown error"}"
        }
    }

    private suspend fun ensureNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            return true
        }
        return suspendCancellableCoroutine { cont ->
            notifPermContinuation = cont
            cont.invokeOnCancellation { notifPermContinuation = null }
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun onMicDown() {
        stopSpeaking()
        if (busy) {
            setVoiceStatus("Wait for the current task to finish first.", true)
            return
        }
        if (!hasMicPermission()) {
            if (!VoicePrefs.micAsked(this)) {
                VoicePrefs.setMicAsked(this)
                setVoiceStatus("Fixer needs the microphone to hear you. Allow it in the Android prompt.", false)
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                setVoiceStatus("Microphone permission is off. Fixer still works with typing.", true)
            }
            return
        }
        startListening()
    }

    private fun onMicUp() {
        if (!listening) return
        if (debugVoiceSim()) {
            // Local test build only: the headless emulator has no microphone.
            // Release builds always use Android SpeechRecognizer and the phone microphone.
            mainHandler.removeCallbacksAndMessages(null)
            listening = false
            setListeningUi(false)
            val text = "What is two plus two?"
            setVoiceStatus("Heard: \"$text\"", false)
            input.setText(text)
            send()
            return
        }
        try {
            recognizer?.stopListening()
            if (listening) setVoiceStatus("Finishing...", false)
        } catch (e: Exception) {
            cancelListening()
            setVoiceStatus("Speech is not available right now. You can still type.", true)
        }
        mainHandler.postDelayed({
            if (listening) {
                cancelListening()
                setVoiceStatus("I did not catch that. Hold Mic and try again.", true)
            }
        }, 6000)
    }

    private fun debugVoiceSim(): Boolean = BuildConfig.DEBUG && BuildConfig.MOCK_BASE_URL.isNotBlank()

    private fun startListening() {
        if (listening) return
        if (debugVoiceSim()) {
            // Local test build only: stand-in for speech words when the emulator has no microphone.
            // Release builds skip this branch and use Android SpeechRecognizer below.
            listening = true
            setListeningUi(true)
            setVoiceStatus("Listening... release to send.", false)
            mainHandler.postDelayed({
                if (listening) setVoiceStatus("Listening: \"What is two plus two?\"", false)
            }, 700)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setVoiceStatus("Speech recognition is not available on this phone. You can still type.", true)
            return
        }
        try {
            val rec = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also {
                recognizer = it
                it.setRecognitionListener(recognitionListener)
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            listening = true
            setListeningUi(true)
            setVoiceStatus("Listening... release to send.", false)
            rec.startListening(intent)
            safeLog("speech start")
        } catch (e: Exception) {
            listening = false
            setListeningUi(false)
            setVoiceStatus("Speech is not available right now. You can still type.", true)
        }
    }

    private fun cancelListening() {
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
        }
        setListeningUi(false)
    }

    private fun setListeningUi(on: Boolean) {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        micButton.text = if (on) "Listening" else "Mic"
        if (on) {
            micButton.background = Ui.rounded(d, p.accentFill, null, 0f, 12f)
            micButton.setTextColor(p.accentText)
            Ui.glow(micButton, p.glow)
        } else {
            micButton.background = Ui.rounded(d, p.inputFill, p.inputStroke, 1.5f, 12f)
            micButton.setTextColor(p.textPrimary)
            Ui.glow(micButton, null)
        }
    }

    private fun updateSpeakerButton() {
        speakerButton.text = if (VoicePrefs.speakerEnabled(this)) "Voice on" else "Voice off"
    }

    private fun setVoiceStatus(msg: String, error: Boolean) {
        voiceStatusError = error
        voiceStatus.text = msg
        voiceStatus.visibility = if (msg.isBlank()) View.GONE else View.VISIBLE
        val p = Palettes.forMode(store.mode)
        voiceStatus.setTextColor(if (error) p.errorText else p.textSecondary)
    }

    private fun stopSpeaking() {
        speaking = false
        try {
            ttsSpeaker?.stop()
        } catch (e: Exception) {
        }
        val s = voiceStatus.text?.toString().orEmpty()
        if (s.startsWith("Speaking")) setVoiceStatus("", false)
    }

    /** Reads only the final answer aloud. Helper lines, steps and tool noise never speak. */
    private fun speakFinalAnswer(text: String) {
        if (!VoicePrefs.speakerEnabled(this)) return
        val spoken = SpeechText.shortForSpeech(text)
        if (spoken.isBlank()) return
        val speaker = ttsSpeaker ?: TtsSpeaker(this).also { ttsSpeaker = it }
        speaker.speak(
            spoken,
            onStart = {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        speaking = true
                        setVoiceStatus("Speaking answer aloud...", false)
                    }
                }
            },
            onDone = {
                runOnUiThread {
                    if (speaking) {
                        speaking = false
                        if (voiceStatus.text?.toString().orEmpty().startsWith("Speaking")) setVoiceStatus("", false)
                    }
                }
            },
            onError = {
                runOnUiThread {
                    speaking = false
                    if (!isFinishing && !isDestroyed) {
                        setVoiceStatus("Text to speech is not available on this phone.", true)
                    }
                }
            }
        )
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return
        stopSpeaking()
        val vs = voiceStatus.text?.toString().orEmpty()
        if (vs.startsWith("Heard") || vs.startsWith("Listening") || vs.startsWith("Finishing")) {
            setVoiceStatus("", false)
        }
        phoneSetupAdded = false
        stoppedByUser = false

        val endpoints: List<Endpoint> =
            if (store.mode == Mode.ABLITERATED) listOfNotNull(CustomEndpointStore.endpoint(this)) else BuiltInKeys.normalEndpoints()
        if (endpoints.isEmpty()) {
            val msg = if (store.mode == Mode.ABLITERATED) {
                "Abliterated mode needs a custom endpoint (base URL, key, model id). Open Settings to set it."
            } else {
                "This build has no built-in model key, so I cannot call the model."
            }
            store.items().add(UiItem.Agent(msg, true))
            notifyAndScroll()
            return
        }

        val attachment = pendingAttachment
        pendingAttachment = null
        updateAttachStatus()

        input.setText("")
        store.items().add(UiItem.User(text, attachment?.name))
        notifyAndScroll()
        val userMessage = ChatMessage("user", text, listOfNotNull(attachment))
        store.history().add(userMessage)

        val activeMode = store.mode
        val isNormal = activeMode == Mode.NORMAL
        // Save the task as open BEFORE any model call so it survives a restart.
        val taskId = if (isNormal) memory.startTask(text) else null
        if (isNormal) memory.saveMessage("user", text)
        val system = if (isNormal) AgentPrompt.withMemory(memory.promptBlock(text)) else AgentPrompt.SYSTEM

        busy = true
        refreshSendState()
        refreshOpenTasks()
        val historySnapshot = store.history().toList()

        activeJob = lifecycleScope.launch {
            var team: AgentTeam? = null
            try {
                val helperLines = HashMap<String, Int>()
                val newTeam = AgentTeam(
                    scope = lifecycleScope,
                    memory = memory,
                    isNormal = isNormal,
                    runHelper = { helperName, brief, depth ->
                        val helperTools = ToolRunner(
                            memory = memory,
                            files = fileStore,
                            team = team,
                            agentName = helperName,
                            depth = depth
                        )
                        val helperSystem = AgentPrompt.helperPrompt(
                            helperName, brief, depth,
                            if (isNormal) memory.promptBlock(brief) else ""
                        )
                        Agent(client).run(
                            endpoints = endpoints,
                            maxSteps = 6,
                            history = listOf(ChatMessage("user", brief)),
                            tools = helperTools,
                            system = helperSystem,
                            onStepStart = { label -> safeLog("HELPER $helperName CALL: ${label.take(140)}") },
                            onStepEnd = { label, ok, snippet ->
                                safeLog("HELPER $helperName END ok=$ok: ${label.take(140)}")
                                if (snippet.isNotBlank()) {
                                    safeLog("HELPER $helperName RESULT: " + snippet.take(220).replace("\n", " | "))
                                }
                            }
                        )
                    },
                    onStart = { helperName, brief ->
                        safeLog("HELPER $helperName STARTED: ${brief.take(120)}")
                        if (store.mode == activeMode) {
                            runOnUiThread {
                                if (store.mode == activeMode) {
                                    helperLines[helperName] = store.items().size
                                    store.items().add(
                                        UiItem.Step(
                                            "helper $helperName: " + brief.replace(Regex("\\s+"), " ").take(70),
                                            StepState.RUNNING
                                        )
                                    )
                                    notifyAndScroll()
                                }
                            }
                        }
                    },
                    onDone = { helperName, ok, line ->
                        safeLog("HELPER $helperName ${if (ok) "DONE" else "FAILED"}: $line")
                        if (store.mode == activeMode) {
                            runOnUiThread {
                                val idx = helperLines[helperName]
                                if (idx != null && idx >= 0 && idx < store.items().size) {
                                    store.items()[idx] = UiItem.Step(
                                        "helper $helperName ${if (ok) "done" else "failed"}: $line",
                                        if (ok) StepState.DONE else StepState.FAILED
                                    )
                                    adapter.notifyItemChanged(idx)
                                }
                            }
                        }
                    }
                )
                team = newTeam
                activeTeam = newTeam
                val mainTools = ToolRunner(
                    memory = memory,
                    files = fileStore,
                    team = newTeam,
                    agentName = "main",
                    depth = 0
                )
                val agent = Agent(client)
                val finalText = agent.run(
                    endpoints = endpoints,
                    maxSteps = 12,
                    history = historySnapshot,
                    tools = mainTools,
                    system = system,
                    onStepStart = { label ->
                        safeLog("CALL: $label")
                        if (isNormal) memory.touchTask(taskId, TaskStatus.WORKING, label)
                        if (store.mode == activeMode) {
                            store.items().add(UiItem.Step(label, StepState.RUNNING))
                            currentStepIndex = adapter.lastIndex()
                            notifyAndScroll()
                        }
                    },
                    onStepEnd = { label, ok, snippet ->
                        safeLog("END ok=$ok: $label")
                        if (snippet.isNotBlank()) {
                            safeLog("RESULT: " + snippet.take(360).replace("\n", " | "))
                        }
                        if (isNormal) memory.touchTask(taskId, TaskStatus.WORKING, label)
                        if (store.mode == activeMode && currentStepIndex >= 0 && currentStepIndex < store.items().size) {
                            store.items()[currentStepIndex] =
                                UiItem.Step(label, if (ok) StepState.DONE else StepState.FAILED)
                            adapter.notifyItemChanged(currentStepIndex)
                        }
                        if (snippet.contains("Screen control is off") && !phoneSetupAdded && store.mode == activeMode) {
                            phoneSetupAdded = true
                            store.items().add(
                                UiItem.PhoneSetup(
                                    "Screen control is off. Turn on Fixer Screen Control in Settings > Accessibility."
                                )
                            )
                            notifyAndScroll()
                        }
                    }
                )
                if (store.mode == activeMode) {
                    store.history().add(ChatMessage("assistant", finalText))
                    store.items().add(UiItem.Agent(finalText))
                    speakFinalAnswer(finalText)
                }
                if (isNormal) {
                    memory.saveMessage("assistant", finalText)
                    memory.finishTask(taskId, TaskStatus.DONE, "Answered.")
                }
            } catch (e: CancellationException) {
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, if (stoppedByUser) "Stopped by STOP." else "Cancelled.")
                if (stoppedByUser && store.mode == activeMode) {
                    store.items().add(UiItem.Agent("Stopped by STOP.", true))
                    notifyAndScroll()
                }
                throw e
            } catch (e: Exception) {
                val err = "Model call failed: ${e.message ?: "unknown error"}"
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, err)
                if (store.mode == activeMode) {
                    val h = store.history()
                    if (h.isNotEmpty() && h.last().role == "user") h.removeAt(h.lastIndex)
                    store.items().add(UiItem.Agent(err, true))
                }
            } finally {
                team?.shutdown()
                if (activeTeam === team) activeTeam = null
                busy = false
                currentStepIndex = -1
                PhoneBridge.endJob()
                activeJob = null
                if (stoppedByUser || voiceStatus.text?.toString().orEmpty().startsWith("Stopping")) {
                    setVoiceStatus("", false)
                }
                stoppedByUser = false
                // A finished job returns to the chat; the next open_url opens the browser again.
                BrowserBridge.closeBrowser()
                refreshSendState()
                notifyAndScroll()
                refreshOpenTasks()
            }
        }
    }

    private fun safeLog(msg: String) {
        try {
            Log.i("FixerTool", msg)
        } catch (e: Exception) {
        }
    }

    private fun notifyAndScroll() {
        adapter.notifyDataSetChanged()
        scrollToBottom()
    }

    private fun scrollToBottom() {
        val count = adapter.itemCount
        if (count > 0) {
            chatList.post {
                chatList.scrollToPosition(count - 1)
            }
        }
    }
}
