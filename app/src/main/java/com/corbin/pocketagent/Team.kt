package com.corbin.pocketagent

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One message between agents. */
data class AgentMessage(val from: String, val text: String)

/** Pure rules for team helpers: when to retry once and how to make the retry brief smaller. */
object TeamRules {
    const val MAX_ATTEMPTS = 2

    fun isSearchUrl(raw: String): Boolean {
        val low = raw.trim().lowercase()
        if (!low.startsWith("http")) return false
        return (low.contains("google.") && (low.contains("/search") || low.contains("?q=") || low.contains("&q="))) ||
            low.contains("bing.com/search") || low.contains("duckduckgo.com") || low.contains("search.yahoo.com") ||
            low.contains("youtube.com/results") || low.contains("google.com/url?")
    }

    /** A failed, timed-out, unsourced or search-page result may be retried once. */
    fun shouldRetry(attempts: Int, out: String?, threw: Boolean = false): Boolean {
        if (attempts >= MAX_ATTEMPTS) return false
        if (threw) return true
        if (out == null) return true
        val t = out.trim()
        if (t.isEmpty()) return true
        if (t.startsWith("UNSOURCED HELPER RESULT") || t.startsWith("Error:") || t.startsWith("I stopped after")) return true
        return false
    }

    /** One real article only, never a search results page. */
    fun smallerBrief(brief: String): String {
        val url = Regex("https?://[^\\s)\\]>,]+").find(brief)?.value?.trimEnd('.', ',', ';', ')', ']')
        val realUrl = url?.takeIf { !isSearchUrl(it) }
        val topic = brief.replace(Regex("https?://\\S+"), " ").replace(Regex("\\s+"), " ").trim().take(120)
        return if (realUrl != null) {
            "Retry with one page only. Open this ONE real article (not a search results page): $realUrl . " +
                "Read it, quote one real line from it, and give 3 short findings with that URL. Do not open other pages."
        } else {
            "Retry with one page only. Find and open ONE real article (not a search results page) about: ${topic.ifBlank { "the topic" }}. " +
                "Read it, quote one real line from it, and give 3 short findings with that URL. Do not open other pages."
        }
    }
}

/** What the agent team tools call. Implemented by [AgentTeam]; tests use a fake. */
interface TeamOps {
    suspend fun spawn(from: String, depth: Int, name: String, brief: String): String
    suspend fun send(from: String, to: String, text: String): String
    suspend fun readInbox(agent: String, waitMs: Long): String
}

/**
 * Helper agents for one job. Each helper has its own chat loop, inbox and tools.
 * Helpers run at the same time on [scope]. Depth is capped at 2 levels (main -> helper -> sub-helper).
 * A helper that runs out of time, hits its step cap or throws is marked failed with a plain reason,
 * and the main agent gets a message that says so.
 */
