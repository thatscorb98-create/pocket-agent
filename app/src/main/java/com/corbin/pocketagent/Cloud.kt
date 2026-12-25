package com.corbin.pocketagent

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

/** Plain rules and lines for the free cloud computer (GitHub Actions on a private repo). */
object CloudRules {
    const val REPO_NAME = "rook-machine"
    const val WORKFLOW_PATH = ".github/workflows/task.yml"
    const val RUNNER_PATH = "rook_runner.py"
    const val WORKFLOW_NAME = "task.yml"
    const val SCOPES = "repo workflow"
    const val LIMIT_LINE = "Free limit: GitHub Actions gives 2,000 minutes a month on a private repo, and one job can run up to 6 hours."
    const val ABLITERATED_LINE = "The cloud computer is off in Abliterated mode."
    const val NOT_CONNECTED_LINE = "GitHub is not connected. Open Tools > Connectors and tap Connect GitHub."
    const val SCOPE_LINE = "The saved GitHub token does not allow repo and workflow. Tap Reconnect to allow both."
    const val NOT_READY_LINE = "The cloud computer is not set up yet. Tap Set up cloud computer."
    const val READY_PREFIX = "Cloud computer is ready."
    const val SETUP_REPO_MISSING = "The private repo rook-machine is missing. Tap Set up cloud computer."

    fun artifactName(runId: String): String = "rook-result-$runId"

    fun parseScopes(header: String?): List<String> =
        header.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun hasCloudScopes(scopes: List<String>): Boolean = "repo" in scopes && "workflow" in scopes

    fun newRunId(now: Long = System.currentTimeMillis()): String = "r" + now.toString(36) + (now % 1000).toString().padStart(3, '0')
}

/** The workflow file and the runner script that Rook pushes to the private machine repo. No secrets inside. */
object CloudFiles {
    val workflowYaml: String = """
name: Rook cloud task
run-name: Rook cloud §{{ inputs.run_id }}
on:
  workflow_dispatch:
    inputs:
      task:
        description: 'The task for Rook to run'
        required: true
        type: string
      run_id:
        description: 'Rook run id'
        required: true
        type: string
permissions:
  contents: write
  actions: read
jobs:
  task:
    runs-on: ubuntu-latest
    timeout-minutes: 360
    steps:
      - name: Check out the repo
        uses: actions/checkout@v4
      - name: Echo the task
        env:
          ROOK_TASK: §{{ inputs.task }}
          ROOK_RUN_ID: §{{ inputs.run_id }}
        run: |
          echo "run_id: §ROOK_RUN_ID"
          echo "task: §ROOK_TASK"
      - name: Run the task
        env:
          ROOK_TASK: §{{ inputs.task }}
          ROOK_RUN_ID: §{{ inputs.run_id }}
        run: python3 rook_runner.py
      - name: Upload the result
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: rook-result-§{{ inputs.run_id }}
          path: rook_out/
          if-no-files-found: warn
      - name: Commit one-line status
        if: always()
        env:
          ROOK_RUN_ID: §{{ inputs.run_id }}
          ROOK_STATE: §{{ job.status }}
        run: |
          mkdir -p rook_status
          echo "run_id=§ROOK_RUN_ID state=§ROOK_STATE at=$(date -u +%Y-%m-%dT%H:%M:%SZ)" > rook_status/last_status.txt
          git config user.name "rook-machine"
          git config user.email "rook-machine@users.noreply.github.com"
          git add rook_status/last_status.txt
          git commit -m "Rook run §ROOK_RUN_ID: §ROOK_STATE" || true
          git push || true
""".trimIndent().replace("§", "$") + "\n"

