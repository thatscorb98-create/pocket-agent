package com.corbin.pocketagent

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Shared sync store: one JSON file per kind, plain on disk, encrypted before upload. */
object SyncRules {
    const val REPO_NAME = "pocket-agent-sync"
    const val OWNER_DESCRIPTION = "Rook shared memory"
    const val REMOTE_DIR = "store"
    const val MESSAGE_BAD_NETWORK = "Sync will retry when the network is back."
    const val NOT_SIGNED_IN = "Not signed in to GitHub"
    const val LAST_SYNC_NEVER = "Last sync: never"
    const val SYNC_OFF_ABLITERATED = "Sync is off in Abliterated mode."
    const val INTERVAL_MS = 60_000L
    const val RETRY_MS = 15_000L
    const val MAX_PUSH_TRIES = 3
    const val FALLBACK_KEY = "rook-sync-key-v1-4f8a2c91d7b35e60" // used when the build secret is absent

    /** One file per kind, in this order. */
    val KINDS = listOf("chats", "messages", "memory", "bots", "skills", "tasks", "files", "library")

    fun localName(kind: String): String = "$kind.json"
    fun remotePath(kind: String): String = "$REMOTE_DIR/$kind.json.enc"
    /** Reserved laptop-control records live in the tasks kind, not in user tasks. */
    fun isControlRecord(id: String): Boolean = id.startsWith("ctl-")
    /** Reserved bot-delegation records live in the tasks kind too, never in user tasks. */
    fun isDelegationRecord(id: String): Boolean = id.startsWith("dlg-")
    /** Reserved Local Reach Workshop record lives in the tasks kind, never in user tasks. */
    const val LRW_RECORD_ID = "lrw-workspace"
    fun isLrwRecord(id: String): Boolean = id == LRW_RECORD_ID
    /** Reserved Rook own-email record shares the phone's address with desktop. */
    const val OWN_EMAIL_RECORD_ID = "settings-own-email"
    fun isOwnEmailRecord(id: String): Boolean = id == OWN_EMAIL_RECORD_ID
    fun isReservedTaskRecord(id: String): Boolean = isControlRecord(id) || isDelegationRecord(id) || isLrwRecord(id) || isOwnEmailRecord(id)
    fun recordId(deviceId: String, kind: String, localId: String): String = "$deviceId-$kind-$localId"
    fun chatRecordId(botId: Long): String = "chat-bot-$botId"
    fun rookBotRecordId(): String = "bot-${BotRules.ROOK_ID}"

    fun statusLine(lastSyncAt: Long, signedIn: Boolean, now: Long = System.currentTimeMillis()): String {
        if (!signedIn) return NOT_SIGNED_IN
        if (lastSyncAt <= 0) return LAST_SYNC_NEVER
        val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        return "Last sync: " + fmt.format(Date(lastSyncAt))
    }
}

/** One record in a kind file. `deleted` is a tombstone and is never dropped. */
data class SyncRecord(
    val id: String,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val data: JSONObject = JSONObject()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("updatedAt", updatedAt)
        put("deleted", deleted)
        put("data", data)
    }

    fun canonical(): String = JSONObject().apply {
        put("id", id)
        put("updatedAt", updatedAt)
        put("deleted", deleted)
        put("data", SyncJson.canonicalObject(data))
    }.toString()

    companion object {
        fun fromJson(o: JSONObject): SyncRecord = SyncRecord(
            id = o.optString("id"),
            updatedAt = o.optLong("updatedAt"),
            deleted = o.optBoolean("deleted", false),
            data = o.optJSONObject("data") ?: JSONObject()
        )
    }
}

/** Canonical JSON text so two clients compare and hash the same bytes. */
object SyncJson {
    fun canonicalObject(o: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = o.keys().asSequence().toList().sorted()
        for (k in keys) {
            val v = o.opt(k)
            out.put(k, if (v is JSONObject) canonicalObject(v) else v)
        }
        return out
    }

    fun canonicalRecords(kind: String, records: Collection<SyncRecord>): String {
        val arr = JSONArray()
        for (r in records.sortedBy { it.id }) arr.put(r.toJson())
        return JSONObject().apply {
            put("version", 1)
            put("kind", kind)
            put("records", arr)
        }.toString()
    }

