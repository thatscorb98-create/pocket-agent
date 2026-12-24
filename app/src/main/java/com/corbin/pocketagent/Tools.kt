package com.corbin.pocketagent

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** What the browser reports back to the agent after a page loads. */
data class PageInfo(
    val url: String,
    val title: String,
    val text: String,
    val error: String?
)

/**
 * Connects the agent loop (in MainActivity) to BrowserActivity.
 * The agent calls open(); MainActivity launches the browser; BrowserActivity calls deliver().
 */
object BrowserBridge {
    @Volatile
    var launch: ((String) -> Unit)? = null

    private var waiter: CompletableDeferred<PageInfo>? = null
    private val main = Handler(Looper.getMainLooper())

    suspend fun open(url: String): PageInfo {
        val launcher = launch
            ?: return PageInfo(url, "", "", "The in-app browser is not ready. Go back to the chat and try again.")
        val deferred = CompletableDeferred<PageInfo>()
        waiter = deferred
        main.post { launcher(url) }
        val result = withTimeoutOrNull(25_000) { deferred.await() }
        if (waiter === deferred) waiter = null
        return result ?: PageInfo(url, "", "", "Timed out after 25 seconds waiting for the page to load.")
    }

    fun deliver(info: PageInfo) {
        val d = waiter
        waiter = null
        if (d != null && !d.isCompleted) d.complete(info)
    }
}