    val runnerPy: String = """
#!/usr/bin/env python3
'''Rook cloud runner.

Reads ROOK_TASK and runs it on this Linux box. It can:
  shell:<command>          run a shell command and return its output
  fetch:<url>              fetch a web page and return its text
  write:<name>|<text>      write a text file into rook_out/
  python:<code>            run python3 code and return its output
Anything else is echoed back as plain text.
The result goes to rook_out/result.txt, which the workflow uploads as an artifact.
No secrets are stored here.
'''
import os
import pathlib
import subprocess
import sys
import urllib.request

OUT = pathlib.Path("rook_out")


def run_shell(cmd):
    r = subprocess.run(cmd, shell=True, text=True, capture_output=True, timeout=330 * 60)
    out = r.stdout + r.stderr + ("\nexit code: %d\n" % r.returncode)
    return out.strip()


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "RookCloud/1.7"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.read().decode("utf-8", "replace")[:20000]


def write_text(name, text):
    safe = os.path.basename(name.strip()) or "note.txt"
    p = OUT / safe
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    return "wrote " + str(p) + " (" + str(len(text)) + " chars)"


def run_python(code):
    r = subprocess.run([sys.executable, "-c", code], text=True, capture_output=True, timeout=330 * 60)
    out = r.stdout + r.stderr + ("\nexit code: %d\n" % r.returncode)
    return out.strip()


def main():
    task = os.environ.get("ROOK_TASK", "").strip()
    run_id = os.environ.get("ROOK_RUN_ID", "").strip()
    OUT.mkdir(exist_ok=True)
    lines = ["run_id: " + run_id, "task: " + task, ""]
    if not task:
        lines.append("No task text was given.")
    elif task.startswith("shell:"):
        lines.append(run_shell(task[len("shell:"):].strip()))
    elif task.startswith("fetch:"):
        lines.append(fetch(task[len("fetch:"):].strip()))
    elif task.startswith("write:"):
        rest = task[len("write:"):].strip()
        name, _, text = rest.partition("|")
        lines.append(write_text(name, text.strip()))
    elif task.startswith("python:"):
        lines.append(run_python(task[len("python:"):].strip()))
    else:
        lines.append("Task: " + task)
    text = "\n".join(str(x) for x in lines).strip() + "\n"
    (OUT / "result.txt").write_text(text, encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
""".trimIndent() + "\n"
}

// =====================================================================================
// GitHub Actions API (machine repo, workflow files, dispatch, runs, artifacts, logs)
// =====================================================================================

data class CloudUser(val login: String, val scopes: List<String>)

sealed class ScopesResult {
    data class Ok(val user: CloudUser) : ScopesResult()
    data class Err(val message: String) : ScopesResult()
}

data class CloudOp(val ok: Boolean, val message: String)

data class CloudRunRef(
    val id: Long,
    val status: String,
    val conclusion: String,
    val displayTitle: String,
    val htmlUrl: String
)

data class CloudArtifact(val id: Long, val name: String)

/** Downloads binary endpoints (artifact zip, logs zip). Returns HTTP code and bytes. */
fun interface CloudBinary {
    fun get(url: String, token: String): Pair<Int, ByteArray>
}

object CloudBinaryDefault : CloudBinary {
    override fun get(url: String, token: String): Pair<Int, ByteArray> {
        var current = url
        var auth = token
        var code = 0
        var lastError = ""
        for (hop in 0 until 5) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = false
                    if (auth.isNotBlank()) setRequestProperty("Authorization", "Bearer $auth")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Rook/1.7.0")
                }
                code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank()) return code to ByteArray(0)
                    current = loc
                    // The redirect goes to a signed download URL; do not send the token there.
                    auth = ""
                    continue
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                return code to bytes
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName + ": " + (e.message ?: "")
            } finally {
                conn?.disconnect()
            }
        }
        return (if (code == 0) 0 else code) to lastError.toByteArray()
    }
}