    fun parseRecords(expectedKind: String, plain: String): List<SyncRecord> {
        val o = JSONObject(plain)
        val k = o.optString("kind")
        if (k.isNotEmpty() && k != expectedKind) throw IllegalArgumentException("Wrong kind $k for $expectedKind")
        val arr = o.optJSONArray("records") ?: JSONArray()
        val out = mutableListOf<SyncRecord>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val rec = SyncRecord.fromJson(r)
            if (rec.id.isNotEmpty()) out.add(rec)
        }
        return out
    }

    fun sha256(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Last-write-wins by updated-at stamp. Deleted records stay as tombstones.
 * Records missing on one side are kept (union), so a record the other device changed
 * since the last pull is never dropped. Equal stamps resolve the same way on both sides:
 * a tombstone wins, then the larger canonical text wins.
 */
object SyncMerge {
    fun merge(local: List<SyncRecord>, remote: List<SyncRecord>): List<SyncRecord> {
        val byId = LinkedHashMap<String, SyncRecord>()
        for (r in local) byId[r.id] = r
        for (r in remote) {
            val cur = byId[r.id]
            byId[r.id] = if (cur == null) r else winner(cur, r)
        }
        return byId.values.sortedBy { it.id }
    }

    fun winner(a: SyncRecord, b: SyncRecord): SyncRecord {
        if (a.updatedAt != b.updatedAt) return if (a.updatedAt > b.updatedAt) a else b
        if (a.deleted != b.deleted) return if (a.deleted) a else b
        val ca = a.canonical()
        val cb = b.canonical()
        return if (ca >= cb) a else b
    }

    /** True when the merged record came from remote and differs from what local had before. */
    fun remoteWon(previousLocal: SyncRecord?, merged: SyncRecord, remote: SyncRecord?): Boolean {
        if (remote == null || remote.canonical() != merged.canonical()) return false
        return previousLocal == null || previousLocal.canonical() != merged.canonical()
    }
}

/** AES-GCM with a 256-bit key made from the baked build key. Format: R1:<base64 iv+ciphertext>. */
object SyncCrypto {
    private const val PREFIX = "R1:"
    private const val IV_BYTES = 12

    private fun keyBytes(key: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))

    fun encrypt(plain: String, key: String): String {
        val iv = ByteArray(IV_BYTES)
        SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes(key), "AES"), GCMParameterSpec(128, iv))
        val enc = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val all = ByteArray(iv.size + enc.size)
        System.arraycopy(iv, 0, all, 0, iv.size)
        System.arraycopy(enc, 0, all, iv.size, enc.size)
        return PREFIX + Base64.getEncoder().encodeToString(all)
    }

    fun decrypt(text: String, key: String): String {
        if (!text.startsWith(PREFIX)) throw IllegalArgumentException("Not a Rook sync file")
        val all = Base64.getDecoder().decode(text.removePrefix(PREFIX).trim())
        if (all.size <= IV_BYTES) throw IllegalArgumentException("Sync file is too short")
        val iv = all.copyOfRange(0, IV_BYTES)
        val enc = all.copyOfRange(IV_BYTES, all.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes(key), "AES"), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(enc), Charsets.UTF_8)
    }
}

/** Local plain JSON files plus this device's record-id map. */
class SyncStore(val dir: File) {
    fun file(kind: String): File = File(dir, SyncRules.localName(kind))

    fun read(kind: String): List<SyncRecord> {
        val f = file(kind)
        if (!f.isFile) return emptyList()
        return try { SyncJson.parseRecords(kind, f.readText(Charsets.UTF_8)) } catch (e: Exception) { emptyList() }
    }

    fun write(kind: String, records: List<SyncRecord>) {
        dir.mkdirs()
        file(kind).writeText(SyncJson.canonicalRecords(kind, records), Charsets.UTF_8)
    }

    fun writeIfMissing(kind: String) {
        if (!file(kind).isFile) write(kind, emptyList())
    }

    fun readIds(): JSONObject {
        val f = File(dir, "ids.json")
        if (!f.isFile) return JSONObject().put("forward", JSONObject()).put("reverse", JSONObject())
        return try { JSONObject(f.readText(Charsets.UTF_8)) } catch (e: Exception) {
            JSONObject().put("forward", JSONObject()).put("reverse", JSONObject())
        }
    }

    fun writeIds(ids: JSONObject) {
        dir.mkdirs()
        File(dir, "ids.json").writeText(ids.toString(), Charsets.UTF_8)
    }

    fun hash(kind: String, records: List<SyncRecord>): String = SyncJson.sha256(SyncJson.canonicalRecords(kind, records))
}

/** Mapping between local row ids and sync record ids. Stored only on this device. */
class SyncIds(private val raw: JSONObject) {
    private val forward: JSONObject get() = raw.optJSONObject("forward") ?: JSONObject().also { raw.put("forward", it) }
    private val reverse: JSONObject get() = raw.optJSONObject("reverse") ?: JSONObject().also { raw.put("reverse", it) }

    fun recordFor(kind: String, localId: String): String? = forward.optString("$kind|$localId").takeIf { it.isNotEmpty() }
    fun localFor(kind: String, recordId: String): String? = reverse.optString("$kind|$recordId").takeIf { it.isNotEmpty() }

    fun set(kind: String, localId: String, recordId: String) {
        forward.put("$kind|$localId", recordId)
        reverse.put("$kind|$recordId", localId)
    }

    fun localIds(kind: String): List<String> {
        val out = mutableListOf<String>()
        val it = forward.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k.startsWith("$kind|")) out.add(k.removePrefix("$kind|"))
        }
        return out
    }

    fun raw(): JSONObject = raw
}

// =====================================================================================
// Remote: GitHub private repo pocket-agent-sync, encrypted files under store/
// =====================================================================================

