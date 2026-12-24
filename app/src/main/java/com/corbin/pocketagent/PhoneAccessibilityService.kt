package com.corbin.pocketagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Fixer's phone hands. Off until Corbin turns on "Fixer Screen Control" in Settings > Accessibility.
 * Reads the screen, taps, swipes, and checks the screen again after every action.
 * Stops on password, card, banking and payment screens.
 */
class PhoneAccessibilityService : AccessibilityService() {

    private data class NodeTarget(val label: String, val bounds: Rect, val area: Int)
    private data class Snapshot(
        val pkg: String,
        val entries: List<String>,
        val labels: List<String>,
        val sensitive: Boolean
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        PhoneBridge.service = this
        log("service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen is read on demand; events are not stored.
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            if (PhoneBridge.service === this) PhoneBridge.service = null
        }
        log("service destroyed")
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
            if (PhoneBridge.service === this) PhoneBridge.service = null
        }
        log("service unbound")
        return super.onUnbind(intent)
    }

    suspend fun doReadScreen(): String = withContext(Dispatchers.Main) {
        val snap = snapshot()
        if (snap.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (snap.entries.isEmpty()) {
            return@withContext "App: ${snap.pkg.ifEmpty { "unknown" }}\nScreen text (0 elements):\n- (no text on screen)"
        }
        val sb = StringBuilder()
        sb.append("App: ").append(snap.pkg.ifEmpty { "unknown" }).append("\n")
        sb.append("Screen text (").append(snap.entries.size).append(" elements):\n")
        for (e in snap.entries) sb.append(e).append("\n")
        sb.toString().trim().take(PhoneRules.MAX_TEXT + 120)
    }

    suspend fun doTapText(text: String): String = withContext(Dispatchers.Main) {
        val target = text.trim()
        if (target.isEmpty()) return@withContext "Error: tap_text needs text to tap."
        val pre = snapshot()
        if (pre.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        val hit = findTarget(pre, target)
            ?: return@withContext "Error: I could not find \"$target\" on this screen. Visible text: ${labelsOnly(pre).take(500)}"
        val cx = hit.bounds.centerX()
        val cy = hit.bounds.centerY()
        log("tapText target=$target hit=${hit.label} at=$cx,$cy")
        val sent = tapAt(cx, cy)
        log("tapText gesture ok=$sent")
        if (!sent) return@withContext "Error: the tap gesture did not start."
        delay(850)
        var post = snapshot()
        if (sameScreen(pre, post)) {
            // Slow screen transitions can take a moment; check once more before saying nothing changed.
            delay(600)
            post = snapshot()
        }
        if (post.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (sameScreen(pre, post)) {
            "Nothing changed. I tapped \"${hit.label}\", but the screen is the same. Current screen: ${summary(post)}"
        } else {
            "Tapped \"${hit.label}\". The screen changed. Now showing: ${summary(post)}"
        }
    }

    suspend fun doTapXy(x: Int, y: Int): String = withContext(Dispatchers.Main) {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (x < 0 || y < 0 || x >= w || y >= h) {
            return@withContext "Error: point ($x, $y) is outside the screen (${w}x${h})."
        }
        val pre = snapshot()
        if (pre.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        val sent = tapAt(x, y)
        if (!sent) return@withContext "Error: the tap gesture did not start."
        delay(850)
        var post = snapshot()
        if (sameScreen(pre, post)) {
            delay(600)
            post = snapshot()
        }
        if (post.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (sameScreen(pre, post)) {
            "Nothing changed. I tapped ($x, $y), but the screen is the same. Current screen: ${summary(post)}"
        } else {
            "Tapped ($x, $y). The screen changed. Now showing: ${summary(post)}"
        }
    }

    suspend fun doSwipe(direction: String): String = withContext(Dispatchers.Main) {
        val dir = direction.trim().lowercase()
        if (dir !in setOf("up", "down", "left", "right")) {
            return@withContext "Error: swipe direction must be up, down, left or right."
        }
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val pre = snapshot()
        if (pre.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        val path = Path()
        when (dir) {
            "up" -> {
                path.moveTo(w * 0.5f, h * 0.72f)
                path.lineTo(w * 0.5f, h * 0.28f)
            }
            "down" -> {
                path.moveTo(w * 0.5f, h * 0.28f)
                path.lineTo(w * 0.5f, h * 0.72f)
            }
            "left" -> {
                path.moveTo(w * 0.82f, h * 0.5f)
                path.lineTo(w * 0.18f, h * 0.5f)
            }
            else -> {
                path.moveTo(w * 0.18f, h * 0.5f)
                path.lineTo(w * 0.82f, h * 0.5f)
            }
        }
        val sent = gesture(path, 300)
        if (!sent) return@withContext "Error: the swipe gesture did not start."
        delay(900)
        var post = snapshot()
        if (sameScreen(pre, post)) {
            delay(600)
            post = snapshot()
        }
        if (post.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (sameScreen(pre, post)) {
            "Nothing changed. I swiped $dir, but the screen is the same. Current screen: ${summary(post)}"
        } else {
            "Swiped $dir. The screen changed. Now showing: ${summary(post)}"
        }
    }

    suspend fun doBack(): String = globalAction(GLOBAL_ACTION_BACK, "Went back")
    suspend fun doHome(): String = globalAction(GLOBAL_ACTION_HOME, "Went home")
    suspend fun doRecents(): String = globalAction(GLOBAL_ACTION_RECENTS, "Opened recent apps")

    private suspend fun globalAction(action: Int, label: String): String = withContext(Dispatchers.Main) {
        val pre = snapshot()
        if (pre.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        val ok = performGlobalAction(action)
        if (!ok) return@withContext "Error: Android refused the $label action."
        delay(1000)
        var post = snapshot()
        if (sameScreen(pre, post)) {
            delay(600)
            post = snapshot()
        }
        if (post.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (sameScreen(pre, post)) {
            "Nothing changed. $label, but the screen is the same. Current screen: ${summary(post)}"
        } else {
            "$label. The screen changed. Now showing: ${summary(post)}"
        }
    }

    suspend fun doOpenApp(name: String): String = withContext(Dispatchers.Main) {
        val query = name.trim()
        if (query.isEmpty()) return@withContext "Error: open_app needs an app name."
        val pm = packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try {
            pm.queryIntentActivities(main, 0).mapNotNull { ri ->
                val ai = ri.activityInfo ?: return@mapNotNull null
                val label = try {
                    ri.loadLabel(pm).toString().trim()
                } catch (e: Exception) {
                    ""
                }
                if (label.isEmpty()) null else Triple(label, ai.packageName, ai.name)
            }.distinctBy { it.second }
        } catch (e: Exception) {
            emptyList()
        }
        val q = query.lowercase()
        val pick = apps.firstOrNull { it.first.equals(query, ignoreCase = true) || it.second.equals(query, ignoreCase = true) }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(q) || it.second.lowercase().endsWith(".$q") }
            ?: apps.firstOrNull { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
            ?: return@withContext "Error: no app named \"$query\" was found on this phone."
        val (label, pkg, activity) = pick
        val pre = snapshot()
        if (pre.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        val launch = pm.getLaunchIntentForPackage(pkg) ?: Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setClassName(pkg, activity)
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val started = try {
            startActivity(launch)
            true
        } catch (e: Exception) {
            false
        }
        if (!started) return@withContext "Error: Android could not open $label."
        var post = snapshot()
        var tries = 0
        while (tries < 15 && (post.pkg != pkg || post.entries.isEmpty())) {
            delay(300)
            post = snapshot()
            tries++
        }
        if (post.sensitive) return@withContext PhoneBridge.SENSITIVE_MESSAGE
        if (post.pkg != pkg && sameScreen(pre, post)) {
            "Nothing changed. I tried to open $label, but the screen is the same. Current screen: ${summary(post)}"
        } else if (post.pkg != pkg) {
            "Error: I could not confirm $label opened. Current screen: ${summary(post)}"
        } else {
            "Opened $label ($pkg). Now showing: ${summary(post)}"
        }
    }

    // ---- screen reading ----

    private fun snapshot(): Snapshot {
        val root = activeRoot()
        val pkg = root?.packageName?.toString().orEmpty()
        val entries = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val seen = HashSet<String>()
        var sensitive = false

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || entries.size >= PhoneRules.MAX_ELEMENTS) return
            try {
                val visible = node.isVisibleToUser
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim().orEmpty() else ""
                val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                val editable = node.isEditable
                if (node.isPassword) sensitive = true
                if (editable && hint.isNotEmpty() && PhoneRules.isSensitiveFieldHint(hint)) sensitive = true
                if (visible) {
                    if (editable && hint.isNotEmpty()) {
                        val e = "- [field] \"$hint\""
                        if (seen.add(e)) entries.add(e)
                    }
                    val label = if (text.isNotEmpty()) text else desc
                    if (label.isNotEmpty() && label.length <= 300) {
                        if (editable && PhoneRules.isSensitiveFieldHint(label)) sensitive = true
                        val e = "- \"${label.replace("\n", " ")}\"" + if (cls.isNotEmpty()) " ($cls)" else ""
                        if (seen.add(e)) {
                            entries.add(e)
                            labels.add(label)
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    visit(node.getChild(i), depth + 1)
                    if (entries.size >= PhoneRules.MAX_ELEMENTS) break
                }
            } catch (e: Exception) {
                // A stale node can throw; skip it.
            }
        }

        visit(root, 0)
        val joined = labels.joinToString("\n")
        if (PhoneRules.isSensitive(joined, sensitive)) sensitive = true
        return Snapshot(pkg, entries, labels, sensitive)
    }

    private fun activeRoot(): AccessibilityNodeInfo? {
        return try {
            rootInActiveWindow ?: windows?.firstOrNull { it.isActive }?.root
        } catch (e: Exception) {
            null
        }
    }

    private fun collectTargets(root: AccessibilityNodeInfo?, out: MutableList<NodeTarget>) {
        if (root == null || out.size >= 200) return
        try {
            if (root.isVisibleToUser) {
                val text = root.text?.toString()?.trim().orEmpty()
                val desc = root.contentDescription?.toString()?.trim().orEmpty()
                val label = if (text.isNotEmpty()) text else desc
                val r = Rect()
                root.getBoundsInScreen(r)
                if (label.isNotEmpty() && !r.isEmpty) {
                    out.add(NodeTarget(label, Rect(r), r.width() * r.height()))
                }
            }
            for (i in 0 until root.childCount) collectTargets(root.getChild(i), out)
        } catch (e: Exception) {
        }
    }

    private fun findTarget(pre: Snapshot, query: String): NodeTarget? {
        val root = activeRoot() ?: return null
        val targets = mutableListOf<NodeTarget>()
        collectTargets(root, targets)
        val q = query.lowercase()
        val exact = targets.filter { it.label.equals(query, ignoreCase = true) }
        if (exact.isNotEmpty()) return exact.minByOrNull { it.area }
        val starts = targets.filter { it.label.lowercase().startsWith(q) }
        if (starts.isNotEmpty()) return starts.minByOrNull { it.area }
        val contains = targets.filter { it.label.lowercase().contains(q) }
        return contains.minByOrNull { it.area }
    }

    private fun sameScreen(a: Snapshot, b: Snapshot): Boolean {
        return a.pkg == b.pkg &&
            PhoneRules.normalizeForCompare(a.labels) == PhoneRules.normalizeForCompare(b.labels)
    }

    private fun labelsOnly(s: Snapshot): String = s.labels.take(12).joinToString(" | ").take(500)

    private fun summary(s: Snapshot): String {
        val app = s.pkg.ifEmpty { "unknown" }
        val body = s.labels.take(10).joinToString(" | ").take(420)
        return if (body.isEmpty()) "App: $app. No visible text." else "App: $app. Visible text: $body"
    }

    // ---- gestures ----

    private suspend fun tapAt(x: Int, y: Int): Boolean {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        return gesture(path, 60)
    }

    private suspend fun gesture(path: Path, durationMs: Long): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val result = withTimeoutOrNull(3500) {
            suspendCancellableCoroutine { cont ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }
                val ok = try {
                    dispatchGesture(gesture, callback, null)
                } catch (e: Exception) {
                    false
                }
                if (!ok && cont.isActive) cont.resume(false)
            }
        }
        log("gesture result=${result ?: "timeout"}")
        return result ?: false
    }

    private fun log(msg: String) {
        try {
            Log.i("FixerPhone", msg)
        } catch (e: Exception) {
        }
    }

    companion object {
        const val SERVICE_CLASS = "com.corbin.pocketagent.PhoneAccessibilityService"

        @Volatile
        var instance: PhoneAccessibilityService? = null
            private set

        /** True only when the user has turned on Fixer Screen Control in Android Settings. */
        fun isEnabled(context: Context): Boolean {
            val ctx = context.applicationContext
            val enabled = Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (!enabled) return false
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (list.isNotEmpty()) {
                val hit = list.split(':').any {
                    it == SERVICE_CLASS || it == "${ctx.packageName}/.PhoneAccessibilityService" ||
                        it == "${ctx.packageName}/$SERVICE_CLASS"
                }
                if (hit) return true
            }
            return try {
                val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
                val services = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                services.any {
                    val si = it.resolveInfo?.serviceInfo
                    si != null && si.packageName == ctx.packageName && si.name == SERVICE_CLASS
                }
            } catch (e: Exception) {
                false
            }
        }
    }
}