class CloudApi(
    private val token: String,
    private val base: String = GitHubSession.apiBase,
    private val http: GitHubHttp? = null,
    private val binary: CloudBinary = CloudBinaryDefault
) {
    private val transport: GitHubHttp = http ?: GitHubHttp { m, u, b ->
        HttpX.call(
            m, u,
            mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
                "User-Agent" to "Rook/1.7.0",
                "Content-Type" to "application/json"
            ),
            b
        )
    }

    private fun err(r: HttpX.Res): String {
        if (r.code == 0) return "GitHub is unreachable: " + r.body.take(140)
        val msg = try { JSONObject(r.body).optString("message") } catch (e: Exception) { "" }
        return "GitHub error " + r.code + ": " + (msg.ifEmpty { r.body }).replace(Regex("\\s+"), " ").take(180)
    }

    /** Reads the login and the token scopes from GET /user (GitHub sends x-oauth-scopes). */
    fun userScopes(): ScopesResult {
        val r = transport.call("GET", "$base/user", null)
        if (r.code !in 200..299) return ScopesResult.Err(err(r))
        return try {
            val login = JSONObject(r.body).optString("login")
            val scopes = CloudRules.parseScopes(r.headers["x-oauth-scopes"])
            ScopesResult.Ok(CloudUser(login, scopes))
        } catch (e: Exception) {
            ScopesResult.Err("GitHub sent a reply Rook could not read.")
        }
    }

    /** Creates the private rook-machine repo if it does not exist. Never called on app start. */
    fun ensureRepo(owner: String): CloudOp {
        if (owner.isBlank()) return CloudOp(false, "Error: GitHub login is empty.")
        val get = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}", null)
        if (get.code == 200) return CloudOp(true, "exists")
        if (get.code != 404) return CloudOp(false, err(get))
        val body = JSONObject().apply {
            put("name", CloudRules.REPO_NAME)
            put("private", true)
            put("description", "Rook cloud computer")
            put("auto_init", false)
        }.toString()
        val r = transport.call("POST", "$base/user/repos", body)
        if (r.code !in 200..299) return CloudOp(false, err(r))
        return CloudOp(true, "created")
    }

    /** Checks that the repo and both workflow files exist. */
    fun hasWorkflowFiles(owner: String): CloudOp {
        if (owner.isBlank()) return CloudOp(false, "Error: GitHub login is empty.")
        val repo = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}", null)
        if (repo.code == 404) return CloudOp(false, CloudRules.SETUP_REPO_MISSING)
        if (repo.code !in 200..299) return CloudOp(false, err(repo))
        val wf = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/contents/${CloudRules.WORKFLOW_PATH}", null)
        if (wf.code == 404) return CloudOp(false, "The cloud task workflow is missing. Tap Set up cloud computer.")
        if (wf.code !in 200..299) return CloudOp(false, err(wf))
        val runner = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/contents/${CloudRules.RUNNER_PATH}", null)
        if (runner.code == 404) return CloudOp(false, "The cloud runner script is missing. Tap Set up cloud computer.")
        if (runner.code !in 200..299) return CloudOp(false, err(runner))
        return CloudOp(true, CloudRules.READY_PREFIX + " Repo: $owner/${CloudRules.REPO_NAME}.")
    }

    /** Creates or updates one text file in the repo (needs the file sha to update). */
    fun putFile(owner: String, path: String, content: String, message: String): CloudOp {
        val existing = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/contents/$path", null)
        val sha = if (existing.code == 200) {
            try { JSONObject(existing.body).optString("sha") } catch (e: Exception) { "" }
        } else ""
        val body = JSONObject().apply {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
            if (sha.isNotBlank()) put("sha", sha)
        }.toString()
        val r = transport.call("PUT", "$base/repos/$owner/${CloudRules.REPO_NAME}/contents/$path", body)
        if (r.code !in 200..299) return CloudOp(false, err(r))
        return CloudOp(true, if (sha.isBlank()) "created $path" else "updated $path")
    }

    /** First-use setup: private repo, workflow file, runner script. */
    fun setup(owner: String): CloudOp {
        val repo = ensureRepo(owner)
        if (!repo.ok) return repo
        val wf = putFile(owner, CloudRules.WORKFLOW_PATH, CloudFiles.workflowYaml, "Add Rook cloud task workflow")
        if (!wf.ok) return wf
        val runner = putFile(owner, CloudRules.RUNNER_PATH, CloudFiles.runnerPy, "Add Rook cloud runner script")
        if (!runner.ok) return runner
        return CloudOp(true, "Set up the cloud computer in $owner/${CloudRules.REPO_NAME} (repo ${repo.message}, ${wf.message}, ${runner.message}).")
    }

    /** Dispatches the task workflow on main. Returns ok when GitHub accepts it (204). */
    fun dispatch(owner: String, task: String, runId: String): CloudOp {
        val body = JSONObject().apply {
            put("ref", "main")
            put("inputs", JSONObject().put("task", task).put("run_id", runId))
        }.toString()
        val r = transport.call("POST", "$base/repos/$owner/${CloudRules.REPO_NAME}/actions/workflows/${CloudRules.WORKFLOW_NAME}/dispatches", body)
        if (r.code !in 200..299) return CloudOp(false, err(r))
        return CloudOp(true, "Dispatched run $runId.")
    }

    /** Finds the newest workflow run whose title contains the run id. */
    fun findRun(owner: String, runId: String): CloudRunRef? {
        val r = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/actions/workflows/${CloudRules.WORKFLOW_NAME}/runs?event=workflow_dispatch&per_page=30", null)
        if (r.code !in 200..299) return null
        val arr = try { JSONObject(r.body).optJSONArray("workflow_runs") ?: JSONArray() } catch (e: Exception) { return null }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("display_title")
            if (title.contains(runId)) return runFrom(o)
        }
        return null
    }

    fun getRun(owner: String, id: Long): CloudRunRef? {
        val r = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/actions/runs/$id", null)
        if (r.code !in 200..299) return null
        return try { runFrom(JSONObject(r.body)) } catch (e: Exception) { null }
    }

    private fun runFrom(o: JSONObject) = CloudRunRef(
        id = o.optLong("id"),
        status = o.optString("status"),
        conclusion = o.optString("conclusion"),
        displayTitle = o.optString("display_title"),
        htmlUrl = o.optString("html_url")
    )

    fun artifacts(owner: String, runId: Long, rookRunId: String): CloudArtifact? {
        val r = transport.call("GET", "$base/repos/$owner/${CloudRules.REPO_NAME}/actions/runs/$runId/artifacts", null)
        if (r.code !in 200..299) return null
        val arr = try { JSONObject(r.body).optJSONArray("artifacts") ?: JSONArray() } catch (e: Exception) { return null }
        val want = CloudRules.artifactName(rookRunId)
        var best: CloudArtifact? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            if (name == want || name.contains(rookRunId)) best = CloudArtifact(o.optLong("id"), name)
        }
        return best
    }

    fun downloadArtifactZip(owner: String, artifactId: Long): Pair<Int, ByteArray> =
        binary.get("$base/repos/$owner/${CloudRules.REPO_NAME}/actions/artifacts/$artifactId/zip", token)

    fun downloadLogsZip(owner: String, runId: Long): Pair<Int, ByteArray> =
        binary.get("$base/repos/$owner/${CloudRules.REPO_NAME}/actions/runs/$runId/logs", token)

    /** Error text for the last failed call. */
    fun errorOf(r: HttpX.Res): String = err(r)
}