sealed class RemoteResult<out T> {
    data class Ok<T>(val value: T) : RemoteResult<T>()
    data class Conflict(val message: String) : RemoteResult<Nothing>()
    data class Failed(val message: String) : RemoteResult<Nothing>()
}

data class RemoteFile(val plain: String, val sha: String)

interface SyncRemote {
    /** Finds the signed-in login and makes the private repo if it is missing. Returns owner login. */
    fun ensureRepo(): RemoteResult<String>
    fun getFile(path: String): RemoteResult<RemoteFile?>
    fun putFile(path: String, encrypted: String, sha: String?, message: String): RemoteResult<Unit>
}

/** Real GitHub backend. Token comes from the existing GitHub connector; no new sign-in screen. */
class GitHubSyncRemote(
    private val token: String,
    private val base: String = GitHubSession.apiBase,
    private val http: GitHubHttp? = null
) : SyncRemote {
    private val transport: GitHubHttp = http ?: GitHubHttp { m, u, b ->
        HttpX.call(
            m, u,
            mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
                "User-Agent" to "Rook/1.11.0",
                "Content-Type" to "application/json"
            ),
            b
        )
    }
    private var owner: String = ""

    private fun err(r: HttpX.Res): String {
        if (r.code == 0) return SyncRules.MESSAGE_BAD_NETWORK
        val msg = try { JSONObject(r.body).optString("message") } catch (e: Exception) { "" }
        return "GitHub error ${r.code}: " + (msg.ifEmpty { r.body }).replace(Regex("\\s+"), " ").take(160)
    }

    private fun login(): String {
        val saved = GitHubSession.store?.login().orEmpty()
        if (saved.isNotBlank()) return saved
        val r = transport.call("GET", "$base/user", null)
        if (r.code !in 200..299) return ""
        return try { JSONObject(r.body).optString("login") } catch (e: Exception) { "" }
    }

    override fun ensureRepo(): RemoteResult<String> {
        if (owner.isNotBlank()) return RemoteResult.Ok(owner)
        val login = login()
        if (login.isBlank()) return RemoteResult.Failed("GitHub login is not known. Reconnect GitHub in Connectors.")
        val repoUrl = "$base/repos/$login/${SyncRules.REPO_NAME}"
        val get = transport.call("GET", repoUrl, null)
        if (get.code == 200) {
            owner = login
            return RemoteResult.Ok(owner)
        }
        if (get.code != 404) return RemoteResult.Failed(err(get))
        val body = JSONObject().apply {
            put("name", SyncRules.REPO_NAME)
            put("private", true)
            put("description", "Rook shared memory (encrypted). Owned by the Rook app.")
            put("auto_init", true)
        }.toString()
        val r = transport.call("POST", "$base/user/repos", body)
        if (r.code !in 200..299) return RemoteResult.Failed(err(r))
        owner = login
        return RemoteResult.Ok(owner)
    }

    override fun getFile(path: String): RemoteResult<RemoteFile?> {
        if (owner.isBlank()) return RemoteResult.Failed("The sync repo is not ready.")
        val r = transport.call("GET", "$base/repos/$owner/${SyncRules.REPO_NAME}/contents/$path", null)
        if (r.code == 404) return RemoteResult.Ok(null)
        if (r.code !in 200..299) return RemoteResult.Failed(err(r))
        return try {
            val o = JSONObject(r.body)
            if (o.optString("type") != "file") return RemoteResult.Failed("Sync path is not a file: $path")
            val b64 = o.optString("content").replace("\n", "")
            val plain = String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
            RemoteResult.Ok(RemoteFile(plain, o.optString("sha")))
        } catch (e: Exception) {
            RemoteResult.Failed("GitHub sent a sync file Rook could not read.")
        }
    }

    override fun putFile(path: String, encrypted: String, sha: String?, message: String): RemoteResult<Unit> {
        if (owner.isBlank()) return RemoteResult.Failed("The sync repo is not ready.")
        val body = JSONObject().apply {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(encrypted.toByteArray(Charsets.UTF_8)))
            if (!sha.isNullOrBlank()) put("sha", sha)
        }.toString()
        val r = transport.call("PUT", "$base/repos/$owner/${SyncRules.REPO_NAME}/contents/$path", body)
        if (r.code in 200..299) return RemoteResult.Ok(Unit)
        if (r.code == 409 || r.code == 422) return RemoteResult.Conflict(err(r))
        return RemoteResult.Failed(err(r))
    }
}

sealed class SyncOutcome {
    data class Ok(val pushedKinds: List<String>, val pulledChanges: Boolean) : SyncOutcome()
    data class Failed(val message: String) : SyncOutcome()
}

/**
 * One sync pass: ensure repo, fetch all remote files, export local rows, merge per kind
 * (last-write-wins with tombstones), apply remote winners to local storage, then push changed kinds.
 * Local files are written before the push, so a failed push leaves all local data whole.
 */
