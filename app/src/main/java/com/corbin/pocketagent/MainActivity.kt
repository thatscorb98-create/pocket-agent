package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var chatList: RecyclerView
    private lateinit var adapter: ChatAdapter
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var statusText: TextView

    private val history = mutableListOf<ChatMessage>()
    private val client = ModelClient()
    private var busy = false
    private var currentStepIndex = -1

    private val browserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        chatList = findViewById(R.id.chatList)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.sendButton)
        statusText = findViewById(R.id.statusText)

        adapter = ChatAdapter()
        chatList.layoutManager = LinearLayoutManager(this)
        chatList.adapter = adapter

        BrowserBridge.launch = { url ->
            browserLauncher.launch(Intent(this, BrowserActivity::class.java).putExtra("url", url))
        }

        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        sendButton.setOnClickListener { send() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send()
                true
            } else false
        }

        adapter.add(
            UiItem.Agent(
                "Hi Corbin. I'm Pocket. Ask me something, or give me a job that needs the browser. " +
                    "For example: \"Open example.com and tell me what the page says.\"\n\n" +
                    "First, open Settings and paste your Gemini or NVIDIA key."
            )
        )
    }

    override fun onResume() {
        super.onResume()
        val s = AppSettings.load(this)
        statusText.text = if (s.isConfigured()) {
            "${if (s.provider == "nvidia") "NVIDIA" else "Gemini"} \u00B7 ${s.activeModel()}"
        } else {
            "No API key yet \u2014 open Settings"
        }
    }

    override fun onDestroy() {
        BrowserBridge.launch = null
        super.onDestroy()
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return
        input.setText("")

        val settings = AppSettings.load(this)
        adapter.add(UiItem.User(text))
        scrollToBottom()

        if (!settings.isConfigured()) {
            adapter.add(UiItem.Agent("No API key yet. Open Settings and paste your Gemini or NVIDIA key.", true))
            scrollToBottom()
            return
        }

        history.add(ChatMessage("user", text))
        busy = true
        sendButton.isEnabled = false

        lifecycleScope.launch {
            try {
                val agent = Agent(client, settings)
                val finalText = agent.run(
                    history = history.toList(),
                    onStepStart = { label ->
                        adapter.add(UiItem.Step(label, StepState.RUNNING))
                        currentStepIndex = adapter.lastIndex()
                        scrollToBottom()
                    },
                    onStepEnd = { label, ok ->
                        adapter.update(
                            currentStepIndex,
                            UiItem.Step(label, if (ok) StepState.DONE else StepState.FAILED)
                        )
                    }
                )
                history.add(ChatMessage("assistant", finalText))
                adapter.add(UiItem.Agent(finalText))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Drop the failed user message so the next try starts clean.
                if (history.isNotEmpty() && history.last().role == "user") history.removeAt(history.lastIndex)
                adapter.add(UiItem.Agent("Model call failed: ${e.message ?: "unknown error"}", true))
            } finally {
                busy = false
                sendButton.isEnabled = true
                currentStepIndex = -1
                scrollToBottom()
            }
        }
    }

    private fun scrollToBottom() {
        val count = adapter.itemCount
        if (count > 0) chatList.post { chatList.scrollToPosition(count - 1) }
    }
}