/** Reads the artifact zip and the logs zip with a real zip reader. */
object CloudArtifacts {
    private const val MAX_ENTRY = 2 * 1024 * 1024

    private fun entries(zip: ByteArray): List<Pair<String, ByteArray>> {
        val out = mutableListOf<Pair<String, ByteArray>>()
        try {
            ZipInputStream(ByteArrayInputStream(zip)).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        val buf = ByteArrayOutputStream()
                        val b = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = z.read(b)
                            if (n <= 0) break
                            if (total + n > MAX_ENTRY) break
                            buf.write(b, 0, n)
                            total += n
                        }
                        out.add(e.name to buf.toByteArray())
                    }
                    z.closeEntry()
                    e = z.nextEntry
                }
            }
        } catch (e: Exception) {
            // Not a zip or cut short: caller gets what was readable.
        }
        return out
    }

    /** Result text from the artifact zip (result.txt first), plus the file names inside. */
    fun readResult(zip: ByteArray): Pair<String, List<String>> {
        val es = entries(zip)
        val names = es.map { it.first }
        val result = es.firstOrNull { it.first.endsWith("result.txt") } ?: es.firstOrNull()
        val text = result?.let { String(it.second, Charsets.UTF_8).trim() } ?: ""
        return text to names
    }

    /** Last lines of a job log zip, in plain text. */
    fun logTail(zip: ByteArray, maxLines: Int = 12): String {
        val es = entries(zip)
        if (es.isEmpty()) return "No log text was found in the log download."
        val candidates = es.filter { it.first.endsWith(".txt") || it.first.endsWith(".log") }.ifEmpty { es }
        val entry = candidates.maxByOrNull { it.second.size } ?: return "No log text was found in the log download."
        val lines = String(entry.second, Charsets.UTF_8).replace("\r", "").lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        return lines.takeLast(maxLines).joinToString("\n")
    }
}

