package com.corbin.pocketagent

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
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
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var contentView: LinearLayout
    private lateinit var chatList: RecyclerView
    private lateinit var adapter: ChatAdapter
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var settingsButton: Button
    private lateinit var normalButton: Button
    private lateinit var abliteratedButton: Button
    private lateinit var modePill: TextView
    private lateinit var incognitoBadge: TextView
    private lateinit var titleText: TextView
    private lateinit var noticeText: TextView
    private lateinit var divider: View

    private val store = SessionStore()
    private val client = ModelClient()
    private var busy = false
    private var currentStepIndex = -1
    private var internalNavigation = false

    private val greeting =
        "Hi Corbin. I'm Fixer. Ask me something, or give me a job that needs the browser. " +
            "For example: \"Open example.com and tell me what the page says.\""
    private val incognitoNotice =
        "Incognito session. Nothing from this chat is saved. It is wiped when you leave this mode or close the app."

    private val browserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        contentView = findViewById(R.id.contentView)
        chatList = findViewById(R.id.chatList)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.sendButton)
        settingsButton = findViewById(R.id.settingsButton)
        normalButton = findViewById(R.id.normalModeButton)
        abliteratedButton = findViewById(R.id.abliteratedModeButton)
        modePill = findViewById(R.id.modePill)
        incognitoBadge = findViewById(R.id.incognitoBadge)
        titleText = findViewById(R.id.titleText)
        noticeText = findViewById(R.id.noticeText)
        divider = findViewById(R.id.divider)

        normalButton.stateListAnimator = null
        abliteratedButton.stateListAnimator = null
        settingsButton.stateListAnimator = null
        sendButton.stateListAnimator = null

        adapter = ChatAdapter()
        chatList.layoutManager = LinearLayoutManager(this)
        chatList.adapter = adapter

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

        settingsButton.setOnClickListener { openSettings() }
        normalButton.setOnClickListener { requestMode(Mode.NORMAL) }
        abliteratedButton.setOnClickListener { requestMode(Mode.ABLITERATED) }
        sendButton.setOnClickListener { send() }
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

        store.items().add(UiItem.Agent(greeting))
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
    }

    override fun onResume() {
        super.onResume()
        internalNavigation = false
        // A chat task may have finished while Settings or the browser was open.
        applyMode(animate = false)
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app (not just opening our own browser or settings) ends the incognito session.
        if (!internalNavigation && store.isIncognito()) {
            wipeIncognitoSession()
        }
        internalNavigation = false
    }

    override fun onDestroy() {
        BrowserBridge.launch = null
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
        store.enterMode(newMode)
        if (store.mode == Mode.ABLITERATED && store.items().isEmpty()) {
            store.items().add(UiItem.Agent(incognitoNotice))
        }
        applyMode(animate = true)
    }

    private fun wipeIncognitoSession() {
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

    private fun refreshSendState() {
        val p = Palettes.forMode(store.mode)
        val d = resources.displayMetrics.density
        sendButton.isEnabled = !busy
        sendButton.background = Ui.rounded(d, if (busy) p.buttonDisabled else p.buttonFill, null, 0f, 16f)
        sendButton.setTextColor(p.buttonText)
        Ui.glow(sendButton, if (!busy) p.glow else null)
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return

        val endpoint: Endpoint? =
            if (store.mode == Mode.ABLITERATED) CustomEndpointStore.endpoint(this) else BuiltInKeys.normalEndpoint()
        if (endpoint == null) {
            val msg = if (store.mode == Mode.ABLITERATED) {
                "Abliterated mode needs a custom endpoint (base URL, key, model id). Open Settings to set it."
            } else {
                "This build has no built-in model key, so I cannot call the model."
            }
            store.items().add(UiItem.Agent(msg, true))
            notifyAndScroll()
            return
        }

        input.setText("")
        store.items().add(UiItem.User(text))
        notifyAndScroll()
        store.history().add(ChatMessage("user", text))

        busy = true
        refreshSendState()
        val historySnapshot = store.history().toList()
        val activeMode = store.mode

        lifecycleScope.launch {
            try {
                val agent = Agent(client)
                val finalText = agent.run(
                    endpoint = endpoint,
                    maxSteps = 8,
                    history = historySnapshot,
                    onStepStart = { label ->
                        if (store.mode == activeMode) {
                            store.items().add(UiItem.Step(label, StepState.RUNNING))
                            currentStepIndex = adapter.lastIndex()
                            notifyAndScroll()
                        }
                    },
                    onStepEnd = { label, ok ->
                        if (store.mode == activeMode && currentStepIndex >= 0 && currentStepIndex < store.items().size) {
                            store.items()[currentStepIndex] =
                                UiItem.Step(label, if (ok) StepState.DONE else StepState.FAILED)
                            adapter.notifyItemChanged(currentStepIndex)
                        }
                    }
                )
                if (store.mode == activeMode) {
                    store.history().add(ChatMessage("assistant", finalText))
                    store.items().add(UiItem.Agent(finalText))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (store.mode == activeMode) {
                    val h = store.history()
                    if (h.isNotEmpty() && h.last().role == "user") h.removeAt(h.lastIndex)
                    store.items().add(UiItem.Agent("Model call failed: ${e.message ?: "unknown error"}", true))
                }
            } finally {
                busy = false
                currentStepIndex = -1
                refreshSendState()
                notifyAndScroll()
            }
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
