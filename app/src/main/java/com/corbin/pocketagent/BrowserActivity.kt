package com.corbin.pocketagent

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONTokener

/** In-app browser the agent controls. Loads a URL, then reports title + visible text back to the agent. */
class BrowserActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var urlText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var targetUrl = ""
    private var delivered = false
    private var incognito = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)

        val mode = when (intent.getStringExtra("mode")) {
            Mode.ABLITERATED.name -> Mode.ABLITERATED
            else -> Mode.NORMAL
        }
        incognito = mode == Mode.ABLITERATED
        val p = Palettes.forMode(mode)
        val root = findViewById<View>(R.id.browserRoot)
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, p)
        findViewById<View>(R.id.browserDivider).setBackgroundColor(p.divider)

        webView = findViewById(R.id.webView)
        urlText = findViewById(R.id.urlText)
        urlText.setTextColor(p.textSecondary)
        findViewById<Button>(R.id.doneButton).setOnClickListener { finish() }

        val raw = intent.getStringExtra("url")?.trim().orEmpty()
        targetUrl = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        urlText.text = targetUrl

        webView.setBackgroundColor(p.background)
        webView.settings.javaScriptEnabled = true
        if (incognito) {
            // Best effort incognito browser: no cache, no cookies, no DOM storage, no saved form data.
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webView.settings.domStorageEnabled = false
            webView.settings.databaseEnabled = false
            webView.settings.saveFormData = false
            CookieManager.getInstance().setAcceptCookie(false)
        } else {
            webView.settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
        }
        webView.settings.loadWithOverviewMode = true
        webView.settings.useWideViewPort = true

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (delivered) return
                view.evaluateJavascript(COLLECT_JS) { rawResult ->
                    if (delivered) return@evaluateJavascript
                    val decoded = try {
                        JSONTokener(rawResult).nextValue() as? String ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    val parts = decoded.split("@@@POCKET@@@", limit = 2)
                    val title = parts.getOrNull(0)?.trim().orEmpty().ifBlank { url }
                    val text = parts.getOrNull(1)?.trim().orEmpty()
                    deliver(url, title, text, null)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    deliver(targetUrl, "", "", "Page failed to load: ${error.description}")
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        handler.postDelayed({
            deliver(targetUrl, "", "", "Timed out after 25 seconds waiting for the page to load.")
        }, 25_000)

        webView.loadUrl(targetUrl)
    }

    private fun deliver(url: String, title: String, text: String, error: String?) {
        if (delivered) return
        delivered = true
        BrowserBridge.deliver(PageInfo(url, title, text, error))
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (incognito) {
            webView.clearCache(true)
            webView.clearHistory()
            webView.clearFormData()
            CookieManager.getInstance().setAcceptCookie(true)
        }
        if (!delivered) {
            delivered = true
            BrowserBridge.deliver(PageInfo(targetUrl, "", "", "The browser was closed before the page finished loading."))
        }
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val COLLECT_JS =
            "(function(){var t=document.title||'';var b=document.body?document.body.innerText:'';return t+'@@@POCKET@@@'+b;})()"
    }
}
