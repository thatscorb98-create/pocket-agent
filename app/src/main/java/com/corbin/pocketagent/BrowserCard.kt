package com.corbin.pocketagent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/** What the chat browser card shows. */
data class BrowserUiState(
    val url: String,
    val title: String,
    val status: String,
    val action: String,
    val takenOver: Boolean
)

/** Implemented by the in-chat browser so tool calls can pause while Corbin has control. */
interface TakeoverHost {
    suspend fun awaitTurn()
}

/** Pure rules for the browser card, status lines and plain failure messages. */
object BrowserRules {
    fun host(url: String): String {
        val t = url.trim()
        if (t.isEmpty()) return ""
        return try {
            val u = java.net.URI(t)
            val h = u.host ?: ""
            if (h.isNotBlank()) h else t.removePrefix("https://").removePrefix("http://").substringBefore('/')
        } catch (e: Exception) {
            t.removePrefix("https://").removePrefix("http://").substringBefore('/')
        }
    }

    fun status(url: String, takenOver: Boolean): String {
        if (takenOver) return "You have control. Rook is waiting."
        val h = host(url)
        return if (h.isBlank()) "Rook is browsing" else "Rook is browsing: $h"
    }

    fun tapped(target: String): String = "Rook tapped: ${oneLine(target, 60)}"

    fun typed(field: String): String = "Rook typed into: ${oneLine(field, 60)}"

    /** Failure text that names the step, the target, and what the page showed. */
    fun failedStep(step: String, target: String, url: String, title: String, pageShowed: String): String {
        val where = when {
            url.isBlank() && title.isBlank() -> "Page: (no page loaded)"
            title.isBlank() -> "Page: $url"
            url.isBlank() -> "Page: $title"
            else -> "Page: $url ($title)"
        }
        val saw = oneLine(pageShowed, 260).trimEnd('.', ' ').ifBlank { "(the page was empty)" }
        return "Error: step $step failed for \"${oneLine(target, 80)}\". $where. Page showed: $saw"
    }

    fun loadFailed(url: String, reason: String): String {
        val r = oneLine(reason, 220).trimEnd('.', ' ').ifBlank { "the page did not load" }
        return "Error: step open_url failed for \"${oneLine(url, 120)}\". $r. Try another URL or the next search result."
    }

    private fun oneLine(s: String, max: Int): String {
        val clean = s.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= max) clean else clean.take(max - 1).trimEnd() + "\u2026"
    }
}

/**
 * One WebView that lives inside the chat as a live card and can expand to a full-screen sheet.
 * Rook drives the page through the WebHost interface. Corbin watches by default, or taps
 * Take over to drive it himself; Rook waits until he taps I'm done in, then carries on from
 * the same page state.
 */
interface HtmlPreviewHost {
    /** Shows a saved local HTML file in the browser card without sending it to the internet. */
    suspend fun loadHtml(displayUrl: String, html: String): PageInfo
}