// =====================================================================================
// Run orchestration: dispatch, poll, download result, save file, tail log on failure
// =====================================================================================

sealed class CloudOutcome {
    data class Done(val text: String, val savedFile: java.io.File?, val saveLine: String) : CloudOutcome()
    data class Failed(val message: String, val logTail: String) : CloudOutcome()
}

class CloudRunner(
    private val api: CloudApi,
    private val save: (String, String) -> MakeFileResult,
    private val progress: suspend (String) -> Unit,
    private val sleep: suspend (Long) -> Unit,
    private val pollMs: Long = 3000L,
    private val maxPolls: Int = 400
) {
    suspend fun run(owner: String, task: String, runId: String): CloudOutcome {
        val d = api.dispatch(owner, task, runId)
        if (!d.ok) {
            progress("Cloud: failed to start")
            return CloudOutcome.Failed(d.message, "")
        }
        progress("Cloud: queued — sent to GitHub Actions")
        var run: CloudRunRef? = null
        var lastState = ""
        var done = false
        for (i in 0 until maxPolls) {
            sleep(pollMs)
            run = api.findRun(owner, runId)
            if (run == null) {
                if (lastState != "waiting") {
                    lastState = "waiting"
                    progress("Cloud: queued — waiting for a runner")
                }
                continue
            }
            if (run.status == "completed") {
                done = true
                break
            }
            val label = if (run.status == "in_progress") "Cloud: running on the Linux box" else "Cloud: queued"
            if (label != lastState) {
                lastState = label
                progress(label)
            }
            if (run.id <= 0) break
        }
        val finished = run
        if (!done || finished == null) {
            progress("Cloud: failed")
            return CloudOutcome.Failed("The cloud task did not finish in time. Check the run in GitHub Actions.", "")
        }
        val okConclusion = finished.conclusion == "success"
        if (!okConclusion) {
            progress("Cloud: failed")
            var tail = ""
            try {
                val logs = api.downloadLogsZip(owner, finished.id)
                if (logs.first in 200..299) tail = CloudArtifacts.logTail(logs.second)
                else tail = "The log download failed (HTTP ${logs.first})."
            } catch (e: Exception) {
                tail = "The log download failed: ${e.message ?: "unknown error"}"
            }
            return CloudOutcome.Failed("The cloud task finished with state: ${finished.conclusion.ifBlank { "failed" }}.", tail)
        }
        progress("Cloud: done — downloading the result")
        val art = api.artifacts(owner, finished.id, runId)
            ?: return CloudOutcome.Failed("The task finished, but no result artifact was uploaded.", "")
        val zip = api.downloadArtifactZip(owner, art.id)
        if (zip.first !in 200..299) {
            return CloudOutcome.Failed("The result artifact could not be downloaded (HTTP ${zip.first}).", "")
        }
        val (text, names) = CloudArtifacts.readResult(zip.second)
        if (text.isBlank()) return CloudOutcome.Failed("The result artifact was empty.", "")
        val saved = save("cloud-$runId.txt", text)
        if (!saved.ok) return CloudOutcome.Failed(saved.message, "")
        return CloudOutcome.Done(text, saved.file, saved.message)
    }
}