class SyncEngine(
    private val store: SyncStore,
    private val remote: SyncRemote,
    private val key: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val deviceId: String = "device",
    private val mirror: SyncDbMirror? = null
) {
    fun syncOnce(): SyncOutcome {
        var lastConflict = ""
        for (attempt in 0 until SyncRules.MAX_PUSH_TRIES) {
            val ensured = remote.ensureRepo()
            if (ensured is RemoteResult.Failed) return SyncOutcome.Failed(ensured.message)
            if (ensured is RemoteResult.Conflict) return SyncOutcome.Failed(ensured.message)

            // Read every remote file first so a network error changes nothing local.
            val remotePlain = HashMap<String, String?>()
            val remoteSha = HashMap<String, String?>()
            for (kind in SyncRules.KINDS) {
                when (val g = remote.getFile(SyncRules.remotePath(kind))) {
                    is RemoteResult.Failed -> return SyncOutcome.Failed(g.message)
                    is RemoteResult.Conflict -> return SyncOutcome.Failed(g.message)
                    is RemoteResult.Ok -> {
                        val f = g.value
                        if (f == null) {
                            remotePlain[kind] = null
                            remoteSha[kind] = null
                        } else {
                            val plain = try {
                                SyncCrypto.decrypt(f.plain, key)
                            } catch (e: Exception) {
                                return SyncOutcome.Failed("The remote sync file for $kind could not be decrypted.")
                            }
                            // Validate before any merge so corrupt remote files are not overwritten.
                            val records = try { SyncJson.parseRecords(kind, plain) } catch (e: Exception) {
                                return SyncOutcome.Failed("The remote sync file for $kind is not valid JSON.")
                            }
                            remotePlain[kind] = SyncJson.canonicalRecords(kind, records)
                            remoteSha[kind] = f.sha
                        }
                    }
                }
            }

            val now = clock()
            if (mirror != null) {
                store.dir.mkdirs()
                for (kind in SyncRules.KINDS) store.writeIfMissing(kind)
                mirror.export(store, deviceId, now)
            }

            val ids = SyncIds(store.readIds())
            val mergedAll = LinkedHashMap<String, List<SyncRecord>>()
            var pulledChanges = false
            for (kind in SyncRules.KINDS) {
                val local = store.read(kind)
                val previous = local.associateBy { it.id }
                val remoteRecs = remotePlain[kind]?.let { SyncJson.parseRecords(kind, it) }.orEmpty()
                val merged = SyncMerge.merge(local, remoteRecs)
                val remoteById = remoteRecs.associateBy { it.id }
                if (mirror != null) {
                    for (rec in merged) {
                        val prev = previous[rec.id]
                        if (SyncMerge.remoteWon(prev, rec, remoteById[rec.id])) {
                            mirror.apply(kind, rec, ids)
                            pulledChanges = true
                        }
                    }
                }
                if (mirror != null && pulledChanges) store.writeIds(ids.raw())
                store.write(kind, merged)
                mergedAll[kind] = merged
            }

            val toPush = mutableListOf<String>()
            for (kind in SyncRules.KINDS) {
                val mergedPlain = SyncJson.canonicalRecords(kind, mergedAll[kind].orEmpty())
                if (remotePlain[kind] == null || remotePlain[kind] != mergedPlain) toPush.add(kind)
            }
            if (toPush.isEmpty()) return SyncOutcome.Ok(emptyList(), pulledChanges)

            var conflict = false
            for (kind in toPush) {
                val plain = SyncJson.canonicalRecords(kind, mergedAll[kind].orEmpty())
                val enc = SyncCrypto.encrypt(plain, key)
                when (val put = remote.putFile(SyncRules.remotePath(kind), enc, remoteSha[kind], "Rook sync: $kind")) {
                    is RemoteResult.Ok -> Unit
                    is RemoteResult.Conflict -> {
                        lastConflict = put.message
                        conflict = true
                        break
                    }
                    is RemoteResult.Failed -> return SyncOutcome.Failed(put.message)
                }
            }
            if (!conflict) return SyncOutcome.Ok(toPush, pulledChanges)
            // 409/422 means the other device pushed first. Pull again and merge, never overwrite.
        }
        return SyncOutcome.Failed("Sync conflicted too many times: $lastConflict")
    }
}

// =====================================================================================
// Phone database mirror: SQLite <-> sync records
// =====================================================================================

data class SyncFactRow(val id: Long, val botId: Long, val text: String, val source: String, val learnedAt: Long)
data class SyncTaskRow(val id: Long, val botId: Long, val text: String, val status: String, val done: String, val updatedAt: Long)
data class SyncMessageRow(val id: Long, val botId: Long, val role: String, val content: String, val createdAt: Long)
data class SyncBotRow(val id: Long, val name: String, val job: String, val color: String, val archived: Boolean, val createdAt: Long)
data class SyncSkillRow(val id: Long, val botId: Long, val name: String, val whenToUse: String, val steps: String, val createdAt: Long, val updatedAt: Long)
data class SyncFileRow(val name: String, val botId: Long, val createdAt: Long)
data class SyncLibraryRow(val id: Long, val botId: Long, val kind: String, val title: String, val ref: String, val preview: String, val createdAt: Long, val pinned: Boolean, val updatedAt: Long)

