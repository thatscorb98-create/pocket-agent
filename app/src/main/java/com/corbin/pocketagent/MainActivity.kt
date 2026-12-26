package com.corbin.pocketagent

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import android.app.Dialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import kotlinx.coroutines.runInterruptible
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
    private lateinit var inputPrompt: TextView
    private lateinit var sendButton: Button
    private lateinit var attachButton: ImageButton
    private lateinit var attachStatus: TextView
    private lateinit var settingsButton: ImageButton
    private lateinit var speakerButton: ImageButton
    private lateinit var micButton: ImageButton
    private lateinit var voiceStatus: TextView
    private lateinit var stopButton: Button
    private lateinit var normalButton: Button
    private lateinit var abliteratedButton: Button
    private lateinit var abliteratedResetButton: ImageButton
    private lateinit var scheduledButton: ImageButton
    private lateinit var filesButton: ImageButton
    private lateinit var modeSwitch: View
    private lateinit var modePill: TextView
    private lateinit var incognitoBadge: TextView
    private lateinit var titleText: TextView
    private lateinit var noticeText: TextView
    private lateinit var divider: View
    private lateinit var openTaskBar: LinearLayout
    private lateinit var openTaskText: TextView
    private lateinit var openTaskContinue: Button
    private lateinit var inputBar: LinearLayout
    private lateinit var updateCard: LinearLayout
    private lateinit var updateTitle: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button
    private lateinit var updateSkipButton: Button
    private lateinit var whatsNewCard: LinearLayout
    private lateinit var whatsNewTitle: TextView
    private lateinit var whatsNewBody: TextView
    private lateinit var whatsNewClose: Button
    private var pendingUpdate: Updater.Release? = null
    private var deferredUpdate: Updater.Release? = null
    private var updateBusy = false
    private var updateCheckRunning = false
    private var leftAtMs = 0L

    private val store = SessionStore()
    private val client = ModelClient()
    private lateinit var db: MemoryDb
    private lateinit var memory: MemoryService
    private var activeBot: Bot = Bot(BotRules.ROOK_ID, "Rook", "", "blue", false, 0L)
    private val usedSkills = mutableListOf<String>()
    private lateinit var fileStore: FileStore
    private lateinit var lrwStore: LrwStore
    private var lrwAutoRunTried = false
    private var activeTeam: AgentTeam? = null
    private var pendingHandoffBotId: Long? = null
    private var busy = false
    private var currentStepIndex = -1
    private var internalNavigation = false
    private var pendingAttachments: List<Attachment> = emptyList()
    private var pendingPrompt: String = ""
    private var pickResult: CompletableDeferred<AttachmentPack?>? = null
    private var openResultId: Long = -1L
    private var deliveringResults = false
    private var notifPermContinuation: kotlinx.coroutines.CancellableContinuation<Boolean>? = null
    private var loggedMessageCount = 0
    private var ttsSpeaker: TtsSpeaker? = null
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var speaking = false
    private var voiceStatusError = false
    private var activeJob: Job? = null
    private lateinit var approvalRegistry: ApprovalRegistry
    private var approvalGate: ApprovalGate? = null
    private var cloudStepIndex: Int = -1
    private var stoppedByUser = false
    private var phoneSetupAdded = false
    private var menuOverlay: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncPoll = object : Runnable {
        override fun run() {
            SyncManager.pull()
            mainHandler.postDelayed(this, SyncRules.INTERVAL_MS)
        }
    }

    private val resultPoll = object : Runnable {
        override fun run() {
            deliverPendingResults()
            mainHandler.postDelayed(this, 2500)
        }
    }

    /** Checks the Local Reach Workshop daily schedule while the app is open. */
    private val lrwPoll = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                try { maybeAutoStartLrw() } catch (e: Exception) { }
                mainHandler.postDelayed(this, 30_000)
            }
        }
    }

    private val greeting =
        "Hi Corbin. I'm Rook. Ask a question, make a document, draw a picture, or give me a job that needs the browser."
    private val incognitoNotice =
        "Incognito session. Nothing from this chat is saved. It is wiped when you leave this mode or close the app."

    private var browser: InChatBrowser? = null
    private var browserSheet: View? = null
    private var browserSheetColumn: LinearLayout? = null
    private var browserSheetSlot: FrameLayout? = null
    private var browserSheetStatus: TextView? = null
    private var browserSheetAction: TextView? = null
    private var browserSheetTake: Button? = null
    private var browserSheetDone: Button? = null
    private var browserSlot: FrameLayout? = null
    private var browserExpanded = false

    private data class PendingLocationSend(val inputText: String, val attachments: List<Attachment>, val defaultPrompt: String)
    private val locationPrefs by lazy { getSharedPreferences("rook_location", MODE_PRIVATE) }
    private var resolvingLocation = false
    private var pendingLocationSend: PendingLocationSend? = null

    private val locationPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        locationPrefs.edit().putBoolean("asked", true).apply()
        val pending = pendingLocationSend
        pendingLocationSend = null
        if (pending != null) {
            if (granted) resolveLocationAndSend(pending)
            else sendInternal(pending.inputText, pending.attachments, pending.defaultPrompt,
                locationNeeded = true, locationPlace = null, locationUnavailable = true)
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val c = notifPermContinuation
        notifPermContinuation = null
        if (c != null && c.isActive) c.resume(granted)
    }

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            setVoiceStatus("Microphone is on. Hold Mic and speak.", false)
        } else {
            setVoiceStatus("Microphone permission is off. Rook still works with typing.", true)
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
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is off. Rook still works with typing."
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
            val att = withContext(Dispatchers.IO) { readAttachmentPack(uri) }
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
        inputPrompt = findViewById(R.id.inputPrompt)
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
        abliteratedResetButton = findViewById(R.id.abliteratedResetButton)
        scheduledButton = findViewById(R.id.scheduledButton)
        filesButton = findViewById(R.id.filesButton)
        modeSwitch = findViewById(R.id.modeSwitch)
        modePill = findViewById(R.id.modePill)
        incognitoBadge = findViewById(R.id.incognitoBadge)
        titleText = findViewById(R.id.titleText)
        noticeText = findViewById(R.id.noticeText)
        divider = findViewById(R.id.divider)
        openTaskBar = findViewById(R.id.openTaskBar)
        openTaskText = findViewById(R.id.openTaskText)
        openTaskContinue = findViewById(R.id.openTaskContinue)
        inputBar = findViewById(R.id.inputBar)
        updateCard = findViewById(R.id.updateCard)
        updateTitle = findViewById(R.id.updateTitle)
        updateStatus = findViewById(R.id.updateStatus)
        updateButton = findViewById(R.id.updateButton)
        updateSkipButton = findViewById(R.id.updateSkipButton)
        whatsNewCard = findViewById(R.id.whatsNewCard)
        whatsNewTitle = findViewById(R.id.whatsNewTitle)
        whatsNewBody = findViewById(R.id.whatsNewBody)
        whatsNewClose = findViewById(R.id.whatsNewClose)
        updateSkipButton.stateListAnimator = null
        whatsNewClose.stateListAnimator = null

        normalButton.stateListAnimator = null
        abliteratedButton.stateListAnimator = null
        stopButton.stateListAnimator = null
        openTaskContinue.stateListAnimator = null

        if (AppLockPrefs.enabled(this) && AppLock.machine.isCovered) root.visibility = View.INVISIBLE
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        // A fresh Activity starts a fresh session: any incognito files left by a dead process go now.
        File(cacheDir, "incognito_files").deleteRecursively()
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { store.isIncognito() }
        lrwStore = LrwStore(File(filesDir, "lrw"), incognito = { store.isIncognito() })
        db = MemoryDb(this)
        JobApp.context = applicationContext
        activeBot = BotRules.resolveActive(db.bots(), BotPrefs.active(this))
        memory = MemoryService(db, incognito = { store.isIncognito() }, botId = activeBot.id)
        GitHubSession.store = PrefsGitHubStore(this)
        GitHubSession.store?.let { DebugGitHubSeed.apply(this, it) }
        CloudStore.prefs = CloudPrefs(this)
        try {
            val meta = packageManager.getApplicationInfo(packageName, android.content.pm.PackageManager.GET_META_DATA).metaData
            val ghBase = meta?.getString("rook.github.api") ?: ""
            if (ghBase.startsWith("http")) GitHubSession.apiBase = ghBase
        } catch (e: Exception) { }
        McpStore.prefs = McpPrefs(this)
        SyncManager.setup(this, db) { store.isIncognito() }
        OwnEmailRuntime.init(this)
        if (!store.isIncognito() && store.mode == Mode.NORMAL) {
            lifecycleScope.launch(Dispatchers.IO) {
                try { OwnEmailRuntime.service().ensureInbox() } catch (e: Exception) { }
            }
        }
        SyncHooks.onLocalChange = { SyncManager.requestSync() }
        SyncManager.onPulled = {
            if (!store.isIncognito() && store.mode == Mode.NORMAL) {
                OwnEmailRuntime.onPulled()
            }
            if (!store.isIncognito() && store.mode == Mode.NORMAL && !busy) {
                syncActiveBot()
                refreshOpenTasks()
                if (browser == null) {
                    loadActiveChat()
                    adapter.bind(store.items())
                }
            }
        }
        approvalRegistry = ApprovalRegistry()
        val gate = ApprovalGate(db, { store.isIncognito() }) { req, rec -> showApproval(req, rec) }
        approvalGate = gate
        ApprovalBridge.gate = gate

        adapter = ChatAdapter()
        adapter.onSaveSkill = { draft -> saveSkillFromDraft(draft) }
        adapter.onOfferSkillSave = { index, draft -> dismissSkillOffer(index); saveSkillFromDraft(draft) }
        adapter.onOfferSkillDismiss = { index -> dismissSkillOffer(index) }
        adapter.previewLoader = { name -> fileStore.find(name)?.let { MediaRules.previewFor(it) } }
        adapter.onSuggestionAdd = { id -> onSuggestionAdd(id) }
        adapter.onSuggestionDismiss = { id -> onSuggestionDismiss(id) }
        adapter.onCopyText = { text -> copyBubbleText(text) }
        adapter.onRetryItem = { index -> retryFrom(index) }
        adapter.onShareText = { text -> shareBubbleText(text) }
        adapter.onSharePage = { text -> sharePageFromAnswer(text) }
        adapter.onSaveResult = { text -> saveResultToLibrary(text) }
        adapter.onDeleteItem = { index -> deleteBubble(index) }
        chatList.layoutManager = LinearLayoutManager(this)
        chatList.adapter = adapter
        adapter.imageLoader = { name -> fileStore.find(name) }
        adapter.onSuggestion = { text ->
            input.setText(text)
            input.requestFocus()
            scrollToBottom()
        }
        adapter.onOpenPhoneSettings = { openPhoneSettings() }
        adapter.onOpenFile = { name -> openFileViewer(name) }
        adapter.onSheetAction = { kind, name ->
            if (!busy) {
                val prompt = if (kind == "extract") "Extract the table from $name" else "Summarize this sheet: $name"
                sendInternal(inputText = prompt, attachments = emptyList(), defaultPrompt = prompt, shownOverride = prompt)
            }
        }
        adapter.onShareFile = { name ->
            val f = fileStore.find(name)
            if (f == null) Toast.makeText(this, "No file named $name.", Toast.LENGTH_SHORT).show()
            else {
                if (store.isIncognito()) internalNavigation = true
                val r = FileIntents.share(this, f)
                if (r.startsWith("Could not")) {
                    internalNavigation = false
                    Toast.makeText(this, r, Toast.LENGTH_LONG).show()
                }
            }
        }
        adapter.onApprovalDecide = { id, approve -> decideApproval(id, approve) }
        adapter.onOpenHandoff = { botId -> openHandoffChat(botId) }
        adapter.onBrowserTakeOver = { browser?.takeOver() }
        adapter.onBrowserDone = { browser?.doneIn() }
        adapter.onBrowserExpand = { openBrowserSheet() }
        adapter.onBrowserSlot = { slot ->
            browserSlot = slot
            browser?.let { syncBrowserAttachment() }
        }
        adapter.onBrowserRecycled = { slot ->
            if (!browserExpanded && slot === browserSlot) {
                browser?.detach()
                browserSlot = null
            }
        }
        CloudBridge.progress = { label -> runOnUiThread { showCloudProgress(label) } }
        CloudBridge.notice = { text -> appendAssistantLine(text) }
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
        Ui.applyEdgeToEdge(this, root, contentView) {
            scrollToBottom()
            applyBrowserSheetInsets()
        }

        BrowserBridge.launch = { url ->
            runOnUiThread { openBrowserUrl(url) }
        }
        BrowserBridge.previewLauncher = { displayUrl, html ->
            runOnUiThread { openPreviewHtml(displayUrl, html) }
        }
        JobBridge.scheduleFn = { whenText, what ->
            val now = System.currentTimeMillis()
            val parsed = TimePhrase.parse(whenText, now, fastTest = debugJobFast())
            if (parsed is WhenParse.Ok && parsed.periodic) {
                val cal = java.util.Calendar.getInstance()
                cal.timeInMillis = parsed.runAt
                val daily = parsed.intervalMinutes >= 1440 && parsed.intervalMinutes % 1440 == 0L
                val r = Routine(
                    id = 0, name = RoutineRules.oneLine(what, 40), what = what,
                    trigger = if (daily) "DAILY" else "MINUTES",
                    everyMinutes = parsed.intervalMinutes,
                    atHour = cal.get(java.util.Calendar.HOUR_OF_DAY), atMinute = cal.get(java.util.Calendar.MINUTE),
                    botId = if (store.isIncognito()) BotRules.ROOK_ID else activeBot.id,
                    createdAt = now
                )
                val sched = RoutineScheduler(db, RoutineWorkManagerOps, abliterated = { store.isIncognito() })
                kotlinx.coroutines.runBlocking { sched.save(r) }
            } else {
                JobScheduler(db, WorkManagerOps, fastTest = debugJobFast()).schedule(whenText, what)
            }
        }
        JobBridge.permissionFn = { ensureJobNotificationPermission() }
        fun timerScheduler() = TimerScheduler(
            db, TimerAlarmOps,
            abliterated = { store.mode == Mode.ABLITERATED || store.isIncognito() },
            notifyNow = { t -> Notifier.postTimer(this@MainActivity, t.id, t.text, t.kind != "once") }
        )
        TimerBridge.addFn = { whenText, what ->
            if (store.mode == Mode.ABLITERATED || store.isIncognito()) {
                "Not saved: Abliterated mode never sets timers. Switch to Normal to set one."
            } else {
                var result = timerScheduler().add(whenText, what)
                if (!result.startsWith("Error")) {
                    val allowed = ensureTimerNotificationPermission()
                    if (!allowed) result += " Notification permission is off, so the reminder will not show until you allow notifications."
                }
                result
            }
        }
        TimerBridge.listFn = { timerScheduler().list() }
        TimerBridge.cancelFn = { arg -> timerScheduler().cancel(arg) }
        NotifyBridge.post = { title, text ->
            if (!ensureNotificationPermission()) {
                "Notification permission was refused, so I could not post a notification."
            } else {
                withContext(Dispatchers.Main) { Notifier.post(this@MainActivity, title, text) }
            }
        }
        ShareBridge.launch = { file ->
            if (store.isIncognito()) internalNavigation = true
            FileIntents.share(this, file)
        }
        AskBridge.show = { id, question ->
            store.items().add(UiItem.Ask(id, question))
            notifyAndScroll()
        }
        AttachBridge.pick = { pickAttachments()?.attachments?.firstOrNull() }

        settingsButton.setOnClickListener { openSettings() }
        updateButton.setOnClickListener { startUpdate() }
        updateSkipButton.setOnClickListener { skipPendingUpdate() }
        whatsNewClose.setOnClickListener { whatsNewCard.visibility = View.GONE }
        titleText.setOnClickListener { openSideMenu() }
        titleText.contentDescription = "Menu. Tap for bots, past chats, Automations and Library."
        scheduledButton.setOnClickListener { openTools() }
        filesButton.setOnClickListener { openFiles() }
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
        abliteratedResetButton.setOnClickListener { showRestartAbliteratedConfirm() }
        sendButton.setOnClickListener { send() }
        attachButton.setOnClickListener {
            lifecycleScope.launch {
                val pack = pickAttachments()
                if (pack != null) {
                    if (pack.error != null) {
                        store.items().add(UiItem.Agent(pack.error, true))
                        notifyAndScroll()
                    } else if (pack.attachments.isNotEmpty()) {
                        pendingAttachments = pack.attachments
                        pendingPrompt = pack.prompt
                        updateAttachStatus()
                    }
                }
            }
        }
        attachStatus.setOnClickListener {
            pendingAttachments = emptyList()
            pendingPrompt = ""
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
            inputBar.background = terminalInputBackground(Palettes.forMode(store.mode), resources.displayMetrics.density, hasFocus)
            if (hasFocus) scrollToBottom()
        }
        incognitoBadge.setOnClickListener {
            if (store.isIncognito()) {
                Ui.bottomSheet(
                    this,
                    Palettes.forMode(store.mode),
                    "Incognito session",
                    "Nothing from this chat is saved. Chat, temporary files and browser data are deleted when you leave Abliterated mode or close the app.",
                    "Got it"
                )
            }
        }

        // Restore the active bot's saved Normal chat. In-memory only for incognito.
        loadActiveChat()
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
        handleIntent(intent)
        maybeShowWhatsNewCard()
        maybeCheckForUpdate("open")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        if (intent.getBooleanExtra("lrw_run_now", false)) {
            intent.removeExtra("lrw_run_now")
            mainHandler.post {
                if (!store.isIncognito() && store.mode == Mode.NORMAL) runLrwNow()
            }
        }
        if (intent.hasExtra("show_step_index")) {
            mainHandler.postDelayed({ handleShowStep(intent) }, 350L)
        }
    }

    override fun onResume() {
        super.onResume()
        internalNavigation = false
        // Hidden while the opaque lock shield is up.
        root.visibility = if (AppLockPrefs.enabled(this) && AppLock.machine.isCovered) View.INVISIBLE else View.VISIBLE
        // A chat task may have finished while Settings or the browser was open.
        syncActiveBot()
        applyMode(animate = false)
        maybeShowWhatsNewCard()
        val nowResume = System.currentTimeMillis()
        if (UpdateRules.shouldCheck(nowResume, UpdatePrefs.lastCheck(this), leftAtMs, busy, updateBusy || updateCheckRunning)) {
            maybeCheckForUpdate(if (leftAtMs > 0L && nowResume - leftAtMs >= UpdateRules.AWAY_MS) "return" else "resume")
        } else {
            maybeShowPendingUpdate()
        }
        if (!store.isIncognito() && store.mode == Mode.NORMAL && !busy) {
            // Pick up routine turns and trigger lines that ran in the background.
            loadActiveChat()
            adapter.bind(store.items())
        }
        refreshOpenTasks()
        val target = openResultId
        deliverPendingResults(target)
        if (target > 0) openResultId = -1L
        mainHandler.removeCallbacks(resultPoll)
        mainHandler.postDelayed(resultPoll, 1500)
        if (!store.isIncognito()) {
            SyncManager.pull()
            mainHandler.removeCallbacks(syncPoll)
            mainHandler.postDelayed(syncPoll, SyncRules.INTERVAL_MS)
        }
        // Local Reach Workshop daily schedule check and closed-app alarm.
        if (!store.isIncognito() && store.mode == Mode.NORMAL) {
            try {
                val ws = lrwStore.load()
                LrwAlarmScheduler.schedule(this, ws)
                showAutoRunIfNew()
            } catch (e: Exception) { }
        }
        if (intent.hasExtra("show_step_index")) {
            mainHandler.postDelayed({ handleShowStep(intent) }, 350L)
        }
        maybeAutoStartLrw()
        mainHandler.removeCallbacks(lrwPoll)
        mainHandler.postDelayed(lrwPoll, 30_000)
    }

    override fun onPause() {
        leftAtMs = System.currentTimeMillis()
        mainHandler.removeCallbacks(resultPoll)
        mainHandler.removeCallbacks(syncPoll)
        mainHandler.removeCallbacks(lrwPoll)
        browser?.flushCookies()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        closeSideMenu()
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
        BrowserBridge.previewLauncher = null
        mainHandler.removeCallbacks(lrwPoll)
        adapter.onBrowserTakeOver = null
        adapter.onBrowserDone = null
        adapter.onBrowserExpand = null
        adapter.onBrowserSlot = null
        adapter.onBrowserRecycled = null
        closeInChatBrowser()
        closeBrowserSheet(reattach = false)
        browser?.destroy()
        browser = null
        if (BrowserBridge.host is InChatBrowser) BrowserBridge.host = null
        NotifyBridge.post = null
        ShareBridge.launch = null
        adapter.onOpenFile = null
        adapter.onShareFile = null
        adapter.onSheetAction = null
        adapter.onSuggestion = null
        adapter.onSaveSkill = null
        adapter.onOfferSkillSave = null
        adapter.onOfferSkillDismiss = null
        adapter.onSuggestionAdd = null
        adapter.onSuggestionDismiss = null
        adapter.previewLoader = null
        adapter.onCopyText = null
        adapter.onRetryItem = null
        adapter.onShareText = null
        adapter.onSharePage = null
        adapter.onSaveResult = null
        adapter.onDeleteItem = null
        adapter.imageLoader = null
        AskBridge.show = null
        adapter.onApprovalDecide = null
        CloudBridge.progress = null
        SyncHooks.onLocalChange = null
        SyncManager.onPulled = null
        CloudBridge.notice = null
        ApprovalBridge.gate = null
        approvalGate = null
        approvalRegistry.cancelAll()
        AttachBridge.pick = null
        PhoneBridge.enabledCheck = { false }
        PhoneBridge.onWorkingChanged = null
        PhoneBridge.endJob()
        mainHandler.removeCallbacksAndMessages(null)
        JobBridge.scheduleFn = null
        JobBridge.permissionFn = null
        TimerBridge.addFn = null
        TimerBridge.listFn = null
        TimerBridge.cancelFn = null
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
            closeInChatBrowser()
            AskBridge.registry.cancelAll()
            PhoneBridge.halt()
            PhoneBridge.endJob()
            activeTeam?.shutdown()
            activeTeam = null
            try { activeJob?.cancel() } catch (e: Exception) { }
            activeJob = null
            stopSpeaking()
        }
        // Nothing from Abliterated mode may survive the Activity: transcript, context and temp files.
        if (::fileStore.isInitialized) AbliteratedRules.destroy(store, fileStore.tempDir)
        store.onActivityDestroyed()
        super.onDestroy()
    }

    /** Back or any finish: Abliterated chat, context and temp files go now. */
    override fun finish() {
        if (::fileStore.isInitialized && (store.isIncognito() || fileStore.hasTempFiles())) {
            if (store.isIncognito()) wipeIncognitoSession() else fileStore.wipeTemp()
        }
        super.finish()
    }

    /** Shows an approval card in chat and waits for Approve or Deny. Called by the approval gate. */
    private suspend fun showApproval(req: ApprovalRequest, rec: ApprovalRecord): Boolean {
        val uiId = if (rec.id > 0) rec.id else approvalRegistry.newTransientId()
        val d = approvalRegistry.register(uiId)
        runOnUiThread {
            store.items().add(UiItem.Approval(uiId, req.action, req.target, req.detail, "waiting", rec.payload, restored = false))
            notifyAndScroll()
        }
        return try {
            d.await()
        } finally {
            approvalRegistry.decide(uiId, false)
        }
    }

    /** Approve or Deny tapped on an approval card. */
    private fun decideApproval(id: Long, approve: Boolean) {
        val items = store.items()
        val idx = items.indexOfFirst { it is UiItem.Approval && it.id == id }
        if (idx < 0) return
        val item = items[idx] as UiItem.Approval
        if (item.status != "waiting") return
        item.status = if (approve) "approved" else "denied"
        adapter.notifyItemChanged(idx)
        if (id > 0) {
            try { db.setApprovalStatus(id, item.status, System.currentTimeMillis()) } catch (e: Exception) { }
        }
        val live = approvalRegistry.decide(id, approve)
        if (!live) {
            // Card restored after a restart: nothing is waiting in memory, so run or cancel it here.
            lifecycleScope.launch {
                val line = if (approve) {
                    val tool = ApprovalPayload.tool(item.payload)
                    if (tool.isBlank()) "Denied: cancelled — ${item.action}."
                    else {
                        try {
                            val tools = ToolRunner(
                                memory = memory,
                                files = fileStore,
                                agentName = "main",
                                depth = 0,
                                onFileMade = { file -> offerMadeFile(file) },
                                onSkillUsed = { },
                                libraryAdd = { b, k, t, r, p, at -> db.addLibrary(b, k, t, r, p, at).also { SyncHooks.saved() } },
                                lrwStore = lrwStore,
                                incognito = { store.isIncognito() }
                            )
                            val call = ToolCall(tool, ApprovalPayload.args(item.payload))
                            val res = withContext(Dispatchers.IO) {
                                ApprovalBridge.replayApproved { tools.run(call) }
                            }
                            res.text
                        } catch (e: Exception) {
                            "Error: " + (e.message ?: "the approved action failed.")
                        }
                    }
                } else "Denied: cancelled — ${item.action}."
                appendAssistantLine(line)
            }
        }
        scrollToBottom()
    }

    /** One cloud progress line at a time in chat: queued, running, done or failed. */
    private fun showCloudProgress(label: String) {
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        val items = store.items()
        val state = when {
            label.contains("failed", true) -> StepState.FAILED
            label.contains("done", true) -> StepState.DONE
            else -> StepState.RUNNING
        }
        if (cloudStepIndex >= 0 && cloudStepIndex < items.size && items[cloudStepIndex] is UiItem.Step) {
            items[cloudStepIndex] = UiItem.Step(label, state)
            adapter.notifyItemChanged(cloudStepIndex)
        } else {
            items.add(UiItem.Step(label, state))
            cloudStepIndex = items.size - 1
            notifyAndScroll()
        }
    }

    /** Adds a plain Rook line to the chat and saves it in Normal mode. */
    private fun appendAssistantLine(text: String) {
        runOnUiThread {
            store.items().add(UiItem.Agent(text))
            if (!store.isIncognito()) {
                store.history().add(ChatMessage("assistant", text))
                try { memory.saveMessage("assistant", text) } catch (e: Exception) { }
            }
            notifyAndScroll()
        }
    }

    /** Checks the public releases API on open and on return. Quiet on failure; never during work or in Abliterated. */
    private fun maybeCheckForUpdate(reason: String) {
        if (updateCheckRunning || updateBusy || busy) return
        if (store.isIncognito()) return
        updateCheckRunning = true
        val startedAt = System.currentTimeMillis()
        UpdatePrefs.setLastCheck(this, startedAt)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { Updater.checkForUpdate() }
            updateCheckRunning = false
            val line = when (result) {
                is Updater.Check.Available -> "v${result.release.version} ready"
                is Updater.Check.None -> "up to date"
                is Updater.Check.Failed -> "failed"
            }
            try { Log.i("RookUpdate", "check ($reason) at $startedAt: $line") } catch (e: Exception) { }
            if (result is Updater.Check.Available) {
                if (UpdateRules.isSkipped(result.release.version, UpdatePrefs.skipped(this@MainActivity))) {
                    deferredUpdate = null
                } else {
                    deferredUpdate = result.release
                    maybeShowPendingUpdate()
                }
            }
        }
    }

    private fun maybeShowPendingUpdate() {
        val release = deferredUpdate ?: return
        if (busy || updateBusy || store.isIncognito()) return
        if (UpdateRules.isSkipped(release.version, UpdatePrefs.skipped(this))) { deferredUpdate = null; return }
        if (pendingUpdate?.version == release.version && updateCard.visibility == View.VISIBLE) return
        showUpdateCard(release)
    }

    private fun showUpdateCard(release: Updater.Release) {
        if (store.isIncognito()) return
        pendingUpdate = release
        deferredUpdate = null
        val p = Palettes.forMode(store.mode)
        updateTitle.text = "Rook ${release.version} is ready"
        updateStatus.setTextColor(p.textSecondary)
        updateStatus.text = "Download size ${Updater.formatSize(release.size)}. Tap Update to install in place and keep your chats."
        updateButton.text = "Update"
        updateButton.isEnabled = true
        updateSkipButton.isEnabled = true
        updateCard.visibility = View.VISIBLE
    }

    private fun skipPendingUpdate() {
        val release = pendingUpdate ?: return
        UpdatePrefs.setSkipped(this, release.version)
        deferredUpdate = null
        pendingUpdate = null
        updateCard.visibility = View.GONE
    }

    /** One-time What's new card after an update. Bundled notes work offline. Normal mode only. */
    private fun maybeShowWhatsNewCard() {
        if (store.isIncognito()) {
            whatsNewCard.visibility = View.GONE
            return
        }
        val current = BuildConfig.VERSION_NAME
        val seen = UpdatePrefs.seen(this)
        if (!UpdateRules.shouldShowWhatsNew(seen, current, false)) {
            if (seen.isBlank()) UpdatePrefs.setSeen(this, current)
            return
        }
        if (whatsNewCard.visibility == View.VISIBLE) return
        // Notes come from the CHANGELOG.md copied into assets when present; bundled notes cover a cold start offline.
        val changelog = try { assets.open("CHANGELOG.md").bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
        whatsNewTitle.text = "What's new in Rook $current"
        whatsNewBody.text = ReleaseNotes.body(current, changelog)
        whatsNewCard.visibility = View.VISIBLE
        UpdatePrefs.setSeen(this, current)
    }

    /** Downloads the APK into app cache, then opens the Android installer. */
    private fun startUpdate() {
        val release = pendingUpdate ?: return
        if (updateBusy) return
        if (busy) {
            updateStatus.setTextColor(Palettes.forMode(store.mode).textSecondary)
            updateStatus.text = "A job is running. Wait for it to finish, then tap Update."
            return
        }
        updateBusy = true
        updateButton.isEnabled = false
        updateButton.text = "Updating..."
        updateStatus.setTextColor(Palettes.forMode(store.mode).textSecondary)
        updateStatus.text = "Downloading Rook ${release.version}... 0%"
        lifecycleScope.launch {
            val dir = File(cacheDir, "updates")
            val apk = File(dir, "Rook-${release.version}.apk")
            var lastPct = -1L
            val err = withContext(Dispatchers.IO) {
                dir.mkdirs()
                dir.listFiles()?.forEach { if (it.name != apk.name) it.delete() }
                Updater.download(release.apkUrl, apk) { got, total ->
                    if (total > 0L) {
                        val pct = (got * 100L) / total
                        if (pct != lastPct) {
                            lastPct = pct
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    updateStatus.text = "Downloading Rook ${release.version}... $pct%"
                                }
                            }
                        }
                    }
                }
            }
            if (err != null) {
                updateBusy = false
                updateButton.text = "Try again"
                updateButton.isEnabled = true
                updateStatus.setTextColor(Palettes.forMode(store.mode).errorText)
                updateStatus.text = err
                return@launch
            }
            val installErr = withContext(Dispatchers.Main) { Updater.openInstaller(this@MainActivity, apk) }
            updateBusy = false
            updateButton.text = "Update"
            updateButton.isEnabled = true
            if (installErr != null) {
                updateStatus.setTextColor(Palettes.forMode(store.mode).errorText)
                updateStatus.text = installErr
            } else {
                updateStatus.setTextColor(Palettes.forMode(store.mode).textSecondary)
                updateStatus.text = "Opening the Android installer. Tap Install once."
            }
        }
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

    /** Opens the in-app viewer. The file never goes to another app. */
    private fun openFileViewer(name: String) {
        val f = fileStore.find(name)
        if (f == null) {
            Toast.makeText(this, "No file named $name.", Toast.LENGTH_SHORT).show()
            return
        }
        if (store.isIncognito()) internalNavigation = true
        else try { db.recordFileOpen(f.name, System.currentTimeMillis()) } catch (e: Exception) { }
        try {
            startActivity(
                Intent(this, FileViewerActivity::class.java)
                    .putExtra("name", f.name)
                    .putExtra("mode", store.mode.name)
            )
        } catch (e: Exception) {
            internalNavigation = false
            Toast.makeText(this, "Could not open ${f.name}: ${e.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }

    /** Built-in free Kitani model; an optional custom endpoint overrides it. */
    private fun abliteratedEndpoint(): Endpoint? =
        CustomEndpointStore.endpoint(this) ?: BuiltInKeys.abliteratedEndpoint()

    /** Switches the launcher icon between the blue Normal rook and the red Abliterated rook. */
    private fun setLauncherIcon(mode: Mode) {
        try {
            val pm = packageManager
            val normal = ComponentName(this, "$packageName.LauncherNormal")
            val red = ComponentName(this, "$packageName.LauncherAbliterated")
            val wantNormal = mode == Mode.NORMAL
            val normalNow = pm.getComponentEnabledSetting(normal)
            val redNow = pm.getComponentEnabledSetting(red)
            // DEFAULT (0) means "use the manifest value": Normal is enabled by default, red is disabled.
            val normalOn = normalNow == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                normalNow == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            val redOn = redNow == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val desiredOn = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val desiredOff = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (wantNormal) {
                if (!normalOn) pm.setComponentEnabledSetting(normal, desiredOn, PackageManager.DONT_KILL_APP)
                if (redOn) pm.setComponentEnabledSetting(red, desiredOff, PackageManager.DONT_KILL_APP)
            } else {
                if (!redOn) pm.setComponentEnabledSetting(red, desiredOn, PackageManager.DONT_KILL_APP)
                if (normalOn) pm.setComponentEnabledSetting(normal, desiredOff, PackageManager.DONT_KILL_APP)
            }
        } catch (e: Exception) {
            // Launcher switching is cosmetic. Chat never depends on it.
        }
    }

    private fun requestMode(newMode: Mode) {
        if (newMode == store.mode) return
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (newMode == Mode.ABLITERATED && abliteratedEndpoint() == null) {
            // Abliterated mode stays off. Never fall back to the normal model.
            Ui.bottomSheet(
                this,
                Palettes.forMode(store.mode),
                "Abliterated mode is off",
                "Abliterated mode needs its built-in model key or a custom endpoint in Settings. It will not fall back to the normal model.",
                "Open Settings"
            ) { openSettings() }
            return
        }
        val leavingAbliterated = store.isIncognito()
        val hadTempFiles = fileStore.hasTempFiles()
        closeInChatBrowser()
        if (newMode == Mode.ABLITERATED) {
            approvalRegistry.cancelAll()
            fileStore.wipeTemp()
        } else if (leavingAbliterated) {
            // Leaving the mode wipes the incognito session now, not only when the app closes.
            wipeIncognitoSession()
        }
        store.enterMode(newMode)
        if (leavingAbliterated && hadTempFiles && newMode == Mode.NORMAL) {
            store.items().add(UiItem.Agent("Left Abliterated mode. Temporary files made there were deleted."))
        }
        if (store.mode == Mode.ABLITERATED && store.items().isEmpty()) {
            store.items().add(UiItem.Welcome(greeting))
        }
        pendingAttachments = emptyList()
        pendingPrompt = ""
        updateAttachStatus()
        applyMode(animate = true)
        refreshOpenTasks()
        maybeShowWhatsNewCard()
        maybeShowPendingUpdate()
    }

    /** Short confirm before the Abliterated chat is restarted, so a stray tap cannot wipe it. */
    private fun showRestartAbliteratedConfirm() {
        if (!store.isIncognito()) return
        val p = Palettes.ABLITERATED
        val d = resources.displayMetrics.density
        val dialog = Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.sheetBackground(p, d)
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (24 * d).toInt())
            clipToOutline = true
        }
        val handle = View(this).apply {
            background = Ui.rounded(d, Ui.withAlpha(p.textSecondary, 0.45f), null, 0f, 2f)
        }
        content.addView(handle, LinearLayout.LayoutParams((36 * d).toInt(), (4 * d).toInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = (20 * d).toInt()
        })
        content.addView(TextView(this).apply {
            text = "Restart Abliterated chat?"
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(p.textPrimary)
        })
        content.addView(TextView(this).apply {
            text = "This clears this chat and its temporary files. Normal mode is not touched."
            textSize = 15f
            setTextColor(p.textSecondary)
            setLineSpacing(4 * d, 1f)
            setPadding(0, (8 * d).toInt(), 0, (20 * d).toInt())
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancel = Button(this).apply {
            text = "Cancel"
            isAllCaps = false
            textSize = 15f
            minHeight = (48 * d).toInt()
            setOnClickListener { dialog.dismiss() }
        }
        Ui.quietButton(cancel, p, d, 14f)
        val restart = Button(this).apply {
            text = "Restart"
            isAllCaps = false
            textSize = 15f
            minHeight = (48 * d).toInt()
            setOnClickListener {
                dialog.dismiss()
                restartAbliteratedChat()
            }
        }
        Ui.dangerButton(restart, p, d, 14f)
        row.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(restart, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (10 * d).toInt() })
        content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        dialog.setContentView(content)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            attributes = attributes.apply {
                dimAmount = 0.55f
                windowAnimations = android.R.style.Animation_Dialog
            }
        }
        dialog.show()
    }

    /** Clears the Abliterated chat and its in-memory context, deletes its temp files and returns to the fresh welcome. */
    private fun restartAbliteratedChat() {
        if (!store.isIncognito()) return
        stoppedByUser = false
        try { activeJob?.cancel() } catch (e: Exception) { }
        activeJob = null
        activeTeam?.shutdown()
        activeTeam = null
        approvalRegistry.cancelAll()
        AskBridge.registry.cancelAll()
        PhoneBridge.halt()
        PhoneBridge.endJob()
        closeInChatBrowser()
        stopSpeaking()
        cancelListening()
        busy = false
        currentStepIndex = -1
        cloudStepIndex = -1
        pendingAttachments = emptyList()
        pendingPrompt = ""
        updateAttachStatus()
        AbliteratedRules.reset(store, fileStore.tempDir, greeting)
        adapter.notifyDataSetChanged()
        refreshSendState()
        refreshOpenTasks()
        scrollToBottom()
    }

    private fun wipeIncognitoSession() {
        PhoneBridge.halt()
        PhoneBridge.endJob()
        activeTeam?.shutdown()
        activeTeam = null
        closeInChatBrowser()
        AskBridge.registry.cancelAll()
        pendingAttachments = emptyList()
        pendingPrompt = ""
        updateAttachStatus()
        AbliteratedRules.destroy(store, fileStore.tempDir)
        ModePrefs.setAbliterated(this, false)
        setLauncherIcon(Mode.NORMAL)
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
            overlay.animate().alpha(0f).setDuration(Ui.MOTION_BASE).withEndAction {
                root.removeView(overlay)
                snapshot.recycle()
            }.start()
        }
    }

    private fun applyModeNow() {
        ModePrefs.setAbliterated(this, store.mode == Mode.ABLITERATED)
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density

        root.background = Ui.screenBackground(p)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        setLauncherIcon(store.mode)

        titleText.setTextColor(p.textPrimary)
        updateBotTitle()

        modePill.text = p.pillText
        modePill.background = Ui.gradient(d, p.accentTop, p.accentBottom, null, 0f, 8f)
        modePill.setTextColor(p.accentText)

        // The top bar holds the Abliterated restart icon in place of the old Incognito badge.
        incognitoBadge.visibility = View.GONE
        incognitoBadge.background = Ui.rounded(d, p.badgeFill, p.cardStroke, 1f, 8f)
        incognitoBadge.setTextColor(p.textPrimary)

        abliteratedResetButton.visibility = if (store.isIncognito()) View.VISIBLE else View.GONE
        Ui.iconButton(abliteratedResetButton, p, d)
        Ui.iconButton(settingsButton, p, d)
        Ui.iconButton(scheduledButton, p, d)
        Ui.iconButton(filesButton, p, d)

        modeSwitch.background = Ui.rounded(d, p.trackFill, p.inputBarStroke, 1f, 14f)
        Ui.segmentButton(normalButton, store.mode == Mode.NORMAL, p, d)
        Ui.segmentButton(abliteratedButton, store.mode == Mode.ABLITERATED, p, d)

        divider.setBackgroundColor(p.divider)

        updateCard.background = Ui.cardBackground(d, p.cardTop, p.cardBottom, p.cardStroke, 18f)
        updateTitle.setTextColor(p.textPrimary)
        updateStatus.setTextColor(p.textSecondary)
        Ui.primaryButton(updateButton, p, d, 12f)
        Ui.quietButton(updateSkipButton, p, d, 12f)
        whatsNewCard.background = Ui.cardBackground(d, p.cardTop, p.cardBottom, p.cardStroke, 18f)
        whatsNewTitle.setTextColor(p.textPrimary)
        whatsNewBody.setTextColor(p.textSecondary)
        Ui.quietButton(whatsNewClose, p, d, 12f)
        if (store.isIncognito()) {
            updateCard.visibility = View.GONE
            whatsNewCard.visibility = View.GONE
        }

        openTaskText.setTextColor(p.textSecondary)
        Ui.quietButton(openTaskContinue, p, d, 10f)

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

        Ui.iconButton(attachButton, p, d, p.textSecondary)
        attachStatus.setTextColor(p.textSecondary)
        styleVoiceControls(p, d)

        inputBar.background = terminalInputBackground(p, d, input.hasFocus())
        inputBar.elevation = 0f
        inputPrompt.setTextColor(p.successText)
        input.setBackgroundColor(Color.TRANSPARENT)
        input.setTextColor(p.inputText)
        input.setHintTextColor(p.inputHint)
        input.hint = if (store.isIncognito()) "incognito: message" else "type a message"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            input.textCursorDrawable = Ui.blockCursor(d, p.inputText)
        }

        refreshSendState()

        adapter.setPalette(p)
        adapter.bind(store.items())
        scrollToBottom()
    }

    private fun styleVoiceControls(p: Palette, d: Float) {
        val voiceOn = VoicePrefs.speakerEnabled(this)
        Ui.iconButton(speakerButton, p, d, if (voiceOn) p.accentTop else p.textSecondary)
        Ui.iconButton(micButton, p, d, p.textSecondary)
        if (listening) Ui.filledIconButton(micButton, p, d, p.accentTop, p.accentBottom, p.accentText)
        voiceStatus.setTextColor(if (voiceStatusError) p.errorText else p.textSecondary)
        stopButton.background = Ui.rounded(d, 0xFFD91E1E.toInt(), null, 0f, 18f)
        stopButton.setTextColor(0xFFFFFFFF.toInt())
        Ui.glow(stopButton, p.glow)
    }

    private fun terminalInputBackground(p: Palette, d: Float, focused: Boolean) =
        Ui.rounded(d, p.inputFill, if (focused) p.accentTop else p.inputBarStroke, 1f, 2f)

    private fun refreshSendState() {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        sendButton.isEnabled = !busy
        sendButton.alpha = if (busy) 0.55f else 1f
        Ui.terminalSendButton(sendButton, p, d, !busy)
    }

    private fun updateAttachStatus() {
        val list = pendingAttachments
        if (list.isEmpty()) {
            attachStatus.visibility = View.GONE
            attachStatus.text = ""
        } else {
            attachStatus.text = "Attached: ${list.joinToString(", ") { it.name }} (tap to remove)"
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

    private suspend fun pickAttachments(): AttachmentPack? {
        if (pickResult != null) return null
        val deferred = CompletableDeferred<AttachmentPack?>()
        pickResult = deferred
        attachLauncher.launch(arrayOf(
            "image/*", "application/pdf", "text/*", "application/json", "application/x-yaml",
            "application/octet-stream",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-excel"
        ))
        val result = withTimeoutOrNull(120_000) { deferred.await() }
        if (pickResult === deferred) pickResult = null
        if (result?.note != null && !store.isIncognito()) {
            store.items().add(UiItem.Agent(result.note))
            notifyAndScroll()
        }
        return result
    }

    /** Reads a shared or picked file: image, PDF pages, or plain text. Plain errors for the rest. */
    private fun readAttachmentPack(uri: Uri, mimeHint: String? = null): AttachmentPack {
        return try {
            var name = "shared file"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)?.takeIf { it.isNotBlank() } ?: name
            }
            val mime = contentResolver.getType(uri) ?: mimeHint ?: FileStore.mimeFor(name)
            val ext = name.substringAfterLast('.', "").lowercase()
            if (MediaRules.isAudio(name, mime)) return AttachmentPack(error = MediaRules.AUDIO_LINE)
            if (MediaRules.isVideo(name, mime)) return AttachmentPack(error = MediaRules.VIDEO_LINE)
            if (ext in setOf("xlsx", "pptx", "csv", "tsv", "json", "yaml", "yml")) return readDataFile(uri, name, ext)
            when (AttachmentRules.kind(mime, name)) {
                AttachmentKind.IMAGE -> readImage(uri, name)
                AttachmentKind.PDF -> readPdf(uri, name)
                AttachmentKind.TEXT -> readTextFile(uri, name)
                AttachmentKind.OTHER -> AttachmentPack(error = "I cannot read $name yet. I can read photos, screenshots, PDFs, text, Markdown, CSV, XLSX, PPTX, JSON and YAML files. Audio is not supported yet and video is not supported.")
            }
        } catch (e: SecurityException) {
            AttachmentPack(error = "I could not open that file: Android did not give access to it.")
        } catch (e: OutOfMemoryError) {
            AttachmentPack(error = AttachmentRules.tooLargeMessage())
        } catch (e: Exception) {
            AttachmentPack(error = "I could not read that file: ${e.message ?: "unknown error"}")
        }
    }

    /** Reads XLSX, PPTX, CSV, JSON and YAML into plain text for the model, with a short summary line. */
    private fun readDataFile(uri: Uri, name: String, ext: String): AttachmentPack {
        val input = contentResolver.openInputStream(uri) ?: return AttachmentPack(error = "I could not open $name.")
        val bytes = try { input.use { it.readBytes() } } catch (e: Exception) { return AttachmentPack(error = "I could not read $name.") }
        if (bytes.isEmpty()) return AttachmentPack(error = "That file is empty.")
        if (bytes.size > 12 * 1024 * 1024) return AttachmentPack(error = "$name is too large to read (over 12 MB).")
        return try {
            val raw = String(bytes, Charsets.UTF_8)
            val parsed: ParsedMedia = when (ext) {
                "xlsx" -> DataReaders.xlsx(bytes)
                "pptx" -> DataReaders.pptx(bytes)
                "csv", "tsv" -> DataReaders.csv(name, if (ext == "tsv") raw.replace("\t", ",") else raw)
                "json" -> DataReaders.json(raw) ?: return AttachmentPack(error = "$name is not valid JSON. Check the commas and brackets.")
                else -> DataReaders.yaml(raw)
            }
            val text = (parsed.summary + "\n\n" + parsed.text).take(12000)
            val prompt = when (ext) {
                "xlsx", "csv", "tsv" -> "Read this spreadsheet and tell me what it shows."
                "pptx" -> "Read this presentation and summarize it."
                "json" -> "Read this JSON data and tell me what it contains."
                else -> "Read this YAML data and tell me what it contains."
            }
            AttachmentPack(listOf(Attachment(name, "text/plain", text = text)), AttachmentKind.TEXT, prompt, note = parsed.summary)
        } catch (e: Exception) {
            AttachmentPack(error = "I could not read $name: ${e.message ?: "unknown error"}")
        }
    }

    private fun readImage(uri: Uri, name: String): AttachmentPack {
        val raw = contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > AttachmentRules.MAX_IMAGE_BYTES) return AttachmentPack(error = AttachmentRules.tooLargeMessage())
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: return AttachmentPack(error = "I could not read $name.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return AttachmentPack(error = "I could not read that image.")
        val opts = BitmapFactory.Options().apply { inSampleSize = AttachmentRules.sampleSize(bounds.outWidth, bounds.outHeight) }
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return AttachmentPack(error = "I could not read that image.")
        val (w, h) = AttachmentRules.fit(bmp.width, bmp.height)
        val scaled = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        return AttachmentPack(
            listOf(Attachment(name, "image/jpeg", base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))),
            AttachmentKind.IMAGE,
            AttachmentRules.defaultPrompt(AttachmentKind.IMAGE)
        )
    }

    private fun readPdf(uri: Uri, name: String): AttachmentPack {
        val pfd = contentResolver.openFileDescriptor(uri, "r")
            ?: return AttachmentPack(error = "I could not open that PDF.")
        try {
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total <= 0) return AttachmentPack(error = "That PDF has no pages.")
                val count = minOf(total, AttachmentRules.MAX_PDF_PAGES)
                val pages = ArrayList<Attachment>()
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val scale = minOf(
                            AttachmentRules.MAX_IMAGE_SIDE.toFloat() / page.width,
                            AttachmentRules.MAX_IMAGE_SIDE.toFloat() / page.height
                        ).coerceAtLeast(0.5f)
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val out = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                        bmp.recycle()
                        val pageName = if (count > 1) "$name page ${i + 1}" else name
                        pages.add(Attachment(pageName, "image/jpeg", base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)))
                    }
                }
                return AttachmentPack(pages, AttachmentKind.PDF, AttachmentRules.defaultPrompt(AttachmentKind.PDF))
            }
        } catch (e: Exception) {
            return AttachmentPack(error = "I could not read that PDF. It may be damaged or password protected.")
        } finally {
            runCatching { pfd.close() }
        }
    }

    private fun readTextFile(uri: Uri, name: String): AttachmentPack {
        val input = contentResolver.openInputStream(uri) ?: return AttachmentPack(error = "I could not open $name.")
        val buf = ByteArray(AttachmentRules.MAX_TEXT_BYTES)
        var n = 0
        input.use { stream ->
            while (n < buf.size) {
                val r = stream.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
        }
        val text = String(buf, 0, n, Charsets.UTF_8).take(AttachmentRules.MAX_TEXT_CHARS)
        if (text.isBlank()) return AttachmentPack(error = "That file is empty.")
        return AttachmentPack(
            listOf(Attachment(name, "text/plain", text = text)),
            AttachmentKind.TEXT,
            AttachmentRules.defaultPrompt(AttachmentKind.TEXT)
        )
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            "com.corbin.pocketagent.OPEN_TASKS" -> {
                startActivity(Intent(this, TasksActivity::class.java).putExtra("mode", store.mode.name))
            }
            "com.corbin.pocketagent.OPEN_TOOLS" -> {
                startActivity(Intent(this, ToolsActivity::class.java).putExtra("mode", store.mode.name))
            }
            "com.corbin.pocketagent.OPEN_BOT" -> {
                val id = intent.getLongExtra("bot_id", -1L)
                if (id > 0 && !store.isIncognito() && !busy) {
                    BotPrefs.setActive(this, id)
                    syncActiveBot()
                    applyMode(animate = false)
                }
            }
            "com.corbin.pocketagent.OPEN_BOTS" -> openBots()
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> handleShareIntent(intent)
            Notifier.ACTION_OPEN_RESULT -> {
                val id = intent.getLongExtra(Notifier.EXTRA_RESULT_ID, -1L)
                if (id > 0) {
                    openResultId = id
                    lifecycleScope.launch { deliverPendingResults(id) }
                }
            }
            Notifier.ACTION_OPEN_TIMER -> {
                val msg = intent.getStringExtra(Notifier.EXTRA_TIMER_TEXT).orEmpty().trim()
                if (msg.isNotEmpty() && store.mode == Mode.NORMAL && !store.isIncognito() && !busy) {
                    input.setText(msg)
                    input.setSelection(msg.length)
                    refreshSendState()
                }
            }
        }
    }

    private class SharedRead(val bytes: ByteArray?, val error: String?)

    private fun sharedDisplayName(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) name = c.getString(i)?.takeIf { it.isNotBlank() }.orEmpty()
                }
            }
        } catch (e: Exception) {
        }
        return name.ifBlank { uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "shared file" }
    }

    private fun sharedUris(intent: Intent): List<Uri> {
        val out = ArrayList<Uri>()
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val list: List<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            if (list != null) out.addAll(list)
        } else {
            val one: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (one != null) out.add(one)
        }
        if (out.isEmpty()) {
            val clip = intent.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { out.add(it) }
            }
        }
        return out
    }

    private fun readSharedBytes(uri: Uri): SharedRead {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return SharedRead(null, "it could not be opened.")
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > FileViewerRules.MAX_SHARED_BYTES) return SharedRead(null, "it is too large (over 25 MB).")
                    out.write(buf, 0, n)
                }
                return SharedRead(out.toByteArray(), null)
            }
        } catch (e: SecurityException) {
            SharedRead(null, "Android did not give access to it.")
        } catch (e: OutOfMemoryError) {
            SharedRead(null, "it is too large (over 25 MB).")
        } catch (e: Exception) {
            SharedRead(null, e.message ?: "it could not be read.")
        }
    }

    private fun handleShareIntent(intent: Intent) {
        val uris = sharedUris(intent)
        val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                val incognito = store.mode == Mode.ABLITERATED
                val names = ArrayList<String>()
                val errors = ArrayList<String>()
                val atts = ArrayList<Attachment>()
                var prompt = ""
                for (uri in uris) {
                    val name = sharedDisplayName(uri)
                    val read = withTimeoutOrNull(20_000L) {
                        runInterruptible(Dispatchers.IO) { readSharedBytes(uri) }
                    } ?: SharedRead(null, "it took too long to read (over 20 seconds).")
                    if (read.error != null) {
                        errors.add(FileViewerRules.shareErrorLine(name, read.error))
                        continue
                    }
                    val saved = withContext(Dispatchers.IO) { fileStore.saveSharedBytes(name, read.bytes ?: ByteArray(0)) }
                    if (!saved.ok || saved.file == null) {
                        errors.add(FileViewerRules.shareErrorLine(name, saved.message.removePrefix("Error: ")))
                        continue
                    }
                    names.add(saved.file.name)
                    if (!incognito) {
                        try { db.recordFile(saved.file.name, activeBot.id, System.currentTimeMillis()) } catch (e: Exception) { }
                    }
                    val pack = withContext(Dispatchers.IO) { readAttachmentPack(uri, intent.type) }
                    if (pack.attachments.isNotEmpty()) {
                        atts.addAll(pack.attachments)
                        if (prompt.isBlank()) prompt = pack.prompt
                    }
                }
                if (names.isNotEmpty()) {
                    val line = FileViewerRules.savedLine(names, incognito)
                    store.history().add(ChatMessage("assistant", line))
                    store.items().add(UiItem.Agent(line))
                    if (!incognito) {
                        try { memory.saveMessage("assistant", line); SyncHooks.saved() } catch (e: Exception) { }
                    }
                    if (atts.isNotEmpty()) {
                        pendingAttachments = atts
                        pendingPrompt = prompt
                        updateAttachStatus()
                    }
                }
                for (e in errors) store.items().add(UiItem.Agent(e, true))
                notifyAndScroll()
                if (sharedText.isNotBlank() && atts.isNotEmpty() && !busy) {
                    sendInternal(
                        inputText = sharedText,
                        attachments = atts,
                        defaultPrompt = prompt,
                        shownOverride = sharedText
                    )
                }
            }
        } else if (sharedText.isNotBlank()) {
            val url = Regex("https?://\\S+").find(sharedText)?.value
            val attachment = Attachment("shared link", "text/plain", text = sharedText.take(4000))
            val prompt = if (url != null) "Read this link and tell me what it says." else "Read this and tell me what it says."
            sendInternal(
                inputText = sharedText,
                attachments = listOf(attachment),
                defaultPrompt = prompt,
                extraPrompt = prompt,
                shownOverride = sharedText
            )
        }
    }

    private fun deliverPendingRoutineRuns() {
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        val runs = db.unshownRoutineRuns().filter { it.botId == activeBot.id }
        if (runs.isEmpty()) return
        var added = false
        for (run in runs) {
            db.markRoutineRunShown(run.id)
            if (run.triggerNote.isNotBlank()) {
                store.history().add(ChatMessage("assistant", run.triggerNote))
                store.items().add(UiItem.Agent(run.triggerNote))
                added = true
            }
            val full = db.recentMessagesForBot(activeBot.id, 12).lastOrNull { it.role == "assistant" && it.content.startsWith("Routine \"${run.routineName}\"") }?.content
                ?: ("Routine \"${run.routineName}\"\n\n${run.result}")
            val late = if (run.late) "\n\n(late: finished at ${RoutineRules.formatRunTime(run.ranAt)})" else ""
            store.history().add(ChatMessage("assistant", full + late))
            store.items().add(UiItem.Agent(full + late))
            added = true
        }
        if (added) {
            adapter.notifyDataSetChanged()
            scrollToBottom()
        }
    }

    /** At most one suggestion a day, only in Normal mode. Rook never adds or changes a routine itself. */
    private fun maybeSuggest() {
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        val now = System.currentTimeMillis()
        val draft = SuggestionRules.pick(db, activeBot.id, now, abliterated = store.isIncognito()) ?: return
        val id = db.addSuggestion(Suggestion(0, draft.text, draft.kind, draft.payload, "pending", now))
        store.items().add(UiItem.Suggestion(id, draft.text))
        notifyAndScroll()
    }

    private fun onSuggestionAdd(id: Long) {
        if (store.isIncognito()) return
        val s = db.suggestions().firstOrNull { it.id == id } ?: return
        db.setSuggestionStatus(id, "added")
        store.items().removeAll { it is UiItem.Suggestion && it.id == id }
        adapter.notifyDataSetChanged()
        internalNavigation = true
        startActivity(
            Intent(this, RoutineActivity::class.java)
                .putExtra("mode", store.mode.name)
                .putExtra("prefill", s.payload)
        )
    }

    private fun onSuggestionDismiss(id: Long) {
        if (store.isIncognito()) return
        db.setSuggestionStatus(id, "dismissed")
        store.items().removeAll { it is UiItem.Suggestion && it.id == id }
        adapter.notifyDataSetChanged()
    }

    private fun deliverPendingResults(targetId: Long = -1L) {
        if (store.isIncognito() || deliveringResults) return
        deliverPendingRoutineRuns()
        val pending = db.pendingResults()
        if (pending.isEmpty()) {
            if (targetId > 0) {
                val r = db.result(targetId) ?: return
                val needle = "Scheduled job: ${r.jobText}"
                val idx = store.items().indexOfFirst { it is UiItem.Agent && it.text.startsWith(needle) }
                if (idx >= 0) chatList.post { (chatList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(idx, 0) }
            }
            return
        }
        deliveringResults = true
        var targetIdx = -1
        try {
            for (r in pending) {
                val text = "Scheduled job: ${r.jobText}\n\n${r.resultText}"
                store.history().add(ChatMessage("assistant", text))
                memory.saveMessage("assistant", text)
                store.items().add(UiItem.Agent(text))
                if (r.id == targetId) targetIdx = store.items().size - 1
                if (!r.notified) {
                    store.items().add(UiItem.Agent("Notification permission is off, so this scheduled result waited inside the app.", true))
                }
                db.markResultDelivered(r.id)
                safeLog("JOB RESULT delivered id=${r.id} what=${r.jobText.take(60)}")
            }
            adapter.notifyDataSetChanged()
        } finally {
            deliveringResults = false
        }
        if (targetIdx >= 0) {
            chatList.post { (chatList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetIdx, 0) }
        } else {
            scrollToBottom()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Opens the side menu: Automations, Library, Projects, bot contacts, past chats and the bottom bar. */
    private fun openSideMenu() {
        closeSideMenu()
        if (AppLockPrefs.enabled(this) && AppLock.machine.isCovered) return
        try {
            currentFocus?.clearFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(root.windowToken, 0)
        } catch (e: Exception) { }
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        val overlay = FrameLayout(this).apply {
            background = Ui.screenBackground(p)
            isClickable = true
            contentDescription = "Side menu"
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        overlay.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Top row: round search button on the left, close on the right.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val search = ImageButton(this).apply {
            setImageResource(R.drawable.ic_search)
            contentDescription = "Search"
            setOnClickListener { openMenuActivity(SearchActivity::class.java) }
        }
        Ui.filledIconButton(search, p, d, p.cardTop, p.cardBottom, p.accentTop, 22f)
        top.addView(search, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            contentDescription = "Close menu"
            setOnClickListener { closeSideMenu() }
        }
        Ui.iconButton(close, p, d)
        top.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        column.addView(top)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        scroll.addView(list)
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })

        fun rowBackground(): RippleDrawable = RippleDrawable(
            ColorStateList.valueOf(Ui.withAlpha(p.textPrimary, 0.10f)), null, null
        )

        fun menuRow(iconRes: Int, label: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(8), 0, dp(8), 0)
                background = rowBackground()
                isClickable = true
                contentDescription = label
                setOnClickListener { onClick() }
            }
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(p.accentTop)
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            row.addView(TextView(this).apply {
                text = label
                textSize = 15.5f
                setTextColor(p.textPrimary)
                setPadding(dp(14), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val chev = ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = ColorStateList.valueOf(Ui.withAlpha(p.textSecondary, 0.7f))
            }
            row.addView(chev, LinearLayout.LayoutParams(dp(20), dp(20)))
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun sectionTitle(text: String) = TextView(this).apply {
            this.text = text
            textSize = 12.5f
            setTextColor(p.textSecondary)
            letterSpacing = 0.06f
            setPadding(dp(8), dp(14), dp(8), dp(4))
        }

        menuRow(R.drawable.ic_clock, "Automations") { openMenuActivity(RoutineActivity::class.java) }
        menuRow(R.drawable.ic_library, "Local Reach Workshop") { openMenuActivity(LrwActivity::class.java) }
        menuRow(R.drawable.ic_clock, "My email") { openMenuActivity(MyEmailActivity::class.java) }
        menuRow(R.drawable.ic_clock, "Triggers") { openMenuActivity(TriggersActivity::class.java) }
        menuRow(R.drawable.ic_share, "Shared pages") { openMenuActivity(SharedPagesActivity::class.java) }
        menuRow(R.drawable.ic_clock, "Dashboard") { openMenuActivity(DashboardActivity::class.java) }
        menuRow(R.drawable.ic_clock, "Workflows") { openMenuActivity(WorkflowsActivity::class.java) }
        menuRow(R.drawable.ic_library, "Library") { openMenuActivity(LibraryActivity::class.java) }
        menuRow(R.drawable.ic_folder, "Projects") {
            if (store.isIncognito()) {
                closeSideMenu()
                openBots()
            } else {
                openMenuActivity(BotsActivity::class.java)
            }
        }

        if (store.isIncognito()) {
            list.addView(TextView(this).apply {
                text = MenuRules.ABL_EMPTY_LINE
                textSize = 14f
                setTextColor(p.textSecondary)
                setLineSpacing(4f * d, 1f)
                setPadding(dp(8), dp(18), dp(8), dp(8))
            })
        } else {
            val contacts = MenuRules.contacts(db.bots(), activeBot.id, abliterated = false)
            list.addView(sectionTitle("Bots"))
            if (contacts.isEmpty()) {
                list.addView(TextView(this).apply {
                    text = MenuRules.EMPTY_BOTS_LINE
                    textSize = 14f
                    setTextColor(p.textSecondary)
                    setPadding(dp(8), dp(6), dp(8), dp(8))
                })
                menuRow(R.drawable.ic_people, "New bot") { openMenuActivity(BotsActivity::class.java, newBot = true) }
            } else {
                for (c in contacts) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(52)
                        setPadding(dp(8), 0, dp(8), 0)
                        background = rowBackground()
                        isClickable = true
                        contentDescription = "Chat with ${c.name}"
                        setOnClickListener { switchBotFromMenu(c.id) }
                    }
                    val avatar = TextView(this).apply {
                        text = c.initial
                        textSize = 16f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(0xFFFFFFFF.toInt())
                        gravity = Gravity.CENTER
                        background = Ui.rounded(d, c.color, null, 0f, 20f)
                    }
                    row.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
                    row.addView(TextView(this).apply {
                        text = c.name
                        textSize = 15.5f
                        setTextColor(p.textPrimary)
                        setPadding(dp(12), 0, 0, 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (c.active) {
                        row.addView(TextView(this).apply {
                            text = "Active"
                            textSize = 12f
                            setTextColor(p.textSecondary)
                        })
                    }
                    list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }

            val chats = MenuRules.chats(db.recentChatTitleRows(40), abliterated = false)
            if (chats.isNotEmpty()) {
                list.addView(sectionTitle("Past chats"))
                for (ch in chats) {
                    val row = TextView(this).apply {
                        text = ch.title
                        textSize = 14.5f
                        setTextColor(p.textPrimary)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        minimumHeight = dp(44)
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), 0, dp(8), 0)
                        background = rowBackground()
                        isClickable = true
                        contentDescription = "Open past chat: ${ch.title}"
                        setOnClickListener { switchBotFromMenu(ch.botId) }
                    }
                    list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
        }

        column.addView(View(this).apply { setBackgroundColor(p.cardStroke) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        // Bottom bar: avatar, new chat icon and a Chat pill in Rook's style.
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val avatarColor = if (store.isIncognito()) p.accentTop else BotColors.of(activeBot.color)
        val avatarLabel = if (store.isIncognito()) "R" else MenuRules.initial(activeBot.name)
        val avatar = TextView(this).apply {
            text = avatarLabel
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = Ui.rounded(d, avatarColor, null, 0f, 22f)
            contentDescription = "Bots"
            isClickable = true
            setOnClickListener {
                closeSideMenu()
                openBots()
            }
        }
        bottom.addView(avatar, LinearLayout.LayoutParams(dp(44), dp(44)))
        bottom.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        val newChat = ImageButton(this).apply {
            setImageResource(R.drawable.ic_new_chat)
            contentDescription = "New chat"
            setOnClickListener {
                closeSideMenu()
                startNewChat()
            }
        }
        Ui.filledIconButton(newChat, p, d, p.inputBarFill, p.inputFill, p.textPrimary, 22f)
        bottom.addView(newChat, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
        val chatPill = Button(this).apply {
            text = "Chat"
            isAllCaps = false
            textSize = 15f
            minHeight = dp(44)
            minWidth = dp(92)
            setPadding(dp(22), 0, dp(22), 0)
            contentDescription = "Back to chat"
            setOnClickListener { closeSideMenu() }
        }
        Ui.primaryButton(chatPill, p, d, 22f)
        bottom.addView(chatPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        column.addView(bottom)

        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The root content view handles window insets, so read them once here for this overlay.
        val wi = ViewCompat.getRootWindowInsets(root)
        if (wi != null) {
            val bars = wi.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            column.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        }
        menuOverlay = overlay
    }

    // ---------- in-chat browser card ----------

    private fun ensureBrowser(): InChatBrowser {
        browser?.let { return it }
        val b = InChatBrowser(this, store.isIncognito(), Palettes.forMode(store.mode))
        b.onState = { st -> onBrowserState(st) }
        b.onClosed = { onBrowserClosed(b) }
        browser = b
        BrowserBridge.host = b
        return b
    }

    private fun openPreviewHtml(displayUrl: String, html: String) {
        if (isFinishing || isDestroyed) {
            BrowserBridge.deliverInitial(PageInfo(displayUrl, "", "", "The browser is not open."))
            return
        }
        val b = ensureBrowser()
        lifecycleScope.launch {
            val info = try {
                b.loadHtml(displayUrl, html)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                PageInfo(displayUrl, "", "", "Could not open the demo page: ${e.message ?: "unknown error"}")
            }
            BrowserBridge.deliverInitial(info)
        }
    }

    private fun openBrowserUrl(url: String) {
        if (isFinishing || isDestroyed) {
            BrowserBridge.deliverInitial(PageInfo(url, "", "", "The browser is not open."))
            return
        }
        val b = ensureBrowser()
        lifecycleScope.launch {
            val info = try {
                b.load(url)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                PageInfo(url, "", "", "Could not open the page: ${e.message ?: "unknown error"}")
            }
            BrowserBridge.deliverInitial(info)
        }
    }

    private fun onBrowserState(st: BrowserUiState) {
        val item = UiItem.Browser(st.url, st.status, st.action, st.takenOver, browserExpanded)
        val items = store.items()
        val idx = items.indexOfFirst { it is UiItem.Browser }
        if (idx >= 0) {
            items[idx] = item
            adapter.notifyItemChanged(idx, "browser")
        } else {
            items.add(item)
            adapter.notifyDataSetChanged()
            scrollToBottom()
        }
        updateBrowserSheet(st)
        if (!browserExpanded) browser?.let { syncBrowserAttachment() }
    }

    private fun onBrowserClosed(b: InChatBrowser) {
        if (browser !== b) return
        if (browserExpanded) closeBrowserSheet(reattach = false)
        if (BrowserBridge.host === b) BrowserBridge.host = null
        browser = null
        browserSlot = null
        val items = store.items()
        if (items.removeAll { it is UiItem.Browser }) adapter.notifyDataSetChanged()
    }

    private fun closeInChatBrowser() {
        val b = browser ?: return
        b.closeBrowser()
    }

    /** Keeps the one WebView attached to either the chat card or the full-screen sheet. */
    private fun syncBrowserAttachment() {
        val b = browser ?: return
        if (browserExpanded) {
            browserSheetSlot?.let { b.attachTo(it) }
        } else {
            browserSlot?.let { b.attachTo(it) }
        }
    }

    private fun openBrowserSheet() {
        val b = browser ?: return
        if (browserExpanded) return
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        val sheet = FrameLayout(this).apply {
            background = Ui.screenBackground(p)
            isClickable = true
            contentDescription = "Browser full screen"
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sheet.addView(col, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val statusTv = TextView(this).apply {
            textSize = 15f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(p.textPrimary)
            text = b.state.status
        }
        head.addView(statusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            contentDescription = "Close browser and return to chat"
            setOnClickListener { closeBrowserSheet() }
        }
        Ui.iconButton(close, p, d)
        head.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(head)

        val actionTv = TextView(this).apply {
            textSize = 12.5f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(p.accentTop)
        }
        val actionParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        actionParams.topMargin = dp(2)
        actionParams.leftMargin = dp(4)
        col.addView(actionTv, actionParams)

        val slot = FrameLayout(this).apply {
            background = Ui.rounded(d, p.stepFill, p.cardStroke, 1f, 12f)
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            contentDescription = "Live web page full screen"
        }
        val slotParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        slotParams.topMargin = dp(8)
        col.addView(slot, slotParams)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val take = Button(this).apply {
            text = "Take over"
            isAllCaps = false
            textSize = 16f
            stateListAnimator = null
            minHeight = dp(48)
            minWidth = 0
            setPadding(dp(6), 0, dp(6), 0)
        }
        val done = Button(this).apply {
            text = "I'm done in"
            isAllCaps = false
            textSize = 16f
            stateListAnimator = null
            minHeight = dp(48)
            minWidth = 0
            setPadding(dp(6), 0, dp(6), 0)
        }
        row.addView(take, LinearLayout.LayoutParams(0, dp(48), 1f))
        val doneParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        doneParams.leftMargin = dp(8)
        row.addView(done, doneParams)
        val rowParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        rowParams.topMargin = dp(10)
        col.addView(row, rowParams)

        root.addView(sheet, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        browserSheet = sheet
        browserSheetColumn = col
        browserSheetSlot = slot
        browserSheetStatus = statusTv
        browserSheetAction = actionTv
        browserSheetTake = take
        browserSheetDone = done
        browserExpanded = true
        applyBrowserSheetInsets()
        updateBrowserSheet(b.state)
        // Wait until the sheet has been measured and laid out before moving the WebView into its slot.
        // Moving it into a 0x0 slot leaves the page surface blank.
        root.postDelayed({
            if (browserExpanded && browserSheetSlot != null) {
                applyBrowserSheetInsets()
                syncBrowserAttachment()
                b.refresh()
            }
        }, 120)
        val idx = store.items().indexOfFirst { it is UiItem.Browser }
        if (idx >= 0) {
            val cur = store.items()[idx] as UiItem.Browser
            store.items()[idx] = cur.copy(expanded = true)
        }
    }

    private fun updateBrowserSheet(st: BrowserUiState) {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        browserSheetStatus?.let { tv ->
            tv.text = st.status
            tv.setTextColor(p.textPrimary)
        }
        browserSheetAction?.let { tv ->
            if (st.action.isBlank()) {
                tv.visibility = View.GONE
            } else {
                tv.visibility = View.VISIBLE
                tv.text = st.action
                tv.setTextColor(p.accentTop)
            }
        }
        val take = browserSheetTake ?: return
        val done = browserSheetDone ?: return
        if (st.takenOver) {
            take.visibility = View.GONE
            done.visibility = View.VISIBLE
            Ui.primaryButton(done, p, d, 14f)
            done.isEnabled = true
            done.alpha = 1f
            done.setOnClickListener { browser?.doneIn() }
        } else {
            take.visibility = View.VISIBLE
            Ui.primaryButton(take, p, d, 14f)
            take.isEnabled = true
            take.alpha = 1f
            take.setOnClickListener { browser?.takeOver() }
            done.visibility = View.VISIBLE
            Ui.quietButton(done, p, d, 14f)
            done.isEnabled = false
            done.alpha = 0.45f
            done.setOnClickListener(null)
        }
    }

    private fun applyBrowserSheetInsets() {
        val col = browserSheetColumn ?: return
        val wi = ViewCompat.getRootWindowInsets(root) ?: return
        val bars = wi.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
        col.setPadding(dp(14), dp(6) + bars.top, dp(14), dp(6) + bars.bottom)
    }

    private fun closeBrowserSheet(reattach: Boolean = true) {
        val sheet = browserSheet ?: return
        browserSheet = null
        browserExpanded = false
        if (reattach) browser?.detach()
        root.removeView(sheet)
        browserSheetColumn = null
        browserSheetSlot = null
        browserSheetStatus = null
        browserSheetAction = null
        browserSheetTake = null
        browserSheetDone = null
        if (!reattach) return
        val idx = store.items().indexOfFirst { it is UiItem.Browser }
        if (idx >= 0) {
            val cur = store.items()[idx] as UiItem.Browser
            store.items()[idx] = cur.copy(expanded = false)
            adapter.notifyItemChanged(idx)
        }
        chatList.post {
            syncBrowserAttachment()
            browser?.refresh()
        }
    }

    @Deprecated("Back closes the side menu before it leaves the chat.")
    override fun onBackPressed() {
        if (browserSheet != null) {
            closeBrowserSheet()
            return
        }
        if (menuOverlay != null) {
            closeSideMenu()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun closeSideMenu() {
        menuOverlay?.let { root.removeView(it) }
        menuOverlay = null
    }

    /** Opens a screen from the side menu and closes the menu first. */
    private fun openMenuActivity(target: Class<out Activity>, newBot: Boolean = false) {
        closeSideMenu()
        internalNavigation = true
        val intent = Intent(this, target).putExtra("mode", store.mode.name)
        if (newBot) intent.putExtra("new_bot", true)
        startActivity(intent)
    }

    /** Tapping a hand-off line opens that bot's own chat. If a job is running, opens when it finishes. */
    private fun openHandoffChat(botId: Long) {
        if (store.isIncognito()) return
        val target = db.bot(botId)
        if (target == null || target.archived) {
            Toast.makeText(this, "That bot is not active any more.", Toast.LENGTH_SHORT).show()
            return
        }
        if (busy) {
            pendingHandoffBotId = botId
            Toast.makeText(this, "Will open ${target.name}'s chat when this job finishes.", Toast.LENGTH_SHORT).show()
            return
        }
        switchBotFromMenu(botId)
    }

    /** Live hand-off line in the caller's chat: running first, then done, timeout or failed. */
    private fun handleDelegationRecord(activeMode: Mode, expectedCallerId: Long, rec: SyncRecord) {
        if (activeMode != Mode.NORMAL || store.mode != activeMode || store.isIncognito()) return
        val v = DelegationRules.parseRecord(rec) ?: return
        if (v.callerBotId != expectedCallerId) return
        runOnUiThread {
            if (store.mode != activeMode || store.isIncognito() || activeBot.id != expectedCallerId) return@runOnUiThread
            val idx = store.items().indexOfFirst { it is UiItem.Handoff && it.pieceId == v.pieceId }
            val item = UiItem.Handoff(v.pieceId, v.callerBotId, v.targetBotId, v.targetName, v.task, v.status)
            if (idx >= 0) {
                store.items()[idx] = item
                adapter.notifyItemChanged(idx)
            } else {
                store.items().add(item)
                notifyAndScroll()
            }
        }
    }

    /** Tapping a bot contact or a past chat opens that bot's chat in Normal mode. */
    private fun switchBotFromMenu(botId: Long) {
        closeSideMenu()
        if (store.isIncognito()) return
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (botId == activeBot.id) {
            scrollToBottom()
            return
        }
        BotPrefs.setActive(this, botId)
        syncActiveBot()
        applyMode(animate = false)
        refreshOpenTasks()
    }

    /** Bottom bar New chat: fresh chat for the active bot. Saved past chats are kept. */
    private fun startNewChat() {
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (store.isIncognito()) {
            restartAbliteratedChat()
            return
        }
        closeInChatBrowser()
        store.history().clear()
        store.items().clear()
        val hi = if (activeBot.id == BotRules.ROOK_ID) greeting
        else "Hi Corbin. I'm ${activeBot.name}." + if (activeBot.job.isNotBlank()) " ${activeBot.job}" else ""
        store.items().add(UiItem.Welcome(hi))
        loggedMessageCount = 0
        currentStepIndex = -1
        cloudStepIndex = -1
        adapter.notifyDataSetChanged()
        refreshOpenTasks()
        scrollToBottom()
    }

    private fun openTools() {
        internalNavigation = true
        startActivity(Intent(this, ToolsActivity::class.java).putExtra("mode", store.mode.name))
    }

    private fun openBots() {
        if (store.isIncognito()) {
            Ui.bottomSheet(
                this,
                Palettes.forMode(store.mode),
                "Abliterated mode belongs to the phone",
                "Bots, memory and skills are off in Abliterated mode, so nothing from this chat is saved to any bot. Switch to Normal to pick, create or edit a bot.",
                "Got it"
            )
            return
        }
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        internalNavigation = true
        startActivity(Intent(this, BotsActivity::class.java).putExtra("mode", store.mode.name))
    }

    /** Loads the active bot's history and welcome line. Never called in Abliterated mode. */
    private fun loadActiveChat() {
        closeInChatBrowser()
        store.history().clear()
        store.items().clear()
        val saved = memory.recentMessages(40)
        if (saved.isEmpty()) {
            val hi = if (activeBot.id == BotRules.ROOK_ID) greeting
            else "Hi Corbin. I'm ${activeBot.name}." + if (activeBot.job.isNotBlank()) " ${activeBot.job}" else ""
            store.items().add(UiItem.Welcome(hi))
        } else {
            for (m in saved) {
                store.history().add(m)
                if (m.role == "user") store.items().add(UiItem.User(m.content))
                else store.items().add(UiItem.Agent(m.content))
            }
        }
        if (!store.isIncognito()) {
            try {
                val rows = SyncManager.delegationRecords()
                    .mapNotNull { DelegationRules.parseRecord(it) }
                    .filter { it.callerBotId == activeBot.id }
                    .sortedBy { it.createdAt }
                for (v in rows) {
                    store.items().add(UiItem.Handoff(v.pieceId, v.callerBotId, v.targetBotId, v.targetName, v.task, v.status))
                }
            } catch (e: Exception) { }
            try {
                for (rec in approvalGate?.restoreWaiting().orEmpty()) {
                    val payload = rec.payload
                    store.items().add(
                        UiItem.Approval(
                            id = rec.id,
                            action = ApprovalPayload.action(payload),
                            target = ApprovalPayload.target(payload),
                            detail = ApprovalPayload.detail(payload),
                            status = "waiting",
                            payload = payload,
                            restored = true
                        )
                    )
                }
            } catch (e: Exception) { }
        }
        loggedMessageCount = store.history().size
        try { db.markRoutineRunsShownForBot(activeBot.id) } catch (e: Exception) { }
    }

    /** Picks up a bot switched or renamed in the Bots screen, and swaps chat + memory with no leakage. */
    private fun syncActiveBot() {
        db.bot(activeBot.id)?.let { activeBot = it }
        val wanted = BotRules.resolveActive(db.bots(), BotPrefs.active(this))
        if (wanted.id != activeBot.id && !busy && !store.isIncognito()) {
            activeBot = wanted
            memory = MemoryService(db, incognito = { store.isIncognito() }, botId = activeBot.id)
            loadActiveChat()
            adapter.bind(store.items())
            refreshOpenTasks()
        }
        updateBotTitle()
    }

    private fun updateBotTitle() {
        titleText.text = if (store.isIncognito()) "Rook" else activeBot.name
    }

    private fun copyBubbleText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (cm == null || text.isBlank()) return
        cm.setPrimaryClip(ClipData.newPlainText("Rook", text))
        Toast.makeText(this, "Copied.", Toast.LENGTH_SHORT).show()
    }

    private fun shareBubbleText(text: String) {
        if (text.isBlank()) return
        try {
            if (store.isIncognito()) internalNavigation = true
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, "Share"))
        } catch (e: Exception) {
            internalNavigation = false
            Toast.makeText(this, "Could not open the share sheet.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Long-press menu Delete: removes that bubble (and its saved history line). */
    private fun deleteBubble(index: Int) {
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        val items = store.items()
        val item = items.getOrNull(index) ?: return
        items.removeAt(index)
        val h = store.history()
        if (item is UiItem.Agent) {
            val i = h.indexOfLast { it.role == "assistant" && (it.content == item.text || it.content.startsWith(item.text)) }
            if (i >= 0) h.removeAt(i)
        } else if (item is UiItem.User) {
            val i = h.indexOfLast { it.role == "user" && (it.content == item.text || it.content.startsWith(item.text)) }
            if (i >= 0) h.removeAt(i)
        }
        adapter.notifyDataSetChanged()
    }

    /** Long-press menu Retry on a bot bubble: sends the user message before it again. */
    private fun retryFrom(index: Int) {
        if (busy) {
            Toast.makeText(this, "Wait for the current task to finish first.", Toast.LENGTH_SHORT).show()
            return
        }
        val items = store.items()
        if (items.getOrNull(index) !is UiItem.Agent) return
        var u = index - 1
        while (u >= 0 && items[u] !is UiItem.User) u--
        if (u < 0) return
        val text = (items[u] as UiItem.User).text
        while (items.size > u) items.removeAt(items.size - 1)
        val h = store.history()
        val hi = h.indexOfLast { it.role == "user" && (it.content == text || it.content.startsWith(text)) }
        if (hi >= 0) while (h.size > hi) h.removeAt(h.size - 1)
        adapter.notifyDataSetChanged()
        sendInternal(inputText = text, attachments = emptyList(), defaultPrompt = text)
    }

    /** Removes the one-time green offer line after Save or No is tapped. */
    private fun dismissSkillOffer(index: Int) {
        val items = store.items()
        val item = items.getOrNull(index) as? UiItem.Agent ?: return
        if (item.offerSkill) {
            items[index] = item.copy(offerSkill = false)
            adapter.notifyItemChanged(index)
        }
    }

    /** Clears any green offer line once the skill has been saved, so a saved turn never offers again. */
    private fun clearSkillOffers() {
        val items = store.items()
        for (i in items.indices) {
            val it = items[i]
            if (it is UiItem.Agent && it.offerSkill) {
                items[i] = it.copy(offerSkill = false)
                adapter.notifyItemChanged(i)
            }
        }
    }

    /** Opens the short Save as skill sheet from the long-press menu or the green offer line. */
    private fun saveSkillFromDraft(draft: SkillDraft) {
        if (!BubbleRules.canSaveSkill(store.mode == Mode.NORMAL) || store.isIncognito()) {
            Toast.makeText(this, "Skills are off in Abliterated mode. Nothing is saved.", Toast.LENGTH_SHORT).show()
            return
        }
        SkillDialog.show(this, Palettes.forMode(store.mode), draft, activeBot.name) { name, steps ->
            val err = SkillRules.validate(name, "", steps, db.skills(activeBot.id))
            if (err != null) "Error: $err"
            else {
                db.addSkill(activeBot.id, name.trim(), "", steps.trim(), System.currentTimeMillis())
                clearSkillOffers()
                SyncHooks.saved()
                Toast.makeText(this, "Saved skill \"${name.trim()}\" for ${activeBot.name}.", Toast.LENGTH_SHORT).show()
                "Saved"
            }
        }
    }

    private fun openScheduled() {
        internalNavigation = true
        startActivity(Intent(this, ScheduledActivity::class.java).putExtra("mode", store.mode.name))
    }

    private fun openFiles() {
        internalNavigation = true
        startActivity(Intent(this, FilesActivity::class.java).putExtra("mode", store.mode.name))
    }

    /** Adds a real Open/Share card for a file just made by make_file. */
    private fun offerMadeFile(file: File, botId: Long = activeBot.id) {
        if (isFinishing || isDestroyed) return
        if (!store.isIncognito()) {
            try {
                db.recordFile(file.name, botId, System.currentTimeMillis())
                SyncHooks.saved()
            } catch (e: Exception) {
            }
        }
        val add = {
            if (!isFinishing && !isDestroyed) {
                store.items().add(UiItem.FileOffer(file.name))
                if (store.isIncognito()) {
                    store.items().add(
                        UiItem.Agent("Incognito file ${file.name}: share it now. It will be deleted when you leave Abliterated mode.")
                    )
                }
                notifyAndScroll()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) add() else runOnUiThread(add)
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
                setVoiceStatus("Rook needs the microphone to hear you. Allow it in the Android prompt.", false)
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                setVoiceStatus("Microphone permission is off. Rook still works with typing.", true)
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
        if (on) {
            Ui.filledIconButton(micButton, p, d, p.accentTop, p.accentBottom, p.accentText)
            micButton.contentDescription = "Listening. Release to send."
        } else {
            Ui.iconButton(micButton, p, d, p.textSecondary)
            micButton.contentDescription = "Hold to speak"
        }
    }

    private fun updateSpeakerButton() {
        val on = VoicePrefs.speakerEnabled(this)
        speakerButton.setImageResource(if (on) R.drawable.ic_volume else R.drawable.ic_volume_off)
        speakerButton.contentDescription = if (on) "Voice on" else "Voice off"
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
        val typed = input.text.toString().trim()
        val pending = PendingLocationSend(typed, pendingAttachments, pendingPrompt)
        val effective = listOf(typed, pendingPrompt).filter { it.isNotBlank() }.joinToString("\n\n")
        if (!busy && !resolvingLocation && effective.isNotBlank() && LocationRules.needsLocation(effective)) {
            val hasPerm = PhoneLocation(this).hasPermission()
            if (hasPerm) {
                resolveLocationAndSend(pending)
                return
            }
            if (!locationPrefs.getBoolean("asked", false)) {
                showLocationPermissionCard(pending)
                return
            }
            sendInternal(
                inputText = typed,
                attachments = pendingAttachments,
                defaultPrompt = pendingPrompt,
                locationNeeded = true,
                locationPlace = null,
                locationUnavailable = true
            )
            return
        }
        sendInternal(
            inputText = typed,
            attachments = pendingAttachments,
            defaultPrompt = pendingPrompt
        )
    }

    /** Finds the rough place, then sends the question with place context. Never keeps exact coordinates. */
    private fun resolveLocationAndSend(pending: PendingLocationSend) {
        if (resolvingLocation) return
        resolvingLocation = true
        lifecycleScope.launch {
            try {
                val place = withContext(Dispatchers.IO) { PhoneLocation(this@MainActivity).currentPlace() }
                resolvingLocation = false
                sendInternal(
                    inputText = pending.inputText,
                    attachments = pending.attachments,
                    defaultPrompt = pending.defaultPrompt,
                    locationNeeded = true,
                    locationPlace = place,
                    locationUnavailable = place == null
                )
            } catch (e: Exception) {
                resolvingLocation = false
                sendInternal(
                    inputText = pending.inputText,
                    attachments = pending.attachments,
                    defaultPrompt = pending.defaultPrompt,
                    locationNeeded = true,
                    locationPlace = null,
                    locationUnavailable = true
                )
            }
        }
    }

    /** One plain permission card, shown only the first time a question needs location. Never on launch. */
    private fun showLocationPermissionCard(pending: PendingLocationSend) {
        pendingLocationSend = pending
        val d = AlertDialog.Builder(this)
            .setTitle("Use your location?")
            .setMessage("Rook can use your area for questions like \"near me\", \"closest\" and \"how far\". It uses a rough place, not your exact address. Your location is never put on a shared page or saved to memory.")
            .setPositiveButton("Allow") { _, _ -> locationPermLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
            .setNegativeButton("Not now") { _, _ ->
                locationPrefs.edit().putBoolean("asked", true).apply()
                pendingLocationSend = null
                sendInternal(pending.inputText, pending.attachments, pending.defaultPrompt,
                    locationNeeded = true, locationPlace = null, locationUnavailable = true)
            }
            .setCancelable(false)
            .create()
        styleAlert(d)
        d.show()
    }

    /** Makes a plain AlertDialog readable in the current dark palette. */
    private fun styleAlert(d: AlertDialog) {
        d.setOnShowListener {
            val p = Palettes.forMode(store.mode)
            fun walk(v: View) {
                if (v is Button) v.setTextColor(p.accentTop)
                else if (v is TextView) v.setTextColor(p.textPrimary)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            d.window?.decorView?.let { walk(it) }
            d.window?.setBackgroundDrawable(Ui.cardBackground(resources.displayMetrics.density, p.cardTop, p.cardBottom, p.cardStroke, 20f, 1f))
        }
    }

    private fun sendInternal(
        inputText: String,
        attachments: List<Attachment>,
        defaultPrompt: String,
        extraPrompt: String = "",
        shownOverride: String? = null,
        lrwRun: Boolean = false,
        lrwTrigger: String = "manual",
        autoLine: String? = null,
        locationNeeded: Boolean = false,
        locationPlace: Place? = null,
        locationUnavailable: Boolean = false
    ) {
        if (busy) return
        val modelText = listOf(inputText, extraPrompt).filter { it.isNotBlank() }.joinToString("\n\n")
            .ifBlank { defaultPrompt }
            .ifBlank { if (attachments.isNotEmpty()) "Tell me about the attached file." else "" }
        val shownText = shownOverride ?: inputText.ifBlank { defaultPrompt }
            .ifBlank { if (attachments.isNotEmpty()) "Tell me about the attached file." else "" }
        if (modelText.isEmpty() && attachments.isEmpty()) return
        if (modelText.isEmpty()) return
        stopSpeaking()
        val vs = voiceStatus.text?.toString().orEmpty()
        if (vs.startsWith("Heard") || vs.startsWith("Listening") || vs.startsWith("Finishing")) {
            setVoiceStatus("", false)
        }
        phoneSetupAdded = false
        stoppedByUser = false
        input.setText("")
        pendingAttachments = emptyList()
        pendingPrompt = ""
        updateAttachStatus()

        val activeMode = store.mode
        val isNormal = activeMode == Mode.NORMAL
        val attachLabel = if (attachments.isEmpty()) null else attachments.joinToString(", ") { it.name }
        store.items().add(UiItem.User(shownText, attachLabel))
        if (autoLine != null) store.items().add(UiItem.Agent(autoLine))
        notifyAndScroll()
        val userMessage = ChatMessage("user", modelText, attachments)
        store.history().add(userMessage)

        // Image work always goes to the free image path, in Normal and Abliterated, so it never ends as text or a document.
        val imageKind = ImageRequests.classify(modelText, attachments.any { it.base64 != null }, imageFilesInFolder())
        if (imageKind != ImageRequests.Kind.NONE) {
            startImageTurn(activeMode, shownText, modelText, attachments, imageKind)
            return
        }

        val hasImages = attachments.any { it.base64 != null }
        val isPdf = attachments.any { AttachmentRules.kind(it.mime, it.name) == AttachmentKind.PDF }
        val baseEndpoints: List<Endpoint> =
            if (activeMode == Mode.ABLITERATED) listOfNotNull(abliteratedEndpoint()) else BuiltInKeys.normalEndpoints()
        if (baseEndpoints.isEmpty() && !hasImages) {
            val msg = if (activeMode == Mode.ABLITERATED) {
                "Abliterated mode needs its built-in model key or a custom endpoint in Settings."
            } else {
                "This build has no built-in model key, so I cannot call the model."
            }
            store.items().add(UiItem.Agent(msg, true))
            notifyAndScroll()
            return
        }
        // A picture always goes to the baked vision model, in Normal and Abliterated. Abliterated keeps it temporary and unsynced.
        val endpoints = if (hasImages) {
            val vision = Endpoints.forAttachments(BuiltInKeys.normalEndpoints(), true)
            if (vision.isNotEmpty()) vision else Endpoints.forAttachments(baseEndpoints, true)
        } else {
            Endpoints.forAttachments(baseEndpoints, false)
        }
        if (endpoints.isEmpty()) {
            val what = if (isPdf) "PDF" else "image"
            val msg = "I could not read that $what: no model on this phone can take images."
            store.items().add(UiItem.Agent(msg, true))
            notifyAndScroll()
            return
        }

        // Save the task as open BEFORE any model call so it survives a restart.
        val taskId = if (isNormal) memory.startTask(shownText) else null
        if (isNormal) memory.saveMessage("user", shownText)
        usedSkills.clear()
        cloudStepIndex = -1
        val visionNote = if (hasImages) "\n\nA picture is attached to this message. Look only at that picture and answer from what is really visible: name what is there, read text, and describe what it looks like. If it is blurry or unclear, say so plainly. If the model refuses, say it refused. Never invent details that are not in the picture." else ""
        val locationBlock = if (locationNeeded) {
            if (locationPlace != null) LocationRules.contextLine(locationPlace) else LocationRules.unknownContextLine()
        } else ""
        val locationQuery: (String) -> String = if (locationNeeded && locationPlace != null) {
            { q -> LocationRules.applyToQuery(q, locationPlace) }
        } else { { q -> q } }
        val system = (if (isNormal && lrwRun) LrwPrompt.system(lrwStore.load()) else if (isNormal) BotPrompt.single(activeBot, memory.promptBlock(modelText), db.skills(activeBot.id)) else AgentPrompt.abliterated()) +
            visionNote + (if (locationBlock.isNotBlank()) "\n\n" + locationBlock else "")

        store.items().add(UiItem.Typing)
        busy = true
        refreshSendState()
        refreshOpenTasks()
        val historySnapshot = store.history().toList()
        val jobBotId = activeBot.id

        activeJob = lifecycleScope.launch {
            var team: AgentTeam? = null
            var delegationSession: DelegationSession? = null
            try {
                val helperLines = HashMap<String, Int>()
                var sessionRef: DelegationSession? = null
                if (isNormal) {
                    val session = DelegationSession(
                        scope = lifecycleScope,
                        botsProvider = { db.bots().filter { !it.archived }.ifEmpty { listOf(activeBot) } },
                        runPiece = { piece, depth, lineage ->
                            val target = db.bot(piece.targetBotId) ?: throw IllegalStateException("Bot ${piece.targetName} is no longer active.")
                            if (target.archived) throw IllegalStateException("Bot ${target.name} is archived.")
                            if (store.mode != Mode.NORMAL || store.isIncognito()) throw IllegalStateException("Abliterated mode never runs handed-out pieces.")
                            val targetMemory = MemoryService(db, incognito = { store.isIncognito() }, botId = target.id)
                            val givenText = StringBuilder(piece.text)
                            for (name in piece.files) {
                                if (!DelegationRules.isTextFile(name)) continue
                                try {
                                    val f = fileStore.find(name)
                                    if (f != null && f.isFile && f.length() in 1L..65536L) {
                                        givenText.append("\n\nContents of ").append(name).append(":\n").append(f.readText())
                                    }
                                } catch (e: Exception) { }
                            }
                            val taskMessage = DelegationRules.contextMessage(piece.callerName, piece.task, givenText.toString(), piece.files)
                            val prior = targetMemory.recentMessages(20).filter { it.role == "user" || it.role == "assistant" }
                            targetMemory.saveMessage("user", taskMessage)
                            val targetOps = ScopedDelegationOps(
                                sessionRef ?: throw IllegalStateException("Delegation is not ready."),
                                target.id, target.name, depth, lineage, piece.pieceId
                            )
                            val targetTools = ToolRunner(
                                memory = targetMemory,
                                files = fileStore,
                                team = null,
                                delegation = targetOps,
                                agentName = target.name,
                                depth = depth,
                                onFileMade = { file -> offerMadeFile(file, target.id) },
                                libraryAdd = { b, k, t, r, p, at -> db.addLibrary(b, k, t, r, p, at).also { SyncHooks.saved() } },
                                onSkillUsed = { name -> usedSkills.add(name) }
                            )
                            val targetSystem = BotPrompt.delegated(
                                target,
                                targetMemory.promptBlock(piece.task),
                                db.skills(target.id),
                                piece.callerName,
                                depth,
                                db.bots().filter { !it.archived && it.id != target.id }
                            )
                            val out = Agent(client).run(
                                endpoints = endpoints,
                                maxSteps = 8,
                                history = prior + ChatMessage("user", taskMessage),
                                tools = targetTools,
                                system = targetSystem,
                                onStepStart = { label -> safeLog("DELEGATE ${target.name} CALL: ${label.take(140)}") },
                                onStepEnd = { label, ok, snippet ->
                                    safeLog("DELEGATE ${target.name} END ok=$ok: ${label.take(140)}")
                                    if (snippet.isNotBlank()) {
                                        safeLog("DELEGATE ${target.name} RESULT: " + snippet.take(220).replace("\n", " | "))
                                    }
                                }
                            )
                            if (store.mode != Mode.NORMAL || store.isIncognito()) throw IllegalStateException("Abliterated mode never stores handed-out pieces.")
                            targetMemory.saveMessage("assistant", out)
                            SyncHooks.saved()
                            out
                        },
                        publish = { rec ->
                            if (store.mode == Mode.NORMAL && !store.isIncognito()) {
                                lifecycleScope.launch {
                                    try { SyncManager.submitDelegationRecord(rec) } catch (e: Exception) { }
                                }
                            }
                        },
                        onChange = { rec -> handleDelegationRecord(activeMode, jobBotId, rec) },
                        isNormal = { isNormal && store.mode == Mode.NORMAL },
                        isIncognito = { store.isIncognito() }
                    )
                    sessionRef = session
                    delegationSession = session
                }
                val helperCounter = java.util.concurrent.atomic.AtomicInteger(0)
                val newTeam = AgentTeam(
                    scope = lifecycleScope,
                    memory = memory,
                    isNormal = isNormal,
                    runHelper = { helperName, brief, depth ->
                        val helperIdx = helperCounter.getAndIncrement()
                        val orderedEndpoints = if (endpoints.size > 1) {
                            val first = helperIdx % endpoints.size
                            listOf(endpoints[first]) + endpoints.filterIndexed { i, _ -> i != first }
                        } else endpoints
                        val helperTools = ToolRunner(
                            memory = memory,
                            files = fileStore,
                            team = team,
                            // Helpers read pages with a direct fetch, not the shared chat WebView.
                            // That keeps three helpers fast and parallel, and skips blocked pages at once.
                            web = BackgroundWeb(),
                            agentName = helperName,
                            depth = depth,
                            onFileMade = { file -> offerMadeFile(file) },
                            libraryAdd = { b, k, t, r, p, at -> db.addLibrary(b, k, t, r, p, at).also { SyncHooks.saved() } },
                            onSkillUsed = { name -> usedSkills.add(name) },
                            locationQuery = locationQuery
                        )
                        val helperSystem = AgentPrompt.helperPrompt(
                            helperName, brief, depth,
                            if (isNormal) memory.promptBlock(brief) else "",
                            if (isNormal) BotPrompt.single(activeBot, "", db.skills(activeBot.id)) else AgentPrompt.abliterated()
                        ) + (if (locationBlock.isNotBlank()) "\n\n" + locationBlock else "")
                        var out = Agent(client).run(
                            endpoints = orderedEndpoints,
                            maxSteps = 10,
                            history = listOf(ChatMessage("user", brief)),
                            tools = helperTools,
                            system = helperSystem,
                            onStepStart = { label -> safeLog("HELPER $helperName CALL: ${label.take(140)}") },
                            onStepEnd = { label, ok, snippet ->
                                safeLog("HELPER $helperName END ok=$ok: ${label.take(140)}")
                                if (snippet.isNotBlank()) {
                                    safeLog("HELPER $helperName RESULT: " + snippet.take(1800).replace("\n", " | "))
                                    if (ok) team?.notePartial(helperName, snippet.take(500))
                                }
                            },
                            requireWeb = true,
                            hardStopMs = 50_000L
                        )
                        // Guaranteed working route: if the helper model did not return a real page URL,
                        // run its search query and fetch the first readable result directly.
                        if (isNormal && !TeamRules.hasRealSource(out)) {
                            val baseQuery = TeamResearchRules.queryOf(brief)
                            val tried = linkedSetOf<String>()
                            var found = ""
                            for (qq in TeamResearchRules.fallbackQueries(baseQuery)) {
                                if (found.isNotBlank()) break
                                val sr = try { helperTools.run(ToolCall("web_search", org.json.JSONObject().put("query", qq).put("max_results", 5))) } catch (e: Exception) { null } ?: continue
                                if (!sr.ok) continue
                                val urls = Regex("Link:\\s*(https?://[^\\s]+)").findAll(sr.text).map { it.groupValues[1].trimEnd('.', ',', ')') }
                                    .distinct().filter { !TeamRules.isSearchUrl(it) }.take(6).toList()
                                for (u in urls) {
                                    if (found.isNotBlank()) break
                                    if (!tried.add(u)) continue
                                    val info = try { withContext(Dispatchers.IO) { BackgroundWeb.fetchPage(u) } } catch (e: Exception) { continue }
                                    if (info.error != null || info.text.length < 120) continue
                                    val line = TeamResearchRules.pickFinding(info.text, baseQuery)
                                    if (line.isNotBlank()) found = line + "\nLink: " + u
                                }
                            }
                            if (found.isNotBlank()) {
                                safeLog("HELPER $helperName FALLBACK SOURCE: " + found.take(300).replace("\n", " | "))
                                out = found
                            }
                        }
                        out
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
                val rootOps = delegationSession?.let { s ->
                    ScopedDelegationOps(s, activeBot.id, activeBot.name, 0, listOf(activeBot.id), "")
                }
                val mainTools = ToolRunner(
                    memory = memory,
                    files = fileStore,
                    team = newTeam,
                    delegation = rootOps,
                    agentName = "main",
                    depth = 0,
                    onFileMade = { file -> offerMadeFile(file) },
                    libraryAdd = { b, k, t, r, p, at -> db.addLibrary(b, k, t, r, p, at).also { SyncHooks.saved() } },
                    onSkillUsed = { name -> usedSkills.add(name) },
                    lrwStore = lrwStore,
                    incognito = { store.isIncognito() },
                    locationQuery = locationQuery
                )
                val lrwStartedAt = System.currentTimeMillis()
                // A research or price question always runs as a real three-helper team.
                var teamPreInbox = ""
                if (isNormal && newTeam.helperCount() == 0 && TeamResearchRules.isResearchJob(shownText)) {
                    for ((hn, hb) in TeamResearchRules.briefs(shownText)) {
                        newTeam.spawn("main", 0, hn, hb)
                    }
                    teamPreInbox = newTeam.readInbox("main", 15_000L)
                }
                val mainSystem = if (teamPreInbox.isNotBlank()) {
                    system + "\n\nThe three team helpers already ran for this question and finished. Do not call spawn_agent or web_search yourself unless a helper gave no source. Here are their inbox results:\n" +
                        teamPreInbox.take(9000) +
                        "\n\nWrite the final answer from these helper findings. Name each helper's real link. If fewer than three helpers have a real source, say that plainly."
                } else system
                val agent = Agent(client)
                var stepThinking = ""
                var stepRaw = ""
                var stepResult = ""
                var finalText = agent.run(
                    endpoints = endpoints,
                    maxSteps = if (isNormal) 30 else 12,
                    history = historySnapshot,
                    tools = mainTools,
                    system = mainSystem,
                    onModelSwitch = { line ->
                        safeLog("SWITCH: $line")
                        if (store.mode == activeMode) {
                            store.items().add(UiItem.Step(line, StepState.DONE, result = "", raw = ""))
                            notifyAndScroll()
                        }
                    },
                    onStepDetail = { _, thinking, raw ->
                        stepThinking = thinking
                        stepRaw = raw
                        stepResult = ""
                    },
                    onStepResult = { _, result, ok ->
                        stepResult = result
                        if (store.mode == activeMode && currentStepIndex >= 0 && currentStepIndex < store.items().size) {
                            val cur = store.items()[currentStepIndex]
                            if (cur is UiItem.Step) {
                                store.items()[currentStepIndex] = cur.copy(result = result, raw = stepRaw, thinking = stepThinking)
                                adapter.notifyItemChanged(currentStepIndex)
                            }
                        }
                    },
                    onStepStart = { label ->
                        safeLog("CALL: $label")
                        if (isNormal) memory.touchTask(taskId, TaskStatus.WORKING, label)
                        if (store.mode == activeMode) {
                            store.items().add(UiItem.Step(label, StepState.RUNNING, thinking = stepThinking, raw = stepRaw))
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
                            store.items()[currentStepIndex] = UiItem.Step(
                                label,
                                if (ok) StepState.DONE else StepState.FAILED,
                                thinking = stepThinking,
                                result = stepResult,
                                raw = stepRaw
                            )
                            adapter.notifyItemChanged(currentStepIndex)
                        }
                        if (snippet.contains("Screen control is off") && !phoneSetupAdded && store.mode == activeMode) {
                            phoneSetupAdded = true
                            store.items().add(
                                UiItem.PhoneSetup(
                                    "Screen control is off. Turn on Rook Screen Control in Settings > Accessibility."
                                )
                            )
                            notifyAndScroll()
                        }
                    }
                )
                // The team result block always shows each helper finding with its real links and
                // one plain line that says how many helpers came back with a real source.
                if (team != null && team!!.helperCount() > 0) {
                    val block = team!!.reportBlock()
                    if (block.isNotBlank() && !finalText.contains("helpers came back with a real source")) {
                        finalText = finalText.trimEnd() + "\n\n" + block
                    }
                }
                var lrwFinal = finalText
                if (lrwRun && isNormal && !lrwFinal.contains("Nothing was sent", ignoreCase = true)) {
                    lrwFinal = lrwFinal.trimEnd() + "\n\nNothing was sent."
                }
                if (locationNeeded) lrwFinal = LocationRules.ensureLocationLine(lrwFinal, locationPlace, true)
                val shownAnswer = lrwFinal + SkillRules.feedbackLine(usedSkills)
                if (store.mode == activeMode) {
                    store.history().add(ChatMessage("assistant", shownAnswer))
                    store.items().add(UiItem.Agent(shownAnswer, offerSkill = isNormal && agent.lastOfferSkill))
                    speakFinalAnswer(finalText)
                }
                if (isNormal) {
                    memory.saveMessage("assistant", shownAnswer)
                    memory.finishTask(taskId, TaskStatus.DONE, "Answered.")
                    if (lrwRun) {
                        try {
                            val ws = lrwStore.load()
                            val lrwEndedAt = System.currentTimeMillis()
                            val lrwFailed = lrwFinal.contains("stopped early", ignoreCase = true) ||
                                lrwFinal.startsWith("Run failed", ignoreCase = true) ||
                                lrwFinal.contains("could not run", ignoreCase = true)
                            lrwStore.markRun(lrwTrigger, lrwFinal, ws, lrwEndedAt, lrwEndedAt - lrwStartedAt, if (lrwFailed) "failed" else "done")
                        } catch (e: Exception) { }
                    }
                    withContext(Dispatchers.Main) { maybeSuggest() }
                }
            } catch (e: CancellationException) {
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, if (stoppedByUser) "Stopped by STOP." else "Cancelled.")
                if (stoppedByUser && store.mode == activeMode) {
                    store.items().add(UiItem.Agent("Stopped by STOP.", true))
                    notifyAndScroll()
                }
                throw e
            } catch (e: Exception) {
                val err = if (hasImages) {
                    val what = if (isPdf) "PDF" else "image"
                    "I could not read that $what. ${e.message ?: "The model failed."} No image-capable fallback is available."
                } else {
                    FallbackRules.finalLine(null, e.message)
                }
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, err)
                if (store.mode == activeMode) {
                    val h = store.history()
                    if (h.isNotEmpty() && h.last().role == "user") h.removeAt(h.lastIndex)
                    store.items().add(UiItem.Agent(err, true))
                }
            } finally {
                team?.shutdown()
                delegationSession?.shutdown()
                if (activeTeam === team) activeTeam = null
                store.items().removeAll { it is UiItem.Typing }
                busy = false
                currentStepIndex = -1
                PhoneBridge.endJob()
                activeJob = null
                if (stoppedByUser || voiceStatus.text?.toString().orEmpty().startsWith("Stopping")) {
                    setVoiceStatus("", false)
                }
                stoppedByUser = false
                if (isNormal) SyncHooks.saved()
                // The browser card stays in the chat after a job so Corbin can still read or use the page.
                refreshSendState()
                notifyAndScroll()
                refreshOpenTasks()
                maybeShowPendingUpdate()
                val pending = pendingHandoffBotId
                if (pending != null && isNormal && store.mode == activeMode && !store.isIncognito()) {
                    pendingHandoffBotId = null
                    openHandoffChat(pending)
                }
            }
        }
    }

    /** True when the phone has a real internet connection right now. */
    private fun hasNetwork(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) { false }
    }

    /** Starts an LRW run by itself only when due, Normal, idle and online. Never in Abliterated. */
    private fun maybeAutoStartLrw() {
        if (busy || isFinishing || isDestroyed) return
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        if (!hasNetwork()) return
        val ws = lrwStore.load()
        val sched = ws.optJSONObject("schedule") ?: return
        val now = System.currentTimeMillis()
        if (!LrwRules.isDue(sched, now)) return
        val line = LrwRules.autoStartLine(sched, now)
        // Mark today before the model call so a failed run cannot loop all day.
        sched.put("lastRunDay", LrwRules.dayKey(now))
        sched.put("lastRunAt", now)
        lrwStore.save(ws)
        sendInternal(
            inputText = "Run Local Reach Workshop",
            attachments = emptyList(),
            defaultPrompt = "",
            shownOverride = "Local Reach Workshop run",
            lrwRun = true,
            lrwTrigger = "auto",
            autoLine = line
        )
    }

    /** Shows the summary and steps of an automatic closed-app run when Corbin opens Rook. */
    private fun showAutoRunIfNew() {
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        val ws = lrwStore.load()
        val sched = ws.optJSONObject("schedule") ?: return
        val runs = ws.optJSONArray("runs") ?: return
        val last = runs.optJSONObject(runs.length() - 1) ?: return
        if (!last.optBoolean("auto", false)) return
        val at = last.optLong("at", 0L)
        if (at <= 0L || at <= sched.optLong("lastAutoShownAt", 0L)) return
        val whenText = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(at))
        val summary = last.optString("summary", "").trim()
        store.items().add(UiItem.Agent("Local Reach Workshop ran on its own at $whenText while Rook was closed.\n\n$summary"))
        val steps = last.optJSONArray("steps")
        if (steps != null) {
            for (i in 0 until steps.length()) {
                val st = steps.optJSONObject(i) ?: continue
                val state = when (st.optString("state")) {
                    "failed" -> StepState.FAILED
                    "running" -> StepState.RUNNING
                    else -> StepState.DONE
                }
                store.items().add(UiItem.Step(st.optString("label"), state, result = st.optString("detail"), raw = ""))
            }
        }
        sched.put("lastAutoShownAt", at)
        lrwStore.save(ws)
        adapter.notifyDataSetChanged()
        notifyAndScroll()
    }

    /** Scrolls the chat to the step row represented by a mesh node. */
    private fun handleShowStep(intent: Intent) {
        val wanted = intent.getIntExtra("show_step_index", -1)
        val label = intent.getStringExtra("step_label").orEmpty()
        intent.removeExtra("show_step_index")
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        val items = store.items()
        var stepCount = 0
        var match = -1
        for (i in items.indices) {
            val it = items[i]
            if (it is UiItem.Step) {
                if (wanted >= 0 && stepCount == wanted) { match = i; break }
                if (label.isNotBlank() && it.label.contains(label, ignoreCase = true)) { match = i; break }
                stepCount++
            }
        }
        if (match < 0) {
            for (i in items.indices.reversed()) {
                val it = items[i]
                if (it is UiItem.Step && (label.isBlank() || it.label.contains(label, ignoreCase = true))) { match = i; break }
            }
        }
        if (match >= 0) {
            adapter.notifyDataSetChanged()
            chatList.post { (chatList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(match, 80) }
        } else {
            android.widget.Toast.makeText(this, "That step is in the latest run summary. Open Workflows > Mesh for details.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Manual Run now button from the Local Reach Workshop screen. */
    private fun runLrwNow() {
        if (busy) {
            Toast.makeText(this, "Rook is finishing another turn. Try Run now again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }
        if (store.isIncognito() || store.mode != Mode.NORMAL) return
        if (!hasNetwork()) {
            Toast.makeText(this, "No network. Local Reach Workshop needs the internet to find real leads.", Toast.LENGTH_LONG).show()
            return
        }
        sendInternal(
            inputText = "Run Local Reach Workshop",
            attachments = emptyList(),
            defaultPrompt = "",
            shownOverride = "Run Local Reach Workshop now",
            lrwRun = true,
            lrwTrigger = "manual"
        )
    }

    private fun imageFilesInFolder(): List<String> =
        fileStore.newestFirst().map { it.name }.filter { n ->
            n.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        }

    private fun imageMimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    /**
     * Makes or edits a real picture file through the free image path, in both modes.
     * Abliterated stores nothing in memory and keeps its files in the temp folder (deleted on exit).
     */
    private fun startImageTurn(
        activeMode: Mode,
        shownText: String,
        modelText: String,
        attachments: List<Attachment>,
        kind: ImageRequests.Kind
    ) {
        val isNormal = activeMode == Mode.NORMAL
        val isEdit = kind == ImageRequests.Kind.EDIT
        val verb = if (isEdit) "edit" else "make"
        val attachment = if (isEdit) attachments.firstOrNull { it.base64 != null } else null
        val fileName = if (isEdit) ImageRequests.sourceFileForEdit(modelText, imageFilesInFolder()) else null
        val file = if (isEdit && attachment == null && fileName != null) fileStore.find(fileName) else null
        if (isEdit && attachment == null && file == null) {
            store.items().add(
                UiItem.Agent(
                    "Could not edit the picture. Failing step: source picture. Attach it with the paperclip or name a picture already in Rook's files folder (for example photo.jpg).",
                    true
                )
            )
            notifyAndScroll()
            return
        }
        val taskId = if (isNormal) memory.startTask(shownText) else null
        if (isNormal) memory.saveMessage("user", shownText)
        val shortAsk = ImageRequests.generatePrompt(modelText).replace(Regex("\\s+"), " ").take(72)
        val stepText = (if (isEdit) "Editing the picture: " else "Making the picture: ") + shortAsk
        store.items().add(UiItem.Step(stepText, StepState.RUNNING))
        val stepIndex = store.items().size - 1
        store.items().add(UiItem.Typing)
        busy = true
        refreshSendState()
        refreshOpenTasks()
        activeJob = lifecycleScope.launch {
            fun finishStep(ok: Boolean) {
                if (store.mode == activeMode && stepIndex in store.items().indices) {
                    store.items()[stepIndex] = UiItem.Step(stepText, if (ok) StepState.DONE else StepState.FAILED)
                    adapter.notifyItemChanged(stepIndex)
                }
            }
            fun fail(message: String) {
                finishStep(false)
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, message)
                if (store.mode == activeMode) {
                    store.items().add(UiItem.Agent(message, true))
                    notifyAndScroll()
                }
            }
            try {
                val (width, height) = ImageRequests.sizeFor(modelText)
                var sourceBytes: ByteArray? = null
                var sourceMime = ""
                var sourceName = ""
                if (isEdit) {
                    sourceName = if (attachment != null) attachment.name else file!!.name
                    sourceMime = if (attachment != null) imageMimeFor(attachment.name) else ImageGen.mimeForName(file!!.name)
                    sourceBytes = try {
                        withContext(Dispatchers.IO) {
                            if (attachment != null) Base64.decode(attachment.base64, Base64.DEFAULT) else file!!.readBytes()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail("Could not edit the picture. Failing step: reading the source picture. ${e.message ?: "unknown error"}")
                        return@launch
                    }
                    if (sourceBytes!!.isEmpty()) {
                        fail("Could not edit the picture. Failing step: reading the source picture. That picture is empty.")
                        return@launch
                    }
                    if (sourceBytes.size > 8 * 1024 * 1024) {
                        fail("Could not edit the picture. Failing step: reading the source picture. That picture is too large to edit (over 8 MB).")
                        return@launch
                    }
                }
                val prompt = if (isEdit) {
                    try {
                        val source = Attachment(sourceName, sourceMime, base64 = Base64.encodeToString(sourceBytes, Base64.NO_WRAP))
                        withContext(Dispatchers.IO) { ImageGen.editPrompt(modelText, source) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail("Could not edit the picture. Failing step: understanding the edit instruction. ${e.message ?: "unknown error"}")
                        return@launch
                    }
                } else {
                    ImageRequests.generatePrompt(modelText)
                }
                val bytes = try {
                    withContext(Dispatchers.IO) { ImageGen.fetch(prompt, width = width, height = height) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e.message == ImageGen.REFUSED_LINE) fail(e.message!!) else fail("Could not $verb the picture. Failing step: image generation. ${e.message ?: "unknown error"}")
                    return@launch
                }
                val madeName = ImageRequests.fileNameFor(modelText, isEdit, sourceName)
                val made = try {
                    withContext(Dispatchers.IO) { fileStore.saveImageBytes(madeName, bytes) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fail("Could not save the picture. Failing step: saving the file. ${e.message ?: "unknown error"}")
                    return@launch
                }
                if (!made.ok || made.file == null) {
                    fail("Could not save the picture. Failing step: saving the file. ${made.message.removePrefix("Error: ")}")
                    return@launch
                }
                finishStep(true)
                offerMadeFile(made.file)
                val line = if (isNormal) {
                    if (isEdit) "Here is the edited picture: ${made.file.name}" else "Here is the picture: ${made.file.name}"
                } else {
                    "Picture ${made.file.name} came from the free Pollinations image service (${Endpoints.POLLINATIONS_MODEL}). Nothing is saved to memory, and the file is deleted when you leave Abliterated mode."
                }
                if (store.mode == activeMode) {
                    store.history().add(ChatMessage("assistant", line))
                    store.items().add(UiItem.Agent(line))
                    speakFinalAnswer(if (isNormal) "Here is the picture." else "Picture made.")
                }
                if (isNormal) {
                    memory.saveMessage("assistant", line)
                    memory.finishTask(taskId, TaskStatus.DONE, "Answered.")
                }
            } catch (e: CancellationException) {
                finishStep(false)
                if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, if (stoppedByUser) "Stopped by STOP." else "Cancelled.")
                if (stoppedByUser && store.mode == activeMode) {
                    store.items().add(UiItem.Agent("Stopped by STOP.", true))
                    notifyAndScroll()
                }
                throw e
            } catch (e: Exception) {
                fail("Could not $verb the picture. Failing step: image generation. ${e.message ?: "unknown error"}")
            } finally {
                store.items().removeAll { it is UiItem.Typing }
                busy = false
                activeJob = null
                if (stoppedByUser || voiceStatus.text?.toString().orEmpty().startsWith("Stopping")) setVoiceStatus("", false)
                stoppedByUser = false
                if (isNormal) SyncHooks.saved()
                refreshSendState()
                notifyAndScroll()
                refreshOpenTasks()
            }
        }
    }

    private fun debugJobFast(): Boolean = BuildConfig.DEBUG && BuildConfig.MOCK_BASE_URL.isNotBlank()

    private suspend fun ensureTimerNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return Notifier.canNotify(this)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return true
        if (JobPrefs.notifAsked(this)) return false
        JobPrefs.setNotifAsked(this)
        setVoiceStatus("Rook needs notification permission to show your reminder. Allow it in the Android prompt.", false)
        return ensureNotificationPermission()
    }

    private suspend fun ensureJobNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return Notifier.canNotify(this)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return true
        if (JobPrefs.notifAsked(this)) return false
        JobPrefs.setNotifAsked(this)
        setVoiceStatus("Rook needs notification permission to tell you when a job ends. Allow it in the Android prompt.", false)
        return ensureNotificationPermission()
    }

    private fun safeLog(msg: String) {
        try {
            Log.i("RookTool", msg)
        } catch (e: Exception) {
        }
    }

    private fun notifyAndScroll() {
        adapter.animateLast = true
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
    /** Long-press Save result: keep the finished answer in the active bot's Library. */
    private fun saveResultToLibrary(answer: String) {
        val clean = answer.trim()
        if (store.mode != Mode.NORMAL || store.isIncognito()) {
            Toast.makeText(this, "Save result is off in Abliterated mode.", Toast.LENGTH_SHORT).show()
            return
        }
        if (clean.isEmpty()) { Toast.makeText(this, "There is nothing to save.", Toast.LENGTH_SHORT).show(); return }
        val bot = activeBot
        try {
            db.addLibrary(bot.id, LibraryRules.RESULT, LibraryRules.titleFromText(clean), clean, LibraryRules.previewLine(clean), System.currentTimeMillis())
            SyncHooks.saved()
            Toast.makeText(this, "Saved result in ${bot.name}'s Library.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not save the result.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Long-press Share on a finished answer: make a public GitHub Pages page and show the link only inside the app. */
    private fun sharePageFromAnswer(answer: String) {
        if (store.mode != Mode.NORMAL || store.isIncognito()) {
            Toast.makeText(this, "Share is off in Abliterated mode.", Toast.LENGTH_SHORT).show()
            return
        }
        val clean = answer.trim()
        if (clean.isEmpty()) { Toast.makeText(this, "There is nothing to share.", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, "Making page...", Toast.LENGTH_SHORT).show()
        val pageBotId = activeBot.id
        lifecycleScope.launch {
            val pages = SharedPagesStore(File(filesDir, "shared_pages.json"))
            val draft = SharePages.createDraft(clean)
            // Keep the content on this phone before any network call, so a failed publish never loses it.
            pages.upsert(draft)
            val service = PagesService()
            val out = withContext(Dispatchers.IO) { SharePages.publish(draft, service) }
            pages.upsert(out)
            if (out.published && out.url.isNotBlank() && store.mode == Mode.NORMAL && !store.isIncognito()) {
                try {
                    db.addLibrary(pageBotId, LibraryRules.PAGE, LibraryRules.titleFromText(clean), out.url, out.url, System.currentTimeMillis())
                    SyncHooks.saved()
                } catch (e: Exception) { }
            }
            if (store.mode == Mode.NORMAL) showSharePageDialog(out)
        }
    }

    private fun showSharePageDialog(page: SharedPage) {
        if (page.published && page.url.isNotBlank()) {
            val d = AlertDialog.Builder(this)
                .setTitle("Page published")
                .setMessage("Public link:\n" + page.url + "\n\nAnyone with this link can open the page. The link is shown only here to you.")
                .setPositiveButton("Copy link") { _, _ -> copyPageLink(page.url) }
                .setNegativeButton("Remove page") { _, _ -> removeSharedPage(page) }
                .setNeutralButton("Open link") { _, _ ->
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page.url))) }
                    catch (e: Exception) { Toast.makeText(this, "Could not open the browser.", Toast.LENGTH_SHORT).show() }
                }
                .create()
            d.setOnDismissListener {
                Toast.makeText(this, "The link is in Shared pages in the menu.", Toast.LENGTH_SHORT).show()
            }
            styleAlert(d)
            d.show()
        } else {
            val msg = if (page.error.isNotBlank()) page.error else "Could not publish the page. The content is saved on this phone."
            val d = AlertDialog.Builder(this)
                .setTitle("Could not publish page")
                .setMessage(msg + "\n\nA saved copy is in Shared pages in the menu.")
                .setPositiveButton("OK", null)
                .setNeutralButton("Shared pages") { _, _ -> openMenuActivity(SharedPagesActivity::class.java) }
                .create()
            styleAlert(d)
            d.show()
        }
    }

    private fun copyPageLink(url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Rook page link", url))
        Toast.makeText(this, "Link copied.", Toast.LENGTH_SHORT).show()
    }

    private fun removeSharedPage(page: SharedPage) {
        lifecycleScope.launch {
            val pages = SharedPagesStore(File(filesDir, "shared_pages.json"))
            val service = PagesService()
            val out = withContext(Dispatchers.IO) { SharePages.remove(page, service) }
            if (out.error.startsWith(SharePages.REMOVE_FAILED_PREFIX)) {
                pages.upsert(out)
                val d = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Could not remove page")
                    .setMessage(out.error)
                    .setPositiveButton("OK", null)
                    .create()
                styleAlert(d)
                d.show()
            } else {
                pages.remove(page.id)
                val d = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Page removed")
                    .setMessage("The page file was deleted. The public link no longer works.")
                    .setPositiveButton("OK", null)
                    .setNeutralButton("Open link") { _, _ ->
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PageRules.afterRemoveUrl(page.url)))) }
                        catch (e: Exception) { Toast.makeText(this@MainActivity, "Could not open the browser.", Toast.LENGTH_SHORT).show() }
                    }
                    .create()
                styleAlert(d)
                d.show()
            }
        }
    }

}
