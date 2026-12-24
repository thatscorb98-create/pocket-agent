package com.corbin.pocketagent

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One message between agents. */
data class AgentMessage(val from: String, val text: String)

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
    private val stepCap: Int = 6,
    private val timeCapMs: Long = 90_000L,
    private val runHelper: suspend (name: String, brief: String, depth: Int) -> String,
    private val onStart: (String, String) -> Unit = { _, _ -> },
    private val onDone: (String, Boolean, String) -> Unit = { _, _, _ -> }
) : TeamOps {
    private val lock = Any()
    private val inboxes = HashMap<String, Channel<AgentMessage>>()
    private val jobs = HashMap<String, Job>()
    @Volatile
    private var shuttingDown = false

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
        val job = scope.launch(Dispatchers.Default) {
            var finished = false
            try {
                val out = withTimeoutOrNull(timeCapMs) { runHelper(clean, cleanBrief, helperDepth) }
                if (out == null) {
                    fail(clean, taskId, "ran out of time after ${timeCapMs / 1000} s")
                } else if (out.startsWith("I stopped after")) {
                    fail(clean, taskId, "hit its step cap of $stepCap steps before finishing")
                } else {
                    finished = true
                    if (isNormal) memory.finishTask(taskId, TaskStatus.DONE, "Done.")
                    safeLog("HELPER $clean DONE: ${out.take(300).replace("\n", " | ")}")
                    deliver(clean, "main", "Helper '$clean' finished: ${out.take(1000)}")
                    try {
                        onDone(clean, true, oneLine(out))
                    } catch (e: Exception) {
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
        return "Started helper '$clean' (depth $helperDepth) on this brief: $cleanBrief. " +
            "It runs in the background. Its result will arrive in your inbox; call read_inbox with wait_ms to wait for it."
    }

    private fun fail(name: String, taskId: Long?, reason: String) {
        if (isNormal) memory.finishTask(taskId, TaskStatus.FAILED, reason.take(300))
        safeLog("HELPER $name FAILED: $reason")
        deliver(name, "main", "Helper '$name' failed: $reason. Carry on without it.")
        try {
            onDone(name, false, "failed: $reason")
        } catch (e: Exception) {
        }
    }

    private fun deliver(from: String, to: String, text: String) {
        val ch = synchronized(lock) { inboxes[to] } ?: return
        ch.trySend(AgentMessage(from, text))
        safeLog("MSG $from -> $to: ${text.take(200).replace("\n", " | ")}")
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
        if (msgs.isEmpty() && waitMs > 0) {
            val first = withTimeoutOrNull(waitMs.coerceIn(0L, 15_000L)) { ch.receive() }
            if (first != null) {
                // Let results from helpers that finish together arrive in the same read.
                val more = drain()
                if (more.isEmpty()) {
                    val second = withTimeoutOrNull(500) { ch.receive() }
                    msgs = listOf(first) + (if (second != null) listOf(second) + drain() else emptyList())
                } else {
                    msgs = listOf(first) + more
                }
            }
        }
        if (msgs.isEmpty()) return "Inbox is empty."
        safeLog("INBOX $agent got ${msgs.size} message(s)")
        return msgs.joinToString("\n") { "From ${it.from}: ${it.text}" }
    }

    /** Stops helpers that are still running when the main job ends. */
    fun shutdown() {
        shuttingDown = true
        val running = synchronized(lock) { jobs.values.toList() }
        for (j in running) j.cancel()
    }

    private fun oneLine(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(140)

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