class SyncDbMirror(private val db: MemoryDb) {
    private fun upsert(records: MutableMap<String, SyncRecord>, kind: String, id: String, data: JSONObject, rowStamp: Long, now: Long) {
        val existing = records[id]
        val canon = SyncJson.canonicalObject(data).toString()
        if (existing == null) {
            records[id] = SyncRecord(id, rowStamp.coerceAtLeast(1L), false, JSONObject(canon))
        } else if (existing.deleted || existing.data.toString() != canon) {
            if (!existing.deleted && SyncJson.canonicalObject(existing.data).toString() == canon) return
            val stamp = maxOf(now, existing.updatedAt + 1)
            records[id] = SyncRecord(id, stamp, false, JSONObject(canon))
        }
    }

    private fun sweep(records: MutableMap<String, SyncRecord>, kind: String, ids: SyncIds, present: Set<String>, now: Long) {
        for (localId in ids.localIds(kind)) {
            if (localId in present) continue
            val recId = ids.recordFor(kind, localId) ?: continue
            val existing = records[recId] ?: continue
            if (existing.deleted) continue
            records[recId] = SyncRecord(recId, maxOf(now, existing.updatedAt + 1), true, JSONObject())
        }
    }

    /** Reads the phone's Normal-mode tables and writes changes into the local sync files. */
    fun export(store: SyncStore, deviceId: String, now: Long) {
        val ids = SyncIds(store.readIds())
        for (kind in SyncRules.KINDS) {
            val records = store.read(kind).associateBy { it.id }.toMutableMap()
            when (kind) {
                "memory" -> {
                    val rows = db.syncFactRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString()
                        present.add(localId)
                        val recId = ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        val data = JSONObject().apply {
                            put("botId", r.botId); put("text", r.text); put("source", r.source); put("learnedAt", r.learnedAt)
                        }
                        upsert(records, kind, recId, data, r.learnedAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "tasks" -> {
                    // Reserved ctl- and dlg- records already in the store are kept untouched by sweep.
                    val rows = db.syncTaskRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString(); present.add(localId)
                        val recId = ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        val data = JSONObject().apply {
                            put("botId", r.botId); put("text", r.text); put("status", r.status); put("done", r.done); put("updatedAt", r.updatedAt)
                        }
                        upsert(records, kind, recId, data, r.updatedAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "messages" -> {
                    val rows = db.syncMessageRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString(); present.add(localId)
                        val recId = ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        val data = JSONObject().apply {
                            put("botId", r.botId); put("role", r.role); put("content", r.content); put("createdAt", r.createdAt)
                        }
                        upsert(records, kind, recId, data, r.createdAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "bots" -> {
                    val rows = db.syncBotRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString(); present.add(localId)
                        val recId = if (r.id == BotRules.ROOK_ID) SyncRules.rookBotRecordId()
                            else ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        if (r.id == BotRules.ROOK_ID) ids.set(kind, localId, recId)
                        val data = JSONObject().apply {
                            put("name", r.name); put("job", r.job); put("color", r.color); put("archived", r.archived); put("createdAt", r.createdAt)
                        }
                        upsert(records, kind, recId, data, r.createdAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "skills" -> {
                    val rows = db.syncSkillRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString(); present.add(localId)
                        val recId = ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        val data = JSONObject().apply {
                            put("botId", r.botId); put("name", r.name); put("whenToUse", r.whenToUse)
                            put("steps", r.steps); put("createdAt", r.createdAt); put("updatedAt", r.updatedAt)
                        }
                        upsert(records, kind, recId, data, r.updatedAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "files" -> {
                    val rows = db.syncFileRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        present.add(r.name)
                        val recId = ids.recordFor(kind, r.name) ?: SyncRules.recordId(deviceId, kind, r.name).also { ids.set(kind, r.name, it) }
                        val data = JSONObject().apply {
                            put("name", r.name); put("botId", r.botId); put("createdAt", r.createdAt)
                        }
                        upsert(records, kind, recId, data, r.createdAt, now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "library" -> {
                    val rows = db.syncLibraryRows()
                    val present = HashSet<String>()
                    for (r in rows) {
                        val localId = r.id.toString(); present.add(localId)
                        val recId = ids.recordFor(kind, localId) ?: SyncRules.recordId(deviceId, kind, localId).also { ids.set(kind, localId, it) }
                        val data = JSONObject().apply {
                            put("botId", r.botId); put("kind", r.kind); put("title", r.title); put("ref", r.ref); put("preview", r.preview)
                            put("createdAt", r.createdAt); put("pinned", r.pinned); put("updatedAt", r.updatedAt)
                        }
                        upsert(records, kind, recId, data, r.updatedAt.coerceAtLeast(r.createdAt), now)
                    }
                    sweep(records, kind, ids, present, now)
                }
                "chats" -> {
                    // One chat record per bot: its newest user message is the title.
                    val bots = db.syncBotRows()
                    val msgs = db.syncMessageRows()
                    for (b in bots) {
                        val botMsgs = msgs.filter { it.botId == b.id }
                        val lastUser = botMsgs.lastOrNull { it.role == "user" }
                        val updated = maxOf(b.createdAt, botMsgs.maxOfOrNull { it.createdAt } ?: 0L)
                        val recId = SyncRules.chatRecordId(b.id)
                        val data = JSONObject().apply {
                            put("botId", b.id); put("title", (lastUser?.content ?: b.name).take(80)); put("updatedAt", updated)
                        }
                        upsert(records, kind, recId, data, updated, now)
                    }
                }
            }
            store.write(kind, records.values.toList())
        }
        store.writeIds(ids.raw())
    }

    /** Puts a remote winning record into the phone tables. Messages/chats update the chat history. */
    fun apply(kind: String, rec: SyncRecord, ids: SyncIds) {
        val d = rec.data
        when (kind) {
            "memory" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { db.syncFactDelete(it) }
                    return
                }
                val botId = d.optLong("botId", BotRules.ROOK_ID)
                val text = d.optString("text"); val source = d.optString("source"); val at = d.optLong("learnedAt", rec.updatedAt)
                if (text.isBlank()) return
                val old = localId?.toLongOrNull()
                if (old != null && db.syncFactUpdate(old, botId, text, source, at)) {
                    ids.set(kind, old.toString(), rec.id)
                } else {
                    val id = db.addFactFor(botId, text, source, at)
                    ids.set(kind, id.toString(), rec.id)
                }
            }
            "tasks" -> {
                if (SyncRules.isReservedTaskRecord(rec.id)) return
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { db.syncTaskDelete(it) }
                    return
                }
                val botId = d.optLong("botId", BotRules.ROOK_ID)
                val text = d.optString("text"); val status = d.optString("status", TaskStatus.OPEN)
                val done = d.optString("done"); val at = d.optLong("updatedAt", rec.updatedAt)
                if (text.isBlank()) return
                val old = localId?.toLongOrNull()
                if (old != null && db.syncTaskUpdate(old, botId, text, status, done, at)) {
                    ids.set(kind, old.toString(), rec.id)
                } else {
                    val id = db.syncTaskAdd(botId, text, status, done, at)
                    ids.set(kind, id.toString(), rec.id)
                }
            }
            "messages" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { db.syncMessageDelete(it) }
                    return
                }
                if (localId != null && localId.toLongOrNull()?.let { db.syncMessageExists(it) } == true) return
                val botId = d.optLong("botId", BotRules.ROOK_ID)
                val role = d.optString("role", "user"); val content = d.optString("content")
                val at = d.optLong("createdAt", rec.updatedAt)
                if (content.isEmpty()) return
                val id = db.syncMessageAdd(botId, role, content, at)
                ids.set(kind, id.toString(), rec.id)
            }
            "bots" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { if (it != BotRules.ROOK_ID) db.syncBotDelete(it) }
                    return
                }
                val name = d.optString("name"); if (name.isBlank()) return
                val job = d.optString("job"); val color = d.optString("color", "blue")
                val archived = d.optBoolean("archived", false); val at = d.optLong("createdAt", rec.updatedAt)
                val old = localId?.toLongOrNull()
                if (old != null && db.syncBotUpdate(old, name, job, color, archived)) {
                    ids.set(kind, old.toString(), rec.id)
                } else {
                    val id = db.syncBotAdd(name, job, color, archived, at)
                    ids.set(kind, id.toString(), rec.id)
                }
            }
            "skills" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { db.deleteSkill(it) }
                    return
                }
                val name = d.optString("name"); if (name.isBlank()) return
                val botId = d.optLong("botId", BotRules.ROOK_ID)
                val whenToUse = d.optString("whenToUse"); val steps = d.optString("steps")
                val created = d.optLong("createdAt", rec.updatedAt); val updated = d.optLong("updatedAt", rec.updatedAt)
                val old = localId?.toLongOrNull()
                if (old != null && db.syncSkillUpdate(old, botId, name, whenToUse, steps, created, updated)) {
                    ids.set(kind, old.toString(), rec.id)
                } else {
                    val id = db.syncSkillAdd(botId, name, whenToUse, steps, created, updated)
                    ids.set(kind, id.toString(), rec.id)
                }
            }
            "files" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.let { db.syncFileDelete(it) }
                    return
                }
                val name = d.optString("name"); if (name.isBlank()) return
                db.recordFile(name, d.optLong("botId", BotRules.ROOK_ID), d.optLong("createdAt", rec.updatedAt))
                ids.set(kind, name, rec.id)
            }
            "library" -> {
                val localId = ids.localFor(kind, rec.id)
                if (rec.deleted) {
                    localId?.toLongOrNull()?.let { db.deleteLibrary(it) }
                    return
                }
                val kindName = d.optString("kind", LibraryRules.FILE)
                val title = d.optString("title"); if (title.isBlank()) return
                val botId = d.optLong("botId", BotRules.ROOK_ID)
                val ref = d.optString("ref"); val preview = d.optString("preview")
                val created = d.optLong("createdAt", rec.updatedAt); val pinned = d.optBoolean("pinned", false)
                val updated = d.optLong("updatedAt", rec.updatedAt)
                val old = localId?.toLongOrNull()
                if (old != null && db.syncLibraryUpdate(old, botId, kindName, title, ref, preview, created, pinned, updated)) {
                    ids.set(kind, old.toString(), rec.id)
                } else {
                    val id = db.syncLibraryAdd(botId, kindName, title, ref, preview, created, pinned, updated)
                    ids.set(kind, id.toString(), rec.id)
                }
            }
            // chats records are metadata for the laptop; the message records fill the chat history here.
        }
    }
}

// =====================================================================================
// App service: quiet background sync, status line, retry
// =====================================================================================

class SyncPrefs(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("rook_sync", Context.MODE_PRIVATE)

    fun lastSyncAt(): Long = prefs.getLong("last_sync_at", 0L)
    fun setLastSyncAt(at: Long) { prefs.edit().putLong("last_sync_at", at).apply() }

    /** Stable id for this install, used so two phones/laptops never invent the same record id. */
    fun deviceId(): String {
        val cur = prefs.getString("device_id", "") ?: ""
        if (cur.isNotBlank()) return cur
        val id = "d" + UUID.randomUUID().toString().replace("-", "").take(10)
        prefs.edit().putString("device_id", id).apply()
        return id
    }
}

/** Hooks called when Normal data is saved or deleted so the next sync pushes it. */
object SyncHooks {
    @Volatile
    var onLocalChange: (() -> Unit)? = null

