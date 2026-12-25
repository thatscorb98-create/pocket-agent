package com.corbin.pocketagent

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * The in-app browser with web hands. BrowserActivity is the one WebView the agent drives
 * (open_url, read_page, click, type_into, scroll, wait_for, go_back, describe_screen).
 * Cookies live in the app's own WebView store so a sign-in can persist in Normal mode;
 * in Abliterated (incognito) mode cookies, storage and cache are wiped when the session ends.
 */
class BrowserActivity : AppCompatActivity(), WebHost {
    private lateinit var webView: WebView
    private lateinit var urlText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var incognito = false
    private var pageFinished = 0
    private var navStarted = 0
    private var lastError: String? = null
    private var currentUrl = ""
    private var uploadUri: Uri? = null
    private var uploadAccepted = false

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
        val done = findViewById<ImageButton>(R.id.doneButton)
        Ui.iconButton(done, p, resources.displayMetrics.density)
        done.setOnClickListener { finish() }

        val initial = intent.getStringExtra("url")?.trim().orEmpty()
        val startUrl = if (initial.startsWith("http://") || initial.startsWith("https://")) initial else "https://$initial"
        urlText.text = startUrl
        currentUrl = startUrl

        webView.setBackgroundColor(p.background)
        webView.settings.javaScriptEnabled = true
        if (incognito) {
            // Best effort incognito browser: no cache, no cookies, no DOM storage, no saved form data.
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webView.settings.domStorageEnabled = false
            webView.settings.databaseEnabled = false
            webView.settings.saveFormData = false
            CookieManager.getInstance().setAcceptCookie(false)
            safeLog("incognito browser: cookies refused, storage/cache/form data off")
        } else {
            webView.settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
        }
        webView.settings.loadWithOverviewMode = true
        webView.settings.useWideViewPort = true

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                val cb = filePathCallback ?: return false
                val uri = uploadUri
                if (uri == null) {
                    cb.onReceiveValue(null)
                    return true
                }
                uploadAccepted = true
                cb.onReceiveValue(arrayOf(uri))
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                navStarted++
                lastError = null
                currentUrl = url
                urlText.text = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageFinished++
                currentUrl = url
                urlText.text = url
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    lastError = "Page failed to load: ${error.description}"
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        BrowserBridge.host = this
        lifecycleScope.launch {
            val info = load(startUrl)
            BrowserBridge.deliverInitial(info)
        }
    }

    override fun onPause() {
        super.onPause()
        if (!incognito) {
            try {
                CookieManager.getInstance().flush()
            } catch (e: Exception) {
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (incognito) wipeIncognitoBrowser()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        BrowserBridge.hostGone(this)
        if (incognito) wipeIncognitoBrowser()
        try {
            webView.destroy()
        } catch (e: Exception) {
        }
        super.onDestroy()
    }

    /** Clears everything the incognito web session kept in the WebView. */
    private fun wipeIncognitoBrowser() {
        try {
            webView.clearCache(true)
            webView.clearHistory()
            webView.clearFormData()
            val cm = CookieManager.getInstance()
            val before = cm.getCookie("https://httpbin.org")
            cm.removeAllCookies {
                try {
                    val after = CookieManager.getInstance().getCookie("https://httpbin.org")
                    safeLog("incognito wipe: httpbin cookie after=${after ?: "null"}")
                } catch (e: Exception) {
                }
            }
            cm.removeSessionCookies(null)
            cm.flush()
            WebStorage.getInstance().deleteAllData()
            safeLog("incognito wipe: cache, history, form data, cookies, WebStorage (httpbin cookie before=${before ?: "null"})")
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
        if (!isFinishing) finish()
    }

    // ---------- WebHost: every method runs on the main thread and has its own timeout ----------

    override suspend fun load(url: String): PageInfo {
        val startFinished = pageFinished
        val startNav = navStarted
        lastError = null
        urlText.text = url
        webView.loadUrl(url)
        val ok = awaitLoad(startFinished, startNav, 20_000)
        if (!ok) {
            val err = lastError ?: "Timed out after 20 seconds waiting for the page to load."
            return PageInfo(currentUrl.ifBlank { url }, "", "", err)
        }
        dismissCookiesOnce()
        return collectBrief()
    }

    private suspend fun collectBrief(): PageInfo {
        val raw = eval(WebJs.BRIEF_JS) ?: return PageInfo(currentUrl, "", "", "The page did not answer in time.")
        val parts = raw.split("@@@FIXER@@@", limit = 3)
        val title = parts.getOrNull(0)?.trim().orEmpty().ifBlank { currentUrl }
        val url = parts.getOrNull(1)?.trim().orEmpty().ifBlank { currentUrl }
        val text = parts.getOrNull(2)?.trim().orEmpty()
        currentUrl = url
        urlText.text = url
        return PageInfo(url, title, compact(text, 1200), null)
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

    override suspend fun readPage(): String {
        dismissCookiesOnce()
        val raw = eval(WebJs.READ_JS)
            ?: return "Error: the page did not answer in time."
        return try {
            val o = JSONObject(raw)
            val sb = StringBuilder()
            sb.append("URL: ").append(o.optString("url")).append("\n")
            sb.append("Title: ").append(o.optString("title")).append("\n")
            val text = o.optString("text").trim()
            sb.append("Text:\n")
            sb.append(if (text.length > 3200) text.take(3200) + "\n...[cut]" else text).append("\n")
            val links = o.optJSONArray("links")
            if (links != null && links.length() > 0) {
                sb.append("Links:\n")
                for (i in 0 until min(links.length(), 25)) sb.append("- ").append(links.optString(i)).append("\n")
            }
            val fields = o.optJSONArray("fields")
            if (fields != null && fields.length() > 0) {
                sb.append("Form fields:\n")
                for (i in 0 until min(fields.length(), 25)) sb.append("- ").append(fields.optString(i)).append("\n")
            }
            val buttons = o.optJSONArray("buttons")
            if (buttons != null && buttons.length() > 0) {
                sb.append("Buttons:\n")
                for (i in 0 until min(buttons.length(), 15)) sb.append("- ").append(buttons.optString(i)).append("\n")
            }
            compact(sb.toString(), 5000).trim()
        } catch (e: Exception) {
            "Error: could not read the page (${e.message ?: "bad page data"})."
        }
    }

    override suspend fun describe(): String {
        return "Current screen:\n" + readPage()
    }

    override suspend fun click(target: String): String {
        val raw = eval("(function(){" + WebJs.FIND_HELPERS + "var target=" + JSONObject.quote(target) + ";" + WebJs.CLICK_BODY + "})()")
            ?: return "Error: the page did not answer in time."
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return "Error: could not click \"$target\"."
        }
        if (!o.optBoolean("ok", false)) {
            val avail = o.optString("available", "")
            return "Error: no link or button matches \"$target\"." + if (avail.isNotBlank()) " Available: $avail" else ""
        }
        val desc = o.optString("desc", target)
        val startFinished = pageFinished
        val startNav = navStarted
        val navigated = awaitMaybeLoad(startFinished, startNav, 8_000)
        return if (navigated) {
            val info = collectBrief()
            "Clicked \"$desc\". Page loaded: ${info.url} (${info.title}). Call read_page to see the new page."
        } else {
            val check = eval("(function(){return (document.location.href||'')+'@@@FIXER@@@'+(document.title||'');})()")
            val cur = check?.split("@@@FIXER@@@")?.firstOrNull() ?: currentUrl
            "Clicked \"$desc\". Page is still $cur."
        }
    }

    override suspend fun typeInto(field: String, text: String): String {
        val raw = eval(
            "(function(){" + WebJs.FIND_HELPERS + "var field=" + JSONObject.quote(field) + ";" +
                "var value=" + JSONObject.quote(text) + ";" + WebJs.TYPE_BODY + "})()"
        ) ?: return "Error: the page did not answer in time."
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return "Error: could not type into \"$field\"."
        }
        if (!o.optBoolean("ok", false)) {
            val avail = o.optString("available", "")
            return "Error: no input or textarea matches \"$field\"." + if (avail.isNotBlank()) " Fields on the page: $avail" else ""
        }
        return "Typed into ${o.optString("desc", field)}."
    }

    override suspend fun scroll(direction: String): String {
        val dir = direction.trim().lowercase().ifBlank { "down" }
        val raw = eval(scrollScript(dir))
            ?: return "Error: the page did not answer in time."
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return "Error: could not scroll the page."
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
            return "Error: text \"$text\" did not appear within 10 seconds."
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
            "(function(){" + WebJs.FIND_HELPERS +
                "var field=" + JSONObject.quote(field) + ";" +
                "var b64=" + JSONObject.quote(b64) + ";" +
                "var fname=" + JSONObject.quote(file.name) + ";" +
                "var mime=" + JSONObject.quote(mime) + ";" +
                WebJs.UPLOAD_BODY + "})()"
        ) ?: return "Error: the page did not answer in time."
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return "Error: could not set the file input on this page."
        }
        if (!o.optBoolean("ok", false)) {
            val avail = o.optString("available", "")
            return "Error: could not set the file input." + if (avail.isNotBlank()) " $avail" else ""
        }
        val desc = o.optString("desc", "file input")
        val set = o.optString("set", file.name)
        safeLog("upload_file: set $set (${bytes.size} bytes) on $desc")
        return "Set $set (${bytes.size} bytes) on $desc. Now click the submit button to send the form."
    }

    override suspend fun goBack(): String {
        if (!webView.canGoBack()) return "Error: there is no earlier page in the browser history."
        val startFinished = pageFinished
        val startNav = navStarted
        webView.goBack()
        val navigated = awaitMaybeLoad(startFinished, startNav, 10_000)
        if (!navigated) delay(600)
        val info = collectBrief()
        return "Went back. Page: ${info.url} (${info.title})."
    }

    // ---------- page load waiting ----------

    /** Waits for the page load that was started to finish. Returns false on error or timeout. */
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
     * After a click or go_back: returns true if a new page load happened and finished.
     * If no navigation starts within 1.2 seconds, returns false quickly (plain button click).
     */
    private suspend fun awaitMaybeLoad(startFinished: Int, startNav: Int, timeoutMs: Long): Boolean {
        val start = System.currentTimeMillis()
        val deadline = start + timeoutMs
        var loading = false
        while (System.currentTimeMillis() < deadline) {
            if (navStarted > startNav) loading = true
            if (pageFinished > startFinished) {
                val seen = pageFinished
                delay(450)
                if (pageFinished == seen) return true
            } else {
                if (!loading && System.currentTimeMillis() - start > 1200) return false
                delay(120)
            }
        }
        return pageFinished > startFinished
    }

    // ---------- JS bridge ----------

    private suspend fun eval(script: String, timeoutMs: Long = 8000): String? {
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<String?> { cont ->
                try {
                    webView.evaluateJavascript(script) { raw ->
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
        val cleaned = s.replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
        return if (cleaned.length > max) cleaned.take(max) + "\n...[cut]" else cleaned
    }
}

/** JavaScript the browser runs for the web tools. Plain ES5, self-contained. */
internal object WebJs {
    const val FIND_HELPERS = """
function vis(e){ if(!e) return false; var r=e.getBoundingClientRect(); var s=window.getComputedStyle(e); return r.width>0 && r.height>0 && s.visibility!=='hidden' && s.display!=='none'; }
function clean(s){ return (s||'').replace(/\s+/g,' ').trim(); }
function labelOf(f){
  var lab=''; var id=f.id||'';
  if(id){ try{ var l=document.querySelector('label[for="'+id.replace(/"/g,'\\"')+'"]'); if(l) lab=clean(l.innerText); }catch(e){} }
  if(!lab && f.closest){ try{ var p=f.closest('label'); if(p) lab=clean(p.innerText); }catch(e){} }
  if(!lab) lab=clean(f.getAttribute('aria-label')||'');
  if(!lab) lab=clean(f.getAttribute('placeholder')||'');
  return lab;
}
function fieldDesc(f){
  var parts=[]; var lab=labelOf(f); var nm=f.getAttribute('name')||''; var id=f.id||''; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase();
  if(lab) parts.push('label="'+lab.slice(0,50)+'"');
  if(nm) parts.push('name="'+nm+'"');
  if(id) parts.push('id="'+id+'"');
  parts.push('type='+ty);
  if(f.value) parts.push('value="'+String(f.value).slice(0,40)+'"');
  return parts.join(' ');
}
"""

    const val BRIEF_JS = "(function(){var t=document.title||'';var u=location.href||'';var b=document.body?document.body.innerText:'';return t+'@@@FIXER@@@'+u+'@@@FIXER@@@'+b;})()"

    val DISMISS_COOKIE_JS = "(function(){" + FIND_HELPERS + """
function context(el){
  var n=el;
  for(var d=0; n && d<6; d++, n=n.parentElement){
    var sig=((n.id||'')+' '+(typeof n.className==='string'?n.className:'')+' '+(n.getAttribute?n.getAttribute('aria-label')||'':'')).toLowerCase();
    if(/onetrust|cookie|consent|gdpr|privacy/.test(sig)) return true;
  }
  return false;
}
var all=[];
function gather(root){
  try { all=all.concat(Array.prototype.slice.call(root.querySelectorAll('button,a,[role=button],input[type=button]'))); } catch(e){}
  try {
    var walker=root.querySelectorAll('*');
    for(var i=0;i<walker.length;i++){ if(walker[i].shadowRoot) gather(walker[i].shadowRoot); }
  } catch(e){}
  try {
    var frames=root.querySelectorAll('iframe');
    for(var j=0;j<frames.length;j++){ try { if(frames[j].contentDocument) gather(frames[j].contentDocument); } catch(e){} }
  } catch(e){}
}
gather(document);
var pick=null, score=0;
for(var i=0;i<all.length;i++){
  var e=all[i]; if(!vis(e)) continue;
  var rr=e.getBoundingClientRect();
  if(rr.bottom<=0 || rr.top>=window.innerHeight || rr.right<=0 || rr.left>=window.innerWidth) continue;
  var t=clean(e.innerText||e.value||e.getAttribute('aria-label')||e.title||'').toLowerCase();
  var id=((e.id||'')+' '+(typeof e.className==='string'?e.className:'')).toLowerCase();
  if(!t && /close|onetrust-close|accept|reject/.test(id)) t='close';
  if(!t) continue;
  var inCookie=context(e);
  if(!inCookie && !/cookie|consent|privacy|gdpr/.test(t)) continue;
  var s=0;
  if(/^(allow all|accept all|accept all cookies|accept cookies|i accept|i agree|accept)$/.test(t)) s=9;
  else if(/^(reject all|reject all cookies|decline all|reject|decline)$/.test(t)) s=8;
  else if(/^(close banner|close|dismiss|×|x)$/.test(t) || /close-btn|banner-close/.test(id)) s=7;
  else if(t.indexOf('cookie preferences')>=0 || t.indexOf('cookie settings')>=0 || t.indexOf('preferences')>=0) s=2;
  else s=1;
  if(s>score){ score=s; pick=e; }
}
if(!pick) return 'none';
try { pick.click(); } catch(err){ return 'none'; }
try {
  var p=pick;
  while(p && p!==document.body){
    var psig=((p.id||'')+' '+(typeof p.className==='string'?p.className:'')).toLowerCase();
    if(/onetrust-banner|onetrust-consent-sdk|cookie-banner|consent-banner|gdpr/.test(psig)){
      p.style.setProperty('display','none','important');
      p.style.setProperty('visibility','hidden','important');
    }
    p=p.parentElement;
  }
} catch(err){}
return 'clicked ' + clean(pick.innerText||pick.getAttribute('aria-label')||'cookie') + ' score=' + score;
})()
""".trimIndent()

    val READ_JS = "(function(){\n" + FIND_HELPERS + """
var text=(document.body?document.body.innerText:'').trim();
var links=[]; var as=document.querySelectorAll('a[href]');
for(var i=0;i<as.length && links.length<30;i++){ var a=as[i]; if(!vis(a)) continue; var t=clean(a.innerText||a.getAttribute('aria-label')||a.title||''); var h=a.href||''; if(!h||h.indexOf('javascript:')===0) continue; links.push((t?t.slice(0,60):h.slice(0,50))+' -> '+h.slice(0,120)); }
var fields=[]; var fs=document.querySelectorAll('input,textarea,select');
for(var j=0;j<fs.length && fields.length<30;j++){ var f=fs[j]; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase(); if(ty==='hidden'||ty==='submit'||ty==='button'||ty==='image') continue; if(!vis(f)) continue; fields.push(fieldDesc(f)); }
var btns=[]; var bs=document.querySelectorAll('button,input[type=submit],input[type=button],[role=button]');
for(var k=0;k<bs.length && btns.length<20;k++){ var b=bs[k]; if(!vis(b)) continue; var bt=clean(b.innerText||b.value||b.getAttribute('aria-label')||''); if(!bt) continue; var id=b.id?' (id='+b.id+')':''; var nm=b.getAttribute('name')?' (name='+b.getAttribute('name')+')':''; btns.push(bt.slice(0,50)+id+nm); }
return JSON.stringify({url:location.href||'',title:document.title||'',text:text,links:links,fields:fields,buttons:btns});
})()
""".trimIndent()

    val CLICK_BODY = """
var cands=[];
function add(e,kind){ if(e) cands.push({e:e,kind:kind}); }
var sel='a,button,input[type=submit],input[type=button],input[type=image],[role=button],summary';
var els=document.querySelectorAll(sel);
for(var i=0;i<els.length;i++){ if(vis(els[i])) add(els[i],'click'); }
function info(e){
  var t=clean(e.innerText||e.value||e.getAttribute('aria-label')||e.title||'');
  if(!t) t=clean(e.getAttribute('name')||e.id||e.tagName.toLowerCase());
  return t.slice(0,60);
}
var low=clean(target).toLowerCase();
var pick=null;
for(var pass=0; pass<4 && !pick; pass++){
  for(var j=0;j<cands.length;j++){
    var e=cands[j].e; var t=info(e).toLowerCase(); var id=(e.id||'').toLowerCase(); var nm=(e.getAttribute('name')||'').toLowerCase();
    if(pass===0 && t===low){ pick=e; break; }
    if(pass===1 && id===low){ pick=e; break; }
    if(pass===2 && nm===low){ pick=e; break; }
    if(pass===3 && target.length>1 && (t.indexOf(low)>=0 || id.indexOf(low)>=0 || nm.indexOf(low)>=0)){ pick=e; break; }
  }
}
if(!pick){
  var av=[]; for(var j=0;j<cands.length && av.length<10;j++){ av.push(info(cands[j].e)); }
  return JSON.stringify({ok:false,available:av.join(' | ')});
}
var desc=info(pick);
try{ pick.scrollIntoView({block:'center'}); }catch(err){}
try{ pick.focus(); }catch(err){}
try{ pick.click(); }catch(err){ return JSON.stringify({ok:false,available:'click failed: '+err}); }
return JSON.stringify({ok:true,desc:desc});
""".trimIndent()

    val TYPE_BODY = """
var all=document.querySelectorAll('input,textarea');
var cands=[];
for(var i=0;i<all.length;i++){
  var f=all[i]; var ty=(f.getAttribute('type')||f.tagName.toLowerCase()).toLowerCase();
  if(ty==='hidden'||ty==='submit'||ty==='button'||ty==='image'||ty==='checkbox'||ty==='radio'||ty==='file') continue;
  if(f.disabled||f.readOnly) continue;
  if(!vis(f)) continue;
  cands.push(f);
}
var low=clean(field).toLowerCase();
var pick=null;
for(var pass=0; pass<4 && !pick; pass++){
  for(var j=0;j<cands.length;j++){
    var f=cands[j]; var lab=labelOf(f).toLowerCase(); var nm=(f.getAttribute('name')||'').toLowerCase(); var id=(f.id||'').toLowerCase(); var ph=(f.getAttribute('placeholder')||'').toLowerCase();
    if(pass===0 && (lab===low || nm===low || id===low)){ pick=f; break; }
    if(pass===1 && ph===low){ pick=f; break; }
    if(pass===2 && field.length>1 && (lab.indexOf(low)>=0 || nm.indexOf(low)>=0 || id.indexOf(low)>=0 || ph.indexOf(low)>=0)){ pick=f; break; }
    if(pass===3 && low.indexOf(lab)>=0 && lab.length>2){ pick=f; break; }
  }
}
if(!pick){
  var av=[]; for(var j=0;j<cands.length && av.length<10;j++){ av.push(fieldDesc(cands[j])); }
  return JSON.stringify({ok:false,available:av.join(' | ')});
}
var desc=fieldDesc(pick);
try{ pick.scrollIntoView({block:'center'}); }catch(err){}
try{ pick.focus(); }catch(err){}
try{
  var isArea = pick.tagName.toLowerCase()==='textarea';
  var proto = isArea ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  var d = Object.getOwnPropertyDescriptor(proto,'value');
  if(d && d.set) d.set.call(pick, value); else pick.value=value;
  pick.dispatchEvent(new Event('input',{bubbles:true}));
  pick.dispatchEvent(new Event('change',{bubbles:true}));
  pick.blur();
}catch(err){ return JSON.stringify({ok:false,available:'typing failed: '+err}); }
return JSON.stringify({ok:true,desc:desc});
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

private fun scrollScript(direction: String): String {
    val dir = when (direction.trim().lowercase()) {
        "up", "top", "bottom" -> direction.trim().lowercase()
        else -> "down"
    }
    return "(function(){" + WebJs.SCROLL_BODY.replace("var dir=D;", "var dir=" + JSONObject.quote(dir) + ";") + "})()"
}