class InChatBrowser(
    private val activity: Activity,
    private val incognito: Boolean,
    private val palette: Palette
) : WebHost, TakeoverHost, HtmlPreviewHost {
    var onState: ((BrowserUiState) -> Unit)? = null
    var onClosed: (() -> Unit)? = null

    var state = BrowserUiState("", "", BrowserRules.status("", false), "", false)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val accentHex = String.format(Locale.US, "#%06X", 0xFFFFFF and palette.accentTop)
    private var webView: WebView? = null
    private var pageFinished = 0
    private var navStarted = 0
    private var lastError: String? = null
    private var currentUrl = ""
    private var takenOver = false
    private var turn: CompletableDeferred<Unit>? = null
    private var destroyed = false

    private enum class Change { NEW_PAGE, DOM_CHANGED, NO_CHANGE }

    // ---------- card attachment and takeover ----------

    @SuppressLint("ClickableViewAccessibility")
    fun attachTo(container: FrameLayout) {
        if (destroyed) return
        val w = webView ?: return
        if (w.parent === container) return
        if (!container.isLaidOut || container.width == 0 || container.height == 0) {
            container.post {
                if (!destroyed) attachTo(container)
            }
            return
        }
        (w.parent as? ViewGroup)?.removeView(w)
        container.removeAllViews()
        container.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Moving a WebView between the card and the full-screen sheet can leave its surface stale.
        // Resume it and ask for fresh frames so the live page shows at once in the new slot.
        try {
            w.onResume()
            w.resumeTimers()
        } catch (e: Exception) {
        }
        w.requestLayout()
        w.invalidate()
        w.postInvalidateOnAnimation()
        handler.postDelayed({
            if (!destroyed && w.parent === container) {
                w.requestLayout()
                w.invalidate()
            }
        }, 180)
        handler.postDelayed({
            if (!destroyed && w.parent === container) {
                w.requestLayout()
                w.invalidate()
            }
        }, 600)
    }

    /** Reloads the current page in place, so a moved or resized WebView draws the whole page. */
    fun refresh() {
        val w = webView ?: return
        if (destroyed) return
        val u = w.url
        if (!u.isNullOrBlank()) w.reload()
    }

    fun detach() {
        val w = webView ?: return
        val p = w.parent as? ViewGroup ?: return
        p.removeView(w)
    }

    fun takeOver() {
        if (takenOver || destroyed) return
        takenOver = true
        turn = CompletableDeferred()
        webView?.let {
            it.isClickable = true
            it.isFocusableInTouchMode = true
            it.setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
        publish(action = "")
    }

    fun doneIn() {
        if (!takenOver) return
        takenOver = false
        turn?.complete(Unit)
        turn = null
        webView?.let {
            it.setOnTouchListener { _, _ -> true }
        }
        publish(action = "You are done in. Rook carries on.")
    }

    override suspend fun awaitTurn() {
        while (takenOver && !destroyed) {
            val d = turn ?: CompletableDeferred<Unit>().also { turn = it }
            d.await()
        }
    }

    fun flushCookies() {
        if (!incognito) {
            try {
                CookieManager.getInstance().flush()
            } catch (e: Exception) {
            }
        }
    }

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun publish(url: String? = null, action: String? = null) {
        val newUrl = url ?: state.url
        val newAction = action ?: state.action
        val st = BrowserUiState(newUrl, state.title, BrowserRules.status(newUrl, takenOver), newAction, takenOver)
        state = st
        val send: () -> Unit = { onState?.invoke(st) }
        if (isMainThread()) send() else handler.post(send)
    }

    private fun blockTouch(w: WebView) {
        w.setOnTouchListener { _, _ -> true }
    }

    // ---------- WebView setup ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun webView(): WebView {
        webView?.let { return it }
        val w = WebView(activity)
        w.setBackgroundColor(palette.background)
        w.settings.javaScriptEnabled = true
        w.settings.loadWithOverviewMode = true
        w.settings.useWideViewPort = true
        if (incognito) {
            w.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            w.settings.domStorageEnabled = false
            w.settings.databaseEnabled = false
            w.settings.saveFormData = false
            CookieManager.getInstance().setAcceptCookie(false)
            safeLog("incognito browser: cookies refused, storage/cache/form data off")
        } else {
            w.settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
        }
        w.webChromeClient = WebChromeClient()
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                navStarted++
                lastError = null
                currentUrl = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageFinished++
                currentUrl = url
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    lastError = "Page failed to load: ${error.description}"
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    lastError = "Page failed to load: HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}".trim()
                }
            }

            override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                lastError = "Page failed to load: SSL certificate error."
                handler.cancel()
            }
        }
        w.isFocusable = true
        w.isFocusableInTouchMode = true
        if (!takenOver) blockTouch(w)
        webView = w
        return w
    }

    private fun wipeIncognitoBrowser(w: WebView?) {
        if (w == null) return
        try {
            w.clearCache(true)
            w.clearHistory()
            w.clearFormData()
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.removeSessionCookies(null)
            cm.flush()
            WebStorage.getInstance().deleteAllData()
            safeLog("incognito wipe: cache, history, form data, cookies, WebStorage")
        } catch (e: Exception) {
        }
    }

    private fun safeLog(msg: String) {
        try {
            Log.i("FixerWeb", msg)
        } catch (e: Exception) {
        }
    }

    override fun closeBrowser() {
        if (destroyed) return
        destroyed = true
        turn?.complete(Unit)
        turn = null
        handler.removeCallbacksAndMessages(null)
        val w = webView
        detach()
        if (incognito) {
            wipeIncognitoBrowser(w)
        } else {
            flushCookies()
        }
        try {
            w?.destroy()
        } catch (e: Exception) {
        }
        webView = null
        if (isMainThread()) onClosed?.invoke() else handler.post { onClosed?.invoke() }
    }

    /** Quiet destroy for Activity teardown; does not change the chat list. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        turn?.complete(Unit)
        turn = null
        handler.removeCallbacksAndMessages(null)
        val w = webView
        detach()
        if (incognito) wipeIncognitoBrowser(w)
        try {
            w?.destroy()
        } catch (e: Exception) {
        }
        webView = null
    }

    // ---------- WebHost ----------

    override suspend fun loadHtml(displayUrl: String, html: String): PageInfo {
        if (destroyed) return PageInfo(displayUrl, "", "", "The browser is closed.")
        currentUrl = displayUrl
        val startFinished = pageFinished
        val startNav = navStarted
        lastError = null
        publish(url = displayUrl, action = "")
        val w = webView()
        if (!takenOver) blockTouch(w)
        w.loadDataWithBaseURL("https://rook.local/", html, "text/html", "utf-8", null)
        val ok = awaitLoad(startFinished, startNav, 20_000)
        if (!ok) {
            val err = lastError ?: "Timed out after 20 seconds waiting for the demo page to load."
            publish(url = displayUrl, action = "Rook could not open the demo page.")
            return PageInfo(displayUrl, "", "", err)
        }
        val info = collectBrief()
        currentUrl = displayUrl
        publish(url = displayUrl, action = "")
        return PageInfo(displayUrl, info.title, info.text, info.error)
    }

    override suspend fun load(url: String): PageInfo {
        val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        if (destroyed) return PageInfo(full, "", "", "The browser is closed.")
        currentUrl = full
        val startFinished = pageFinished
        val startNav = navStarted
        lastError = null
        publish(url = full, action = "")
        val w = webView()
        if (!takenOver) blockTouch(w)
        w.loadUrl(full)
        val ok = awaitLoad(startFinished, startNav, 45_000)
        if (!ok) {
            val err = lastError ?: "Timed out after 45 seconds waiting for the page to load."
            publish(url = currentUrl.ifBlank { full }, action = "Rook could not open the page.")
            return PageInfo(currentUrl.ifBlank { full }, "", "", err)
        }
        dismissCookiesOnce()
        var info = collectBrief()
        val waitUntil = System.currentTimeMillis() + 8000
        while (info.error == null && info.text.isBlank() && info.title == info.url && System.currentTimeMillis() < waitUntil) {
            delay(200)
            info = collectBrief()
        }
        val lateError = lastError
        if (lateError != null) {
            publish(url = info.url.ifBlank { full }, action = "Rook could not open the page.")
            return PageInfo(info.url.ifBlank { full }, info.title, info.text, lateError)
        }
        val lowText = info.text.lowercase()
        val lowTitle = info.title.lowercase()
        val badPage = when {
            lowTitle.contains("resource cannot be found") || info.text.contains("Server Error in '/' Application", ignoreCase = true) ->
                "Page failed to load: HTTP 404. The page was not found."
            lowText.contains("the requested url was rejected") ->
                "Page failed to load: the site rejected the request."
            else -> null
        }
        if (badPage != null) {
            publish(url = info.url, action = "Rook could not open the page.")
            return PageInfo(info.url, info.title, info.text, badPage)
        }
        publish(url = info.url, action = "")
        state = state.copy(title = info.title)
        return info
    }

    private suspend fun dismissCookiesOnce() {
        val before = try { eval("(function(){return (document.body?document.body.innerText:'').slice(0,600);})()", 4000).orEmpty() } catch (e: Exception) { "" }
        var hit = "none"
        for (attempt in 0 until 20) {
            hit = try { eval(WebJs.DISMISS_COOKIE_JS, 5000) ?: "none" } catch (e: Exception) { "none" }
            if (hit != "none") break
            delay(700)
        }
        if (hit != "none") delay(800)
        val after = try { eval("(function(){return (document.body?document.body.innerText:'').slice(0,600);})()", 4000).orEmpty() } catch (e: Exception) { "" }
        val had = Regex("cookie|consent|privacy|gdpr", RegexOption.IGNORE_CASE).containsMatchIn(before)
        val has = Regex("cookie|consent|privacy|gdpr", RegexOption.IGNORE_CASE).containsMatchIn(after)
        safeLog("COOKIE source=load/read dismiss=" + hit.replace("\n", " ") + " beforeHasBanner=" + had + " afterHasBanner=" + has + " url=" + currentUrl + " before=" + before.replace("\n", " ").take(260) + " after=" + after.replace("\n", " ").take(260))
    }

    private suspend fun collectBrief(): PageInfo {
        val raw = eval(CardWebJs.BRIEF_JS) ?: return PageInfo(currentUrl, "", "", "The page did not answer in time.")
        val parts = raw.split("@@@FIXER@@@", limit = 3)
        val title = parts.getOrNull(0)?.trim().orEmpty().ifBlank { currentUrl }
        val url = parts.getOrNull(1)?.trim().orEmpty().ifBlank { currentUrl }
        val text = parts.getOrNull(2)?.trim().orEmpty()
        currentUrl = url
        return PageInfo(url, title, compact(text, 1200), null)
    }

    override suspend fun readPage(): String {
        dismissCookiesOnce()
        val raw = eval(CardWebJs.READ_JS, 7000)
            ?: return "Error: the page did not answer in time."
        return try {
            val o = JSONObject(raw)
            val sb = StringBuilder()
            sb.append("URL: ").append(o.optString("url")).append("\n")
            sb.append("Title: ").append(o.optString("title")).append("\n")
            val fields = o.optJSONArray("fields")
            if (fields != null && fields.length() > 0) {
                sb.append("Form fields:\n")
                for (i in 0 until min(fields.length(), 30)) sb.append("- ").append(fields.optString(i)).append("\n")
            }
            val buttons = o.optJSONArray("buttons")
            if (buttons != null && buttons.length() > 0) {
                sb.append("Buttons:\n")
                for (i in 0 until min(buttons.length(), 20)) sb.append("- ").append(buttons.optString(i)).append("\n")
            }
            val links = o.optJSONArray("links")
            if (links != null && links.length() > 0) {
                sb.append("Links:\n")
                for (i in 0 until min(links.length(), 30)) sb.append("- ").append(links.optString(i)).append("\n")
            }
            val text = o.optString("text").trim()
            sb.append("Text:\n")
            sb.append(if (text.length > 1800) text.take(1800) + "\n...[cut]" else text).append("\n")
            compact(sb.toString(), 6000).trim()
        } catch (e: Exception) {
            "Error: could not read the page (${e.message ?: "bad page data"})."
        }
    }

    override suspend fun describe(): String = "Current screen:\n" + readPage()

    override suspend fun click(target: String): String {
        val step = "click"
        val w = webView ?: return failStep(step, target, "the browser is not open.")
        if (destroyed) return failStep(step, target, "the browser is closed.")
        var lastFail = ""
        var forcePostback = false
        for (attempt in 1..2) {
            val script = "(function(){" + CardWebJs.FIND_HELPERS + CardWebJs.HIGHLIGHT_JS +
                "var target=" + JSONObject.quote(target) + ";var accent=" + JSONObject.quote(accentHex) +
                ";var forcePostback=" + (if (forcePostback) "true" else "false") + ";" + CardWebJs.CLICK_BODY + "})()"
            val beforeFp = eval(CardWebJs.FINGERPRINT_JS, 2500) ?: ""
            val startFinished = pageFinished
            val startNav = navStarted
            val raw = eval(script, 8000)
            if (raw == null) {
                lastFail = "the page did not answer while clicking (it may have been loading)."
                if (attempt == 1) {
                    delay(450)
                    continue
                }
            } else {
                val o = try {
                    JSONObject(raw)
                } catch (e: Exception) {
                    null
                }
                if (o != null && o.optBoolean("ok", false)) {
                    val desc = o.optString("desc", target)
                    publish(action = BrowserRules.tapped(desc))
                    val change = awaitChange(startFinished, startNav, beforeFp, 35_000)
                    if (change == Change.NO_CHANGE && o.optBoolean("postback", false) && !forcePostback && attempt == 1) {
                        // Stale postback target or scripts not ready: retry once by calling __doPostBack directly.
                        forcePostback = true
                        delay(350)
                        continue
                    }
                    val info = collectBrief()
                    publish(url = info.url, action = BrowserRules.tapped(desc))
                    state = state.copy(title = info.title)
                    val bad = lastError
                    if (bad != null) return failStep(step, target, bad)
                    val details = readPage().take(5000)
                    return when (change) {
                        Change.NEW_PAGE -> "Clicked \"$desc\". Page loaded: ${info.url} (${info.title}).\n$details"
                        Change.DOM_CHANGED -> "Clicked \"$desc\". Page updated: ${info.url} (${info.title}).\n$details"
                        Change.NO_CHANGE -> "Clicked \"$desc\". Page stayed at ${info.url} (${info.title}).\n$details"
                    }
                } else {
                    val avail = o?.optString("available", "").orEmpty()
                    lastFail = if (avail.isNotBlank()) "No target matched \"$target\". Available: $avail" else "No target matched \"$target\"."
                    if (attempt == 1) {
                        delay(350)
                        continue
                    }
                }
            }
        }
        return failStep(step, target, lastFail)
    }

    override suspend fun typeInto(field: String, text: String): String {
        val step = "type_into"
        val w = webView ?: return failStep(step, field, "the browser is not open.")
        if (destroyed) return failStep(step, field, "the browser is closed.")
        val script = "(function(){" + CardWebJs.FIND_HELPERS + CardWebJs.HIGHLIGHT_JS +
            "var field=" + JSONObject.quote(field) + ";var value=" + JSONObject.quote(text) +
            ";var accent=" + JSONObject.quote(accentHex) + ";" + CardWebJs.TYPE_BODY + "})()"
        var lastFail = ""
        for (attempt in 1..2) {
            val beforeFp = eval(CardWebJs.FINGERPRINT_JS, 2500) ?: ""
            val startFinished = pageFinished
            val startNav = navStarted
            val raw = eval(script, 8000)
            if (raw == null) {
                lastFail = "the page did not answer while typing (it may have been loading)."
                if (attempt == 1) {
                    delay(400)
                    continue
                }
            } else {
                val o = try {
                    JSONObject(raw)
                } catch (e: Exception) {
                    null
                }
                if (o != null && o.optBoolean("ok", false)) {
                    val desc = o.optString("desc", field)
                    val got = o.optString("value", "")
                    if (got != text && attempt == 1) {
                        // Stale element: the old node did not keep the value. Find it by label again once.
                        lastFail = "the field did not keep the typed text."
                        delay(350)
                        continue
                    }
                    publish(action = BrowserRules.typed(desc))
                    val isSelect = desc.contains("type=select")
                    var change = Change.NO_CHANGE
                    if (isSelect) {
                        // A drop-down can post back as soon as its value changes; wait for the page like a click.
                        change = awaitChange(startFinished, startNav, beforeFp, 35_000)
                    }
                    val info = collectBrief()
                    publish(url = info.url, action = BrowserRules.typed(desc))
                    state = state.copy(title = info.title)
                    if (isSelect && change != Change.NO_CHANGE) {
                        val details = readPage().take(5000)
                        return "Typed into $desc. Page updated: ${info.url} (${info.title}).\n$details"
                    }
                    return "Typed into $desc. Page: ${info.url} (${info.title})."
                } else {
                    val avail = o?.optString("available", "").orEmpty()
                    lastFail = if (avail.isNotBlank()) "No field matched \"$field\". Fields on the page: $avail" else "No field matched \"$field\"."
                    if (attempt == 1) {
                        delay(350)
                        continue
                    }
                }
            }
        }
        return failStep(step, field, lastFail)
    }

    override suspend fun scroll(direction: String): String {
        val dir = direction.trim().lowercase().ifBlank { "down" }
        val raw = eval(scrollScript(dir))
            ?: return failStep("scroll", dir, "the page did not answer in time.")
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return failStep("scroll", dir, "the page did not answer with a scroll position.")
        }
        return "Scrolled $dir. Page position ${o.optInt("y")} of ${max(0, o.optInt("h") - o.optInt("vh"))} px."
    }

    override suspend fun waitFor(ms: Long?, text: String?): String {
        if (text != null) {
            val deadline = System.currentTimeMillis() + 10_000
            val script = "(function(){var b=document.body?document.body.innerText:'';return b.indexOf(" + JSONObject.quote(text) + ")>=0;})()"
            while (System.currentTimeMillis() < deadline) {
                val hit = eval(script, 4000)?.trim() == "true"
                if (hit) return "Found text \"$text\" on the page."
                delay(400)
            }
            return "Error: step wait_for failed for \"$text\". Text did not appear within 10 seconds."
        }
        val wait = (ms ?: 1000L).coerceIn(0L, 10_000L)
        delay(wait)
        val info = collectBrief()
        return "Waited $wait ms. Page: ${info.url} (${info.title})."
    }

    override suspend fun uploadFile(field: String, file: File): String {
        if (!file.isFile) return "Error: the file \"${file.name}\" does not exist. Use write_file or list_files first."
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            return "Error: could not read ${file.name}: ${e.message ?: "unknown error"}"
        }
        if (bytes.size > 3 * 1024 * 1024) return "Error: ${file.name} is too big to upload (${bytes.size} bytes). Keep uploads under 3 MB."
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val mime = when (file.extension.lowercase()) {
            "txt", "md", "csv", "log", "json" -> "text/plain"
            "html", "htm" -> "text/html"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
        val raw = eval(
            "(function(){" + CardWebJs.FIND_HELPERS +
                "var field=" + JSONObject.quote(field) + ";" +
                "var b64=" + JSONObject.quote(b64) + ";" +
                "var fname=" + JSONObject.quote(file.name) + ";" +
                "var mime=" + JSONObject.quote(mime) + ";" +
                CardWebJs.UPLOAD_BODY + "})()"
        ) ?: return failStep("upload_file", field, "the page did not answer in time.")
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return failStep("upload_file", field, "could not set the file input on this page.")
        }
        if (!o.optBoolean("ok", false)) {
            val avail = o.optString("available", "")
            return failStep("upload_file", field, if (avail.isNotBlank()) avail else "could not set the file input.")
        }
        val desc = o.optString("desc", "file input")
        val set = o.optString("set", file.name)
        safeLog("upload_file: set $set (${bytes.size} bytes) on $desc")
        return "Set $set (${bytes.size} bytes) on $desc. Now click the submit button to send the form."
    }

    override suspend fun goBack(): String {
        val w = webView ?: return failStep("go_back", "back", "the browser is not open.")
        if (!w.canGoBack()) return failStep("go_back", "back", "there is no earlier page in the browser history.")
        val startFinished = pageFinished
        val startNav = navStarted
        val beforeFp = eval(CardWebJs.FINGERPRINT_JS, 2500) ?: ""
        w.goBack()
        awaitChange(startFinished, startNav, beforeFp, 35_000)
        val info = collectBrief()
        publish(url = info.url, action = "Rook went back.")
        state = state.copy(title = info.title)
        return "Went back. Page: ${info.url} (${info.title})."
    }

    // ---------- waiting and errors ----------

    private suspend fun awaitLoad(startFinished: Int, startNav: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawNav = navStarted > startNav
        while (System.currentTimeMillis() < deadline) {
            if (lastError != null) return false
            if (pageFinished > startFinished) {
                val seen = pageFinished
                delay(450)
                if (pageFinished == seen) return true
            } else {
                if (navStarted > startNav) sawNav = true
                delay(120)
            }
        }
        return false
    }

    /**
     * After a click: waits for a full page load or an ASP.NET UpdatePanel / postback DOM change.
     * Returns NO_CHANGE when nothing moved after a short wait.
     */
    private suspend fun awaitChange(startFinished: Int, startNav: Int, beforeFp: String, timeoutMs: Long): Change {
        val start = System.currentTimeMillis()
        val deadline = start + timeoutMs
        var loading = false
        var lastFp = beforeFp
        var stable = 0
        while (System.currentTimeMillis() < deadline) {
            if (lastError != null) return Change.NO_CHANGE
            if (pageFinished > startFinished) {
                val seen = pageFinished
                val urlAtFinish = currentUrl
                delay(450)
                if (pageFinished == seen) {
                    // Some ASP.NET pages land on a short blank wait/redirect page (for example a bot-check
                    // page that runs script, sets a cookie and reloads). Wait for the URL to change, for a
                    // new page to finish, or for real content to stay put before reporting the new page.
                    var meaningfulSince = 0L
                    while (System.currentTimeMillis() < deadline && pageFinished == seen && currentUrl == urlAtFinish) {
                        val brief = eval(CardWebJs.BRIEF_JS, 1200)
                        var hasContent = false
                        if (brief != null) {
                            val parts = brief.split("@@@FIXER@@@", limit = 3)
                            val tt = parts.getOrNull(0)?.trim().orEmpty()
                            val tx = parts.getOrNull(2)?.trim().orEmpty()
                            hasContent = tt.isNotEmpty() || tx.isNotEmpty()
                        }
                        val now = System.currentTimeMillis()
                        if (hasContent) {
                            if (meaningfulSince == 0L) meaningfulSince = now
                            if (now - meaningfulSince >= 1500) break
                        } else {
                            meaningfulSince = 0L
                        }
                        delay(250)
                    }
                    if (pageFinished == seen && currentUrl == urlAtFinish) return Change.NEW_PAGE
                    continue
                }
            }
            if (navStarted > startNav) loading = true
            if (!loading && beforeFp.isNotEmpty()) {
                val fp = eval(CardWebJs.FINGERPRINT_JS, 1200)
                if (fp != null && fp.isNotEmpty() && fp != beforeFp) {
                    if (fp == lastFp) {
                        stable++
                        if (stable >= 2) return Change.DOM_CHANGED
                    } else {
                        lastFp = fp
                        stable = 0
                    }
                } else {
                    lastFp = beforeFp
                    stable = 0
                }
            }
            if (!loading && beforeFp.isNotEmpty() && System.currentTimeMillis() - start > 12000 && stable == 0) {
                return Change.NO_CHANGE
            }
            delay(160)
        }
        return if (pageFinished > startFinished) Change.NEW_PAGE else Change.NO_CHANGE
    }

    private suspend fun failStep(step: String, target: String, detail: String): String {
        val info = try {
            collectBrief()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PageInfo(currentUrl, "", "", null)
        }
        val page = try {
            readPage()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val saw = listOf(detail, info.text).filter { it.isNotBlank() }.joinToString(" ")
        val base = BrowserRules.failedStep(step, target, info.url.ifBlank { currentUrl }, info.title, saw)
        return if (page.isNotBlank() && !page.startsWith("Error:")) {
            base + "\nPage details: " + page.replace(Regex("\\s+"), " ").take(420)
        } else base
    }

    // ---------- JS bridge ----------

    private suspend fun eval(script: String, timeoutMs: Long = 8000): String? {
        val w = webView ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<String?> { cont ->
                try {
                    w.evaluateJavascript(script) { raw ->
                        val value = try {
                            if (raw == null) "" else {
                                val parsed = JSONTokener(raw).nextValue()
                                when (parsed) {
                                    is String -> parsed
                                    null -> ""
                                    else -> raw
                                }
                            }
                        } catch (e: Exception) {
                            raw ?: ""
                        }
                        if (cont.isActive) cont.resume(value)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun compact(s: String, max: Int): String {
        val cleaned = s.replace(Regex("[ \\t]+\\n"), "\\n").replace(Regex("\\n{3,}"), "\\n\\n").trim()
        return if (cleaned.length > max) cleaned.take(max) + "\n...[cut]" else cleaned
    }
}

private fun scrollScript(direction: String): String {
    val dir = when (direction.trim().lowercase()) {
        "up", "top", "bottom" -> direction.trim().lowercase()
        else -> "down"
    }
    return "(function(){" + CardWebJs.SCROLL_BODY.replace("var dir=D;", "var dir=" + JSONObject.quote(dir) + ";") + "})()"
}

/** JavaScript for the in-chat browser. Plain ES5, self-contained. */
private object CardWebJs {
    val FIND_HELPERS = """
function vis(e){ if(!e) return false; var r=e.getBoundingClientRect(); var s=window.getComputedStyle(e); return r.width>0 && r.height>0 && s.visibility!=='hidden' && s.display!=='none'; }
function clean(s){ return (s||'').replace(/\s+/g,' ').trim(); }
function norm(s){ return clean(s).toLowerCase().replace(/[:*]+$/,'').replace(/\s+/g,' '); }
function nearbyLabel(f){
  var e=f;
  for(var d=0; d<4 && e; d++){
    var p=e.previousElementSibling; var guard=0;
    while(p && guard<3){
      if(!p.querySelector || !p.querySelector('input,select,textarea,button,a')){
        var t=clean(p.innerText||p.textContent||'');
        if(t && t.length<=60 && !/^[\s:*-]*$/.test(t)) return t;
      }
      p=p.previousElementSibling; guard++;
    }
    var n=e.nextElementSibling; guard=0;
    while(n && guard<2){
      if(!n.querySelector || !n.querySelector('input,select,textarea,button,a')){
        var t2=clean(n.innerText||n.textContent||'');
        if(t2 && t2.length<=60 && !/^[\s:*-]*$/.test(t2)) return t2;
      }
      n=n.nextElementSibling; guard++;
    }
    e=e.parentElement;
  }
  return '';
}
function labelOf(f){
  var lab=''; var id=f.id||'';
  if(id){ try{ var l=document.querySelector('label[for="'+id.replace(/"/g,'\\"')+'"]'); if(l) lab=clean(l.innerText); }catch(e){} }
  if(!lab && f.closest){ try{ var p=f.closest('label'); if(p) lab=clean(p.innerText); }catch(e){} }
  if(!lab) lab=clean(f.getAttribute('aria-label')||'');
  if(!lab) lab=clean(f.getAttribute('placeholder')||'');
  if(!lab) lab=clean(f.getAttribute('title')||'');
  if(!lab) lab=nearbyLabel(f);
  return lab;
}
function nameWords(f){
  var raw=(f.id||'')+' '+(f.getAttribute('name')||'');
  var cut=raw.lastIndexOf(String.fromCharCode(36));
  if(cut>=0) raw=raw.substring(cut+1);
  raw=raw.replace(/^(txt|tb|ddl|rb|chk|btn|ctl|input|field)/i,'');
  return norm(raw.replace(/([a-z])([A-Z])/g,'${'$'}1 ${'$'}2').replace(/_/g,' '));
}
function fieldDesc(f){
  var parts=[]; var lab=labelOf(f); var nm=f.getAttribute('name')||''; var id=f.id||''; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase();
  if(lab) parts.push('label="'+lab.slice(0,60)+'"');
  if(nm) parts.push('name="'+nm+'"');
  if(id) parts.push('id="'+id+'"');
  parts.push('type='+ty);
  if(ty==='radio'||ty==='checkbox') parts.push('checked='+(f.checked?'yes':'no'));
  if(f.value && ty!=='radio' && ty!=='checkbox') parts.push('value="'+String(f.value).slice(0,40)+'"');
  return parts.join(' ');
}
""".trimIndent()

    val HIGHLIGHT_JS = """
function flash(e, text, accent){
  try{
    if(!e) return;
    var old=document.getElementById('__rook_hl'); if(old && old.parentNode) old.parentNode.removeChild(old);
    var old2=document.getElementById('__rook_hl_tag'); if(old2 && old2.parentNode) old2.parentNode.removeChild(old2);
    try{ e.scrollIntoView({block:'center'}); }catch(err){}
    var r=e.getBoundingClientRect();
    var d=document.createElement('div'); d.id='__rook_hl';
    d.style.cssText='position:fixed;z-index:2147483647;pointer-events:none;left:'+Math.max(0,r.left-4)+'px;top:'+Math.max(0,r.top-4)+'px;width:'+Math.max(16,r.width+8)+'px;height:'+Math.max(16,r.height+8)+'px;border:3px solid '+accent+';border-radius:8px;background:rgba(255,255,255,0.12);box-shadow:0 0 0 4px rgba(0,0,0,0.25);';
    var tag=document.createElement('div'); tag.id='__rook_hl_tag';
    tag.style.cssText='position:fixed;z-index:2147483647;pointer-events:none;left:8px;top:8px;max-width:90%;padding:4px 8px;border-radius:8px;background:'+accent+';color:#fff;font:600 12px sans-serif;';
    tag.textContent=text;
    document.documentElement.appendChild(d); document.documentElement.appendChild(tag);
    setTimeout(function(){ if(d.parentNode)d.parentNode.removeChild(d); if(tag.parentNode)tag.parentNode.removeChild(tag); }, 2400);
  }catch(err){}
}
""".trimIndent()

    const val FINGERPRINT_JS = "(function(){var b=document.body?document.body.innerText:'';var h=0;for(var i=0;i<b.length;i++){h=((h<<5)-h+b.charCodeAt(i))|0;}var fs=document.querySelectorAll('input,select,textarea').length;return (location.href||'')+'|'+(document.title||'')+'|'+fs+'|'+b.length+'|'+h;})()"

    const val BRIEF_JS = "(function(){var t=document.title||'';var u=location.href||'';var b=document.body?document.body.innerText:'';return t+'@@@FIXER@@@'+u+'@@@FIXER@@@'+b;})()"

    val READ_JS = "(function(){\n" + FIND_HELPERS + """
var text=(document.body?document.body.innerText:'').trim();
var links=[]; var as=document.querySelectorAll('a[href],a[onclick]');
for(var i=0;i<as.length && links.length<30;i++){
  var a=as[i]; if(!vis(a)) continue;
  var t=clean(a.innerText||a.getAttribute('aria-label')||a.title||'');
  var h=a.getAttribute('href')||'';
  if(h.indexOf('javascript:')===0){
    if(h.indexOf('__doPostBack')>=0 || a.onclick || a.getAttribute('onclick')) h='postback'; else continue;
  }
  if(!t && !h) continue;
  links.push((t?t.slice(0,60):(h?h.slice(0,50):'link'))+' -> '+h.slice(0,120));
}
var fields=[]; var fs=document.querySelectorAll('input,textarea,select');
for(var j=0;j<fs.length && fields.length<30;j++){
  var f=fs[j]; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase();
  if(ty==='hidden'||ty==='submit'||ty==='button'||ty==='image') continue;
  if((ty==='radio'||ty==='checkbox') ? false : !vis(f)) continue;
  fields.push(fieldDesc(f));
}
var btns=[]; var bs=document.querySelectorAll('button,input[type=submit],input[type=button],input[type=image],[role=button]');
for(var k=0;k<bs.length && btns.length<20;k++){
  var b=bs[k]; if(vis(b)===false) continue;
  var bt=clean(b.innerText||b.value||b.getAttribute('aria-label')||'');
  if(!bt) continue;
  var id=b.id?' (id='+b.id+')':''; var nm=b.getAttribute('name')?' (name='+b.getAttribute('name')+')':'';
  btns.push(bt.slice(0,50)+id+nm);
}
return JSON.stringify({url:location.href||'',title:document.title||'',text:text,links:links,fields:fields,buttons:btns});
})()
""".trimIndent()

    val CLICK_BODY = """
var cands=[];
function add(e){ if(e) cands.push(e); }
var sel='a,button,input[type=submit],input[type=button],input[type=image],input[type=radio],input[type=checkbox],select,[role=button],[role=tab],summary';
var els=document.querySelectorAll(sel);
for(var i=0;i<els.length;i++){
  var el=els[i]; var ty=(el.getAttribute('type')||'').toLowerCase();
  if(ty==='radio'||ty==='checkbox'){ if(!el.disabled) add(el); }
  else if(vis(el)) add(el);
}
function info(e){
  var t=clean(e.innerText||e.value||e.getAttribute('aria-label')||e.title||'');
  if(!t) t=clean(labelOf(e));
  if(!t) t=clean(e.getAttribute('name')||e.id||e.tagName.toLowerCase());
  return t.slice(0,80);
}
var rawTarget=clean(target);
var low=rawTarget.toLowerCase();
var lowId=low.replace(/^#/,'').replace(/^\./,'');
var pick=null;
for(var pass=0; pass<6 && !pick; pass++){
  for(var j=0;j<cands.length;j++){
    var e=cands[j]; var t=info(e).toLowerCase(); var id=(e.id||'').toLowerCase();
    var nm=(e.getAttribute('name')||'').toLowerCase(); var lab=norm(labelOf(e)); var nNorm=norm(rawTarget);
    if(pass===0 && (t===low || t===lowId || id===lowId || id===low || nm===low || nm===lowId)){ pick=e; break; }
    if(pass===1 && (lab===nNorm || lab===low)){ pick=e; break; }
    if(pass===2 && rawTarget.length>1 && (t.indexOf(low)>=0 || lab.indexOf(low)>=0)){ pick=e; break; }
    if(pass===3 && lowId.length>1 && (id.indexOf(lowId)>=0 || nm.indexOf(lowId)>=0)){ pick=e; break; }
    if(pass===4 && (e.getAttribute('value')||'').toLowerCase()===low){ pick=e; break; }
    if(pass===5 && rawTarget.length>2 && t.indexOf(lowId)>=0){ pick=e; break; }
  }
}
if(!pick){
  var av=[]; for(var j=0;j<cands.length && av.length<12;j++){ var s=info(cands[j]); if(s) av.push(s); }
  return JSON.stringify({ok:false,available:av.join(' | ')});
}
var desc=info(pick);
var onAttr=(pick.getAttribute('onclick')||'')+' '+(pick.getAttribute('href')||'');
var hasPostback=onAttr.indexOf('__doPostBack')>=0;
try{ pick.scrollIntoView({block:'center'}); }catch(err){}
try{ flash(pick, 'Rook tapped: '+desc.slice(0,42), accent); }catch(err){}
try{ pick.focus(); }catch(err){}
if(forcePostback && hasPostback){
  var onClean=onAttr.split(String.fromCharCode(92)).join('');
  var pm=onClean.match(/__doPostBack\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]*)['"]\s*\)/);
  try{
    if(pm && typeof window.__doPostBack==='function'){
      var pty=(pick.getAttribute('type')||'').toLowerCase();
      if(pty==='radio'||pty==='checkbox'){ pick.checked=true; }
      window.__doPostBack(pm[1], pm[2]);
      return JSON.stringify({ok:true,desc:desc,postback:true,forced:true});
    }
  }catch(err){}
}
try{ pick.click(); }catch(err){ return JSON.stringify({ok:false,available:'click failed: '+err}); }
try{
  var pty=(pick.getAttribute('type')||'').toLowerCase();
  if((pty==='radio'||pty==='checkbox') && !pick.checked){
    pick.checked=true;
    if(typeof pick.onclick==='function'){ pick.onclick(); }
    else { pick.dispatchEvent(new Event('change',{bubbles:true})); }
  }
}catch(err){}
return JSON.stringify({ok:true,desc:desc,postback:hasPostback});
""".trimIndent()

    val TYPE_BODY = """
var all=document.querySelectorAll('input,textarea,select');
var cands=[];
for(var i=0;i<all.length;i++){
  var f=all[i]; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase();
  if(ty==='hidden'||ty==='submit'||ty==='button'||ty==='image'||ty==='checkbox'||ty==='radio'||ty==='file') continue;
  if(f.disabled||f.readOnly) continue;
  if(!vis(f)) continue;
  cands.push(f);
}
var nRaw=norm(field);
var low=clean(field).toLowerCase();
var lowId=low.replace(/^#/,'');
var pick=null;
for(var pass=0; pass<5 && !pick; pass++){
  for(var j=0;j<cands.length;j++){
    var f=cands[j];
    var lab=norm(labelOf(f)); var nm=norm(f.getAttribute('name')||''); var id=(f.id||'').toLowerCase();
    var ph=norm(f.getAttribute('placeholder')||''); var nw=nameWords(f);
    if(pass===0 && (lab===nRaw || nm===nRaw || id===lowId || id===low)){ pick=f; break; }
    if(pass===1 && ph===nRaw){ pick=f; break; }
    if(pass===2 && nw && nRaw && (nw===nRaw || nw.indexOf(nRaw)>=0)){ pick=f; break; }
    if(pass===3 && nRaw.length>1 && (lab.indexOf(nRaw)>=0 || nm.indexOf(nRaw)>=0 || id.indexOf(lowId)>=0 || ph.indexOf(nRaw)>=0)){ pick=f; break; }
    if(pass===4 && lab.length>2 && nRaw.indexOf(lab)>=0){ pick=f; break; }
  }
}
if(!pick){
  var av=[]; for(var j=0;j<cands.length && av.length<12;j++){ av.push(fieldDesc(cands[j])); }
  return JSON.stringify({ok:false,available:av.join(' | ')});
}
var desc=fieldDesc(pick);
try{ pick.scrollIntoView({block:'center'}); }catch(err){}
try{ flash(pick, 'Rook typed into: '+desc.slice(0,34)+' = '+String(value).slice(0,22), accent); }catch(err){}
try{ pick.focus(); }catch(err){}
if(pick.tagName.toLowerCase()==='select'){
  var want=clean(value).toLowerCase();
  var chosen=-1;
  for(var oi=0; oi<pick.options.length; oi++){
    var op=pick.options[oi];
    var ov=clean(op.value).toLowerCase(); var ot=clean(op.text).toLowerCase();
    if(ov===want || ot===want){ chosen=oi; break; }
  }
  if(chosen<0){
    for(var oj=0; oj<pick.options.length; oj++){
      var op2=pick.options[oj]; var ot2=clean(op2.text).toLowerCase();
      if(ot2.indexOf(want)>=0 || clean(op2.value).toLowerCase().indexOf(want)>=0){ chosen=oj; break; }
    }
  }
  if(chosen<0){
    var opts=[]; for(var ok=0; ok<pick.options.length && opts.length<12; ok++){ opts.push(clean(pick.options[ok].text)); }
    return JSON.stringify({ok:false,available:'No option matched "'+value+'" in '+desc+'. Options: '+opts.join(' | ')});
  }
  try{
    pick.selectedIndex=chosen;
    pick.dispatchEvent(new Event('input',{bubbles:true}));
    pick.dispatchEvent(new Event('change',{bubbles:true}));
    try{ pick.blur(); }catch(err){}
  }catch(err){ return JSON.stringify({ok:false,available:'selecting failed: '+err}); }
  return JSON.stringify({ok:true,desc:desc,value:value});
}
try{
  var isArea = pick.tagName.toLowerCase()==='textarea';
  var proto = isArea ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  var d = Object.getOwnPropertyDescriptor(proto,'value');
  if(d && d.set) d.set.call(pick, value); else pick.value=value;
  pick.dispatchEvent(new Event('input',{bubbles:true}));
  pick.dispatchEvent(new Event('change',{bubbles:true}));
  try{ pick.blur(); }catch(err){}
}catch(err){ return JSON.stringify({ok:false,available:'typing failed: '+err}); }
return JSON.stringify({ok:true,desc:desc,value:String(pick.value)});
""".trimIndent()

    val UPLOAD_BODY = """
var all=document.querySelectorAll('input[type=file]');
if(all.length===0) return JSON.stringify({ok:false,available:'no file input on the page'});
var low=clean(field).toLowerCase();
var pick=null;
for(var pass=0; pass<2 && !pick; pass++){
  for(var i=0;i<all.length;i++){
    var f=all[i]; var lab=labelOf(f).toLowerCase(); var nm=(f.getAttribute('name')||'').toLowerCase(); var id=(f.id||'').toLowerCase();
    if(pass===0 && low!=='' && (lab===low || nm===low || id===low)){ pick=f; break; }
    if(pass===1){
      var hit = (low==='' || lab.indexOf(low)>=0 || nm.indexOf(low)>=0 || id.indexOf(low)>=0);
      if(hit && (all.length===1 || low!=='' || i===0)){ pick=f; break; }
    }
  }
}
if(!pick){
  var av=[];
  for(var i=0;i<all.length;i++){ av.push(fieldDesc(all[i])); }
  return JSON.stringify({ok:false,available:'File inputs: '+av.join(' | ')});
}
var desc=fieldDesc(pick);
try{
  var bin=atob(b64);
  var len=bin.length;
  var arr=new Uint8Array(len);
  for(var i=0;i<len;i++){ arr[i]=bin.charCodeAt(i); }
  var f=new File([arr], fname, {type:mime});
  var dt=new DataTransfer();
  dt.items.add(f);
  pick.files=dt.files;
  pick.dispatchEvent(new Event('input',{bubbles:true}));
  pick.dispatchEvent(new Event('change',{bubbles:true}));
  var got=(pick.files && pick.files.length) ? pick.files[0].name : '';
  if(!got) return JSON.stringify({ok:false,available:'the page did not accept the file'});
  return JSON.stringify({ok:true,desc:desc,set:got});
}catch(err){
  return JSON.stringify({ok:false,available:'could not set the file: '+err});
}
""".trimIndent()

    val SCROLL_BODY = """
var dir=D;
var vh=window.innerHeight||600;
if(dir==='up') window.scrollBy(0,-Math.round(vh*0.8));
else if(dir==='top') window.scrollTo(0,0);
else if(dir==='bottom') window.scrollTo(0,document.body.scrollHeight||0);
else window.scrollBy(0,Math.round(vh*0.8));
var h=Math.max(document.body?document.body.scrollHeight:0, document.documentElement?document.documentElement.scrollHeight:0);
return JSON.stringify({y:Math.round(window.scrollY||0),h:h,vh:vh});
"""
}

/** Text helpers used by the chat adapter and tests without Android. */
object BrowserText {
    fun statusLine(url: String, takenOver: Boolean): String = BrowserRules.status(url, takenOver)
}