// =====================================================================================
// Local record of the last cloud runs (SharedPreferences, Normal mode only)
// =====================================================================================

data class CloudRunRecord(
    val runId: String,
    val task: String,
    val state: String,
    val time: Long,
    val file: String
)

class CloudPrefs(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("rook_cloud", android.content.Context.MODE_PRIVATE)

    fun runs(): List<CloudRunRecord> {
        val out = mutableListOf<CloudRunRecord>()
        val raw = prefs.getString("runs", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(CloudRunRecord(o.optString("runId"), o.optString("task"), o.optString("state"), o.optLong("time"), o.optString("file")))
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun addRun(r: CloudRunRecord) {
        val all = (listOf(r) + runs()).distinctBy { it.runId }.take(5)
        val arr = JSONArray()
        for (x in all) {
            arr.put(JSONObject().apply {
                put("runId", x.runId)
                put("task", x.task)
                put("state", x.state)
                put("time", x.time)
                put("file", x.file)
            })
        }
        prefs.edit().putString("runs", arr.toString()).apply()
    }
}

object CloudStore {
    @Volatile
    var prefs: CloudPrefs? = null

    fun runs(incognito: Boolean): List<CloudRunRecord> = if (incognito) emptyList() else prefs?.runs().orEmpty()

    fun add(rec: CloudRunRecord, incognito: Boolean) {
        if (!incognito) prefs?.addRun(rec)
    }
}

/** Lets the chat show one cloud progress line at a time. */
object CloudBridge {
    @Volatile
    var progress: ((String) -> Unit)? = null

    /** Plain chat line for a cloud failure (shows the last log lines even if the model does not repeat them). */
    @Volatile
    var notice: ((String) -> Unit)? = null
}

/** Cloud tool backend. RealCloudOps uses CloudApi; tests inject a fake. */
interface CloudOps {
    suspend fun run(task: String, progress: suspend (String) -> Unit): CloudOutcome
}

class RealCloudOps(
    private val files: FileStore,
    private val isIncognito: () -> Boolean,
    private val onFileMade: (java.io.File) -> Unit
) : CloudOps {
    override suspend fun run(task: String, progress: suspend (String) -> Unit): CloudOutcome {
        val token = GitHubSession.token()
            ?: return CloudOutcome.Failed(CloudRules.NOT_CONNECTED_LINE, "")
        val api = CloudApi(token)
        val scopes = api.userScopes()
        if (scopes is ScopesResult.Err) return CloudOutcome.Failed(scopes.message, "")
        val user = (scopes as ScopesResult.Ok).user
        if (!CloudRules.hasCloudScopes(user.scopes)) return CloudOutcome.Failed(CloudRules.SCOPE_LINE, "")
        val runId = CloudRules.newRunId()
        val runner = CloudRunner(
            api = api,
            save = { name, text -> files.makeFile(name, "txt", text) },
            progress = progress,
            sleep = { kotlinx.coroutines.delay(it) }
        )
        val outcome = runner.run(user.login, task, runId)
        val rec = CloudRunRecord(
            runId = runId,
            task = task.take(80),
            state = if (outcome is CloudOutcome.Done) "done" else "failed",
            time = System.currentTimeMillis(),
            file = (outcome as? CloudOutcome.Done)?.savedFile?.name.orEmpty()
        )
        CloudStore.add(rec, isIncognito())
        if (outcome is CloudOutcome.Done) outcome.savedFile?.let { onFileMade(it) }
        return outcome
    }
}