    fun saved() {
        try { onLocalChange?.invoke() } catch (e: Exception) { }
    }
}

object SyncManager {
    @Volatile private var prefs: SyncPrefs? = null
    @Volatile private var store: SyncStore? = null
    @Volatile private var mirror: SyncDbMirror? = null
    @Volatile private var incognito: () -> Boolean = { false }
    @Volatile var onPulled: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    @Volatile private var retryJob: Job? = null
    @Volatile private var queued: Job? = null
    @Volatile private var lastFailed: Boolean = false

    fun setup(context: Context, db: MemoryDb, incognito: () -> Boolean) {
        val app = context.applicationContext
        prefs = SyncPrefs(app)
        val dir = File(app.filesDir, "sync")
        store = SyncStore(dir)
        mirror = SyncDbMirror(db)
        this.incognito = incognito
    }

    fun statusLine(context: Context): String {
        val p = prefs ?: SyncPrefs(context)
        val signedIn = !GitHubSession.token().isNullOrBlank()
        return SyncRules.statusLine(p.lastSyncAt(), signedIn)
    }

    fun lastSyncAt(): Long = prefs?.lastSyncAt() ?: 0L

    fun deviceId(): String = prefs?.deviceId() ?: ""

    fun lastSyncFailed(): Boolean = lastFailed