class AgentTeam(
    private val scope: CoroutineScope,
    private val memory: MemoryService,
    private val isNormal: Boolean,
    private val stepCap: Int = 10,
    private val timeCapMs: Long = 90_000L,
    private val runHelper: suspend (name: String, brief: String, depth: Int) -> String,
    private val onStart: (String, String) -> Unit = { _, _ -> },
    private val onDone: (String, Boolean, String) -> Unit = { _, _, _ -> }
) : TeamOps {
    private val lock = Any()
    private val inboxes = HashMap<String, Channel<AgentMessage>>()
    private val jobs = HashMap<String, Job>()
    private val partial = HashMap<String, String>()
    @Volatile
    private var shuttingDown = false

    /** Stores the last useful findings of a helper so a timeout can still return a partial answer. */
    fun notePartial(name: String, text: String) {
        val clean = nameKey(name)
        val add = text.replace(Regex("\\s+"), " ").trim()
        if (add.isEmpty()) return
        synchronized(lock) {
            val old = partial[clean].orEmpty()
            partial[clean] = (old + " " + add).trim().take(1600)
        }
    }

    fun partialFor(name: String): String = synchronized(lock) { partial[nameKey(name)].orEmpty() }

    init {
        inboxes["main"] = Channel(Channel.UNLIMITED)
    }

    private fun nameKey(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').take(24).ifBlank { "helper" }

    override suspend fun spawn(from: String, depth: Int, name: String, brief: String): String {
        if (depth >= MAX_DEPTH) {
            return "Error: helper depth limit reached (max $MAX_DEPTH levels). A helper at depth $depth cannot spawn more helpers."
        }
        val clean = nameKey(name)
        val cleanBrief = brief.trim()
        if (cleanBrief.isEmpty()) return "Error: spawn_agent needs a brief."
        if (clean == "main") return "Error: 'main' is the main agent. Pick another helper name."
        synchronized(lock) {
            if (inboxes.containsKey(clean)) return "Error: a helper named '$clean' already exists. Pick another name."
            inboxes[clean] = Channel(Channel.UNLIMITED)
        }
        val helperDepth = depth + 1
        val taskId = if (isNormal) memory.startTask("helper $clean: ${cleanBrief.take(200)}") else null
        safeLog("HELPER $clean START depth=$helperDepth brief=$cleanBrief")
        try {
            onStart(clean, cleanBrief)
        } catch (e: Exception) {
        }
        val job = scope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            var finished = false
            try {
                val startedAt = System.currentTimeMillis()
                var attempts = 1
                var currentBrief = cleanBrief
                var out: String? = null
                var lastError: Exception? = null
                while (true) {
                    val cap = if (attempts == 1) (timeCapMs * 2 / 3).coerceAtLeast(1L)
                        else (timeCapMs - (System.currentTimeMillis() - startedAt)).coerceAtLeast(1L)
                    try {
                        out = withTimeoutOrNull(cap) { runHelper(clean, currentBrief, helperDepth) }
                        lastError = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        out = null
                        lastError = e
                    }
                    if (!TeamRules.shouldRetry(attempts, out, lastError != null)) break
                    val left = timeCapMs - (System.currentTimeMillis() - startedAt)
                    if (left <= 100L) break
                    attempts++
                    currentBrief = TeamRules.smallerBrief(cleanBrief)
                    safeLog("HELPER $clean RETRY with a smaller brief")
                }
                if (lastError != null) {
                    fail(clean, taskId, lastError.message ?: "unknown error")
                    return@launch
                }
                val retried = attempts > 1
                if (out == null) {
                    val found = partialFor(clean)
                    if (found.isNotBlank()) {
                        finished = true
                        if (isNormal) memory.finishTask(taskId, TaskStatus.DONE, "Partial result after time limit.")
                        val line = "Helper '$clean' ran out of time after ${timeCapMs / 1000} s. Partial result: ${found.take(1000)}"
                        safeLog("HELPER $clean PARTIAL: ${found.take(300).replace("\n", " | ")}")
                        deliver(clean, "main", line)
                        try { onDone(clean, true, "partial: ${oneLine(found, 300)}") } catch (e: Exception) { }
                    } else {
                        fail(clean, taskId, "ran out of time after ${timeCapMs / 1000} s and found nothing yet")
                    }
                } else if (out.startsWith("I stopped after")) {
                    val found = partialFor(clean)
                    val text = (if (found.isNotBlank()) found else out).take(1000)
                    finished = true
                    if (isNormal) memory.finishTask(taskId, TaskStatus.DONE, "Partial result at step cap.")
                    deliver(clean, "main", "Helper '$clean' reached its step cap of $stepCap steps. Partial result: $text")
                    try { onDone(clean, true, "partial: ${oneLine(text, 300)}") } catch (e: Exception) { }
                } else {
                    finished = true
                    if (isNormal) memory.finishTask(taskId, TaskStatus.DONE, "Done.")
                    safeLog("HELPER $clean DONE: ${out.take(3000).replace("\n", " | ")}")
                    if (out.startsWith("UNSOURCED HELPER RESULT")) {
                        val msg = "Helper '$clean' returned an UNSOURCED result (no quoted line from a real page it opened). Do not use it as a source. Say plainly that helper $clean did not contribute sourced findings. Raw result: ${out.take(1200)}"
                        deliver(clean, "main", msg)
                        try { onDone(clean, false, "unsourced result (no quoted page line)") } catch (e: Exception) { }
                    } else {
                        val label = if (retried) "Helper '$clean' finished after a retry with a smaller brief" else "Helper '$clean' finished"
                        deliver(clean, "main", "$label: ${out.take(3000)}")
                        try {
                            onDone(clean, true, oneLine(out, 400))
                        } catch (e: Exception) {
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (!finished) {
                    if (isNormal) {
                        memory.finishTask(
                            taskId,
                            TaskStatus.FAILED,
                            if (shuttingDown) "Stopped when the job ended." else "Cancelled."
                        )
                    }
                    if (!shuttingDown) {
                        deliver(clean, "main", "Helper '$clean' failed: was cancelled. Carry on without it.")
                        try {
                            onDone(clean, false, "cancelled")
                        } catch (e2: Exception) {
                        }
                    }
                }
            } catch (e: Exception) {
                fail(clean, taskId, e.message ?: "unknown error")
            } finally {
                synchronized(lock) { jobs.remove(clean) }
            }
        }
        synchronized(lock) { jobs[clean] = job }
        job.start()
        return "Started helper '$clean' (depth $helperDepth) on this brief: $cleanBrief. " +
            "It runs in the background. Its result will arrive in your inbox; call read_inbox with wait_ms to wait for it."
    }

    private fun fail(name: String, taskId: Long?, reason: String) {
        if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, reason.take(300))
        safeLog("HELPER $name FAILED: $reason")
        val full = reason.replace(Regex("\\s+"), " ").trim()
        deliver(name, "main", "Helper '$name' failed: $full. Carry on without it: retry once with a smaller one-page brief, or continue with the other helpers and say what was missing.")
        try {
            onDone(name, false, "failed: $full")
        } catch (e: Exception) {
        }
    }

    private fun deliver(from: String, to: String, text: String) {
        val ch = synchronized(lock) { inboxes[to] } ?: return
        ch.trySend(AgentMessage(from, text))
        safeLog("MSG $from -> $to: ${text.take(1600).replace("\n", " | ")}")
    }

    override suspend fun send(from: String, to: String, text: String): String {
        val target = to.trim().lowercase()
        val clean = text.trim()
        if (clean.isEmpty()) return "Error: send_message needs text."
        val known = synchronized(lock) { inboxes.keys.toList() }
        if (target != "main" && target !in known) {
            return "Error: no agent named '$to'. Agents: ${known.joinToString(", ")}."
        }
        if (target == from) return "Error: you cannot send a message to yourself."
        deliver(from, target, clean)
        return "Message sent to $target."
    }

    override suspend fun readInbox(agent: String, waitMs: Long): String {
        val ch = synchronized(lock) { inboxes[agent] } ?: return "Error: no inbox for $agent."
        fun drain(): List<AgentMessage> {
            val out = mutableListOf<AgentMessage>()
            while (true) {
                val r = ch.tryReceive()
                if (r.isSuccess) out.add(r.getOrThrow()) else break
            }
            return out
        }
        var msgs = drain()
        val capped = waitMs.coerceIn(0L, 15_000L)
        val holdMs = if (agent == "main") maxOf(timeCapMs + 2_000L, capped) else capped
        val deadline = System.currentTimeMillis() + holdMs
        if (waitMs > 0 || (agent == "main" && synchronized(lock) { jobs.isNotEmpty() })) {
            if (msgs.isEmpty()) {
                val first = withTimeoutOrNull(maxOf(0L, deadline - System.currentTimeMillis())) { ch.receive() }
                if (first != null) msgs = listOf(first) + drain()
            }
            // The main agent gets ONE wait for the whole team: hold until every helper is done
            // or the team time cap is reached, then return all results together.
            if (agent == "main") {
                while (true) {
                    val running = synchronized(lock) { jobs.keys.toList() }
                    if (running.isEmpty()) break
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) break
                    val next = withTimeoutOrNull(left) { ch.receive() }
                    if (next != null) msgs = msgs + next + drain() else break
                }
                // Pick up anything that landed just before the last job removed itself.
                msgs = msgs + drain()
            } else if (msgs.isNotEmpty()) {
                // Let results from helpers that finish together arrive in the same read.
                val more = withTimeoutOrNull(300) { ch.receive() }
                if (more != null) msgs = msgs + more + drain()
            }
        }
        val runningNow = if (agent == "main") synchronized(lock) { jobs.keys.toList() } else emptyList()
        val tail = if (runningNow.isNotEmpty()) "\nHelpers still running: ${runningNow.joinToString(", ")}. Call read_inbox again before writing the final answer." else if (agent == "main") "\nAll helpers finished. Name every helper in the final answer: use every sourced finding, and say one plain line for each failed or unsourced helper. Use only real page URLs in Sources, never a Google search URL." else ""
        if (msgs.isEmpty()) return (if (tail.isNotBlank()) tail.trim() else "Inbox is empty.")
        safeLog("INBOX $agent got ${msgs.size} message(s)")
        return msgs.joinToString("\n") { "From ${it.from}: ${it.text}" } + tail
    }

    /** Stops helpers that are still running when the main job ends. */
    fun shutdown() {
        shuttingDown = true
        val running = synchronized(lock) { jobs.values.toList() }
        for (j in running) j.cancel()
    }

    private fun oneLine(text: String, max: Int = 400): String = text.replace(Regex("\\s+"), " ").trim().take(max)

    private fun safeLog(msg: String) {
        try {
            Log.i("FixerTeam", msg)
        } catch (e: Exception) {
        }
    }

    companion object {
        const val MAX_DEPTH = 2
    }
}