    /** Abliterated never syncs, and a missing GitHub token never syncs. */
    fun maySync(incognito: Boolean, token: String?): Boolean = !incognito && !token.isNullOrBlank()

    /** Called after a finished turn, saved memory, saved bot or saved skill. */
    fun requestSync() {
        if (!maySync(incognito(), GitHubSession.token())) return
        if (queued?.isActive == true) return
        queued = scope.launch {
            delay(400)
            runOne("push")
        }
    }

    /** Pull on open and on the short foreground interval. */
    fun pull() {
        if (!maySync(incognito(), GitHubSession.token())) return
        scope.launch { runOne("pull") }
    }

    /** Settings "Sync now". Runs quietly off the main thread and calls back on the main thread. */
    fun syncNow(onDone: (() -> Unit)? = null) {
        if (!maySync(incognito(), GitHubSession.token())) {
            onDone?.let { scope.launch { kotlinx.coroutines.withContext(Dispatchers.Main) { it() } } }
            return
        }
        scope.launch {
            runOne("now")
            onDone?.let { kotlinx.coroutines.withContext(Dispatchers.Main) { it() } }
        }
    }

    /**
     * Laptop control (v1.12.0): reserved ctl- records in the existing tasks kind.
     * Abliterated never reads or writes them. A missing GitHub token never writes them either.
     */
    suspend fun controlPull(): List<SyncRecord> {
        if (incognito()) return emptyList()
        if (GitHubSession.token().isNullOrBlank()) return emptyList()
        runOne("control")
        if (incognito()) return emptyList()
        val st = store ?: return emptyList()
        return st.read("tasks").filter { SyncRules.isControlRecord(it.id) }
    }

    /** Reads hand-off records stored in the existing tasks kind. Abliterated always sees none. */
    fun delegationRecords(): List<SyncRecord> {
        if (incognito()) return emptyList()
        val st = store ?: return emptyList()
        return st.read("tasks").filter { SyncRules.isDelegationRecord(it.id) && !it.deleted }.sortedBy { it.updatedAt }
    }

    /**
     * Bot delegation (v1.13.0): reserved dlg- records in the existing tasks kind.
     * Abliterated never writes them. The local store is written even before sign-in; sync runs when a token exists.
     */
    suspend fun submitDelegationRecord(record: SyncRecord): Boolean {
        if (!SyncRules.isDelegationRecord(record.id)) return false
        if (incognito()) return false
        val st = store ?: return false
        val wrote = mutex.withLock {
            if (incognito()) false else {
                val map = LinkedHashMap<String, SyncRecord>()
                for (r in st.read("tasks")) map[r.id] = r
                map[record.id] = record
                st.write("tasks", map.values.toList())
                true
            }
        }
        if (!wrote) return false
        if (!GitHubSession.token().isNullOrBlank()) {
            runOne("delegation")
            return !lastFailed
        }
        return true
    }

    /** Reads the synced own-email record as (address, inboxId). Abliterated always sees none. */
    fun ownEmailRecord(): Pair<String, String>? {
        if (incognito()) return null
        val st = store ?: return null
        val rec = st.read("tasks").firstOrNull { SyncRules.isOwnEmailRecord(it.id) && !it.deleted } ?: return null
        val address = rec.data.optString("address").trim()
        if (address.isBlank()) return null
        val inboxId = rec.data.optString("inboxId").trim().ifBlank { address }
        return address to inboxId
    }

    /** Saves Rook's own address into sync and pushes when signed in. Never writes in Abliterated. */
    fun saveOwnEmailRecord(address: String, inboxId: String) {
        if (incognito()) return
        val cleanAddress = address.trim()
        if (cleanAddress.isBlank()) return
        val st = store ?: return
        scope.launch {
            mutex.withLock {
                if (incognito()) return@withLock
                val map = LinkedHashMap<String, SyncRecord>()
                for (r in st.read("tasks")) map[r.id] = r
                val at = System.currentTimeMillis()
                map[SyncRules.OWN_EMAIL_RECORD_ID] = SyncRecord(
                    id = SyncRules.OWN_EMAIL_RECORD_ID,
                    updatedAt = at,
                    deleted = false,
                    data = JSONObject()
                        .put("address", cleanAddress)
                        .put("inboxId", inboxId.trim().ifBlank { cleanAddress })
                        .put("updatedAt", at)
                )
                st.write("tasks", map.values.toList())
            }
            if (!GitHubSession.token().isNullOrBlank()) runOne("email")
        }
    }

    /** Reads the synced Local Reach Workshop record. Abliterated always sees none. */
    fun lrwWorkspaceRecord(): SyncRecord? {
        if (incognito()) return null
        val st = store ?: return null
        return st.read("tasks").firstOrNull { SyncRules.isLrwRecord(it.id) && !it.deleted }
    }

    /**
     * Writes the Local Reach Workshop record to the local sync store, then pushes when signed in.
     * Never writes in Abliterated. A missing token still keeps the local record for a later sync.
     */
    fun queueLrwWorkspace(record: SyncRecord) {
        if (!SyncRules.isLrwRecord(record.id)) return
        if (incognito()) return
        val st = store ?: return
        scope.launch {
            val wrote = mutex.withLock {
                if (incognito()) false else {
                    val map = LinkedHashMap<String, SyncRecord>()
                    for (r in st.read("tasks")) map[r.id] = r
                    map[record.id] = record
                    st.write("tasks", map.values.toList())
                    true
                }
            }
            if (!wrote) return@launch
            if (!GitHubSession.token().isNullOrBlank()) runOne("lrw")
        }
    }

    suspend fun submitControlRecord(record: SyncRecord): Boolean {
        if (incognito()) return false
        if (GitHubSession.token().isNullOrBlank()) return false
        val st = store ?: return false
        val wrote = mutex.withLock {
            if (incognito()) false else {
                val map = LinkedHashMap<String, SyncRecord>()
                for (r in st.read("tasks")) map[r.id] = r
                map[record.id] = record
                st.write("tasks", map.values.toList())
                true
            }
        }
        if (!wrote) return false
        runOne("control")
        return !lastFailed
    }

    private suspend fun runOne(why: String) {
        mutex.withLock {
            val token = GitHubSession.token()
            if (!maySync(incognito(), token) || token == null) return
            val p = prefs ?: return
            val st = store ?: return
            val key = BuildConfig.SYNC_KEY.ifBlank { SyncRules.FALLBACK_KEY }
            val remote = GitHubSyncRemote(token)
            val engine = SyncEngine(st, remote, key, deviceId = p.deviceId(), mirror = mirror)
            val outcome = engine.syncOnce()
            when (outcome) {
                is SyncOutcome.Ok -> {
                    lastFailed = false
                    p.setLastSyncAt(System.currentTimeMillis())
                    if (outcome.pulledChanges) {
                        val cb = onPulled
                        if (cb != null) kotlinx.coroutines.withContext(Dispatchers.Main) { cb() }
                    }
                }
                is SyncOutcome.Failed -> {
                    lastFailed = true
                    scheduleRetry()
                }
            }
        }
    }

    /** One quiet retry after a short delay; the foreground interval keeps trying too. */
    private fun scheduleRetry() {
        if (incognito()) return
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            delay(SyncRules.RETRY_MS)
            // Clear the handle before running so a second failure can schedule the next quiet retry.
            retryJob = null
            runOne("retry")
        }
    }
}
