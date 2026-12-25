package com.corbin.pocketagent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.11.0 shared memory sync: LWW, tombstones, no-loss merge, encryption, failed push and retry. */
class FeaturesV1110Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "unit-test-sync-key"

    private fun rec(id: String, at: Long, text: String = "", deleted: Boolean = false): SyncRecord =
        SyncRecord(id, at, deleted, JSONObject().apply { if (text.isNotEmpty()) put("text", text) })

    private fun seed(store: SyncStore, kind: String, vararg records: SyncRecord) {
        val list = store.read(kind).filter { old -> records.none { it.id == old.id } }.toMutableList()
        list.addAll(records)
        store.write(kind, list)
    }

    private class FakeRemote : SyncRemote {
        val files = HashMap<String, RemoteFile>()
        var failNetwork = false
        var failPut = false
        var conflictNextPut: (() -> Unit)? = null
        var repoCreated = false
        var repoPrivate = false
        var getCount = 0
        var putCount = 0

        override fun ensureRepo(): RemoteResult<String> {
            if (failNetwork) return RemoteResult.Failed("network down")
            repoCreated = true
            return RemoteResult.Ok("corbin")
        }

        override fun getFile(path: String): RemoteResult<RemoteFile?> {
            if (failNetwork) return RemoteResult.Failed("network down")
            getCount++
            return RemoteResult.Ok(files[path])
        }

        override fun putFile(path: String, encrypted: String, sha: String?, message: String): RemoteResult<Unit> {
            if (failNetwork) return RemoteResult.Failed("network down")
            if (failPut) return RemoteResult.Failed("network down")
            val hook = conflictNextPut
            if (hook != null) {
                conflictNextPut = null
                hook()
                return RemoteResult.Conflict("sha mismatch")
            }
            putCount++
            val next = "sha" + (files[path]?.sha?.removePrefix("sha")?.toIntOrNull()?.plus(1) ?: 1)
            files[path] = RemoteFile(encrypted, next)
            return RemoteResult.Ok(Unit)
        }
    }

    @Test
    fun lastWriteWinsByUpdatedAt() {
        val older = rec("m1", 100, "old")
        val newer = rec("m1", 200, "new")
        val merged = SyncMerge.merge(listOf(older), listOf(newer))
        assertEquals(1, merged.size)
        assertEquals("new", merged[0].data.optString("text"))
        assertEquals(200, merged[0].updatedAt)
        val merged2 = SyncMerge.merge(listOf(newer), listOf(older))
        assertEquals("new", merged2[0].data.optString("text"))
    }

    @Test
    fun tombstoneWinsWhenNewerAndStaysInFile() {
        val live = rec("m1", 100, "keep")
        val gone = rec("m1", 300, deleted = true)
        val merged = SyncMerge.merge(listOf(live), listOf(gone))
        assertEquals(1, merged.size)
        assertTrue(merged[0].deleted)
        val back = SyncMerge.merge(listOf(gone), listOf(live))
        assertTrue(back[0].deleted)
        // A tombstone is kept, never dropped from the file.
        val json = SyncJson.canonicalRecords("memory", merged)
        assertTrue(json.contains("\"deleted\":true"))
        val parsed = SyncJson.parseRecords("memory", json)
        assertEquals(1, parsed.size)
        assertTrue(parsed[0].deleted)
    }

    @Test
    fun equalStampTieIsDeterministicAndTombstoneWins() {
        val a = rec("x", 50, "alpha")
        val b = rec("x", 50, "beta")
        assertEquals(SyncMerge.merge(listOf(a), listOf(b))[0].canonical(), SyncMerge.merge(listOf(b), listOf(a))[0].canonical())
        val dead = rec("x", 50, deleted = true)
        assertTrue(SyncMerge.merge(listOf(a), listOf(dead))[0].deleted)
        assertTrue(SyncMerge.merge(listOf(dead), listOf(a))[0].deleted)
    }

    @Test
    fun mergeNeverDropsRecordsChangedOnTheOtherDevice() {
        val local = listOf(rec("a", 100, "from phone"))
        val remote = listOf(rec("b", 90, "from laptop"))
        val merged = SyncMerge.merge(local, remote)
        assertEquals(setOf("a", "b"), merged.map { it.id }.toSet())
        // Same local record older than a remote edit loses only that record, other records stay.
        val merged2 = SyncMerge.merge(listOf(rec("a", 100, "stale"), rec("c", 100, "phone only")), listOf(rec("a", 200, "fresh")))
        assertEquals("fresh", merged2.first { it.id == "a" }.data.optString("text"))
        assertNotNull(merged2.firstOrNull { it.id == "c" })
    }

    @Test
    fun encryptionRoundTripsAndHidesPlainText() {
        val plain = "{\"kind\":\"memory\",\"records\":[{\"id\":\"1\"}]}"
        val enc = SyncCrypto.encrypt(plain, key)
        assertTrue(enc.startsWith("R1:"))
        assertFalse(enc.contains("memory"))
        assertEquals(plain, SyncCrypto.decrypt(enc, key))
        var failed = false
        try { SyncCrypto.decrypt(enc, "wrong-key") } catch (e: Exception) { failed = true }
        assertTrue("wrong key must fail", failed)
        assertTrue(enc != SyncCrypto.encrypt(plain, key)) // fresh IV each time
    }

    @Test
    fun localFilesArePlainJsonOnePerKindAndRemoteIsEncrypted() {
        val dirA = tmp.newFolder("a")
        val remote = FakeRemote()
        val store = SyncStore(dirA)
        val text = "Corbin likes chess and coffee"
        seed(store, "memory", SyncRecord("mem-1", 1000, false, JSONObject().put("text", text)))
        val engine = SyncEngine(store, remote, key, clock = { 2000L }, deviceId = "A")
        assertTrue(engine.syncOnce() is SyncOutcome.Ok)
        for (kind in SyncRules.KINDS) {
            val f = File(dirA, SyncRules.localName(kind))
            assertTrue("plain local $kind.json", f.isFile)
        }
        val localText = File(dirA, "memory.json").readText()
        assertTrue(localText.contains(text))
        val remoteFile = remote.files[SyncRules.remotePath("memory")]
        assertNotNull(remoteFile)
        assertFalse(remoteFile!!.plain.contains(text))
        val decrypted = SyncCrypto.decrypt(remoteFile.plain, key)
        assertTrue(decrypted.contains(text))
    }

    @Test
    fun twoClientsShareChatMemoryDeleteAndKeepBothWrites() {
        val storeA = SyncStore(tmp.newFolder("a"))
        val storeB = SyncStore(tmp.newFolder("b"))
        val remote = FakeRemote()
        var now = 1000L
        val a = SyncEngine(storeA, remote, key, clock = { now }, deviceId = "A")
        val b = SyncEngine(storeB, remote, key, clock = { now }, deviceId = "B")

        // A sends a chat message and saves a memory.
        seed(storeA, "chats", SyncRecord("chat-bot-1", 1001, false, JSONObject().put("title", "Hello from the phone")))
        seed(storeA, "messages", SyncRecord("A-messages-1", 1001, false, JSONObject().put("role", "user").put("content", "Hello from the phone")))
        seed(storeA, "memory", SyncRecord("A-memory-1", 1002, false, JSONObject().put("text", "Corbin bought a laptop")))
        assertTrue(a.syncOnce() is SyncOutcome.Ok)

        // B pulls: the chat and the memory appear on B.
        assertTrue(b.syncOnce() is SyncOutcome.Ok)
        assertTrue(storeB.read("messages").any { it.data.optString("content") == "Hello from the phone" })
        assertTrue(storeB.read("memory").any { it.data.optString("text") == "Corbin bought a laptop" })
        assertTrue(storeB.read("chats").any { it.id == "chat-bot-1" })

        // B deletes the memory: A learns the tombstone and the fact is gone there too.
        now = 2000L
        val before = storeB.read("memory").first { it.id == "A-memory-1" }
        seed(storeB, "memory", SyncRecord(before.id, 2000L, true, JSONObject()))
        assertTrue(b.syncOnce() is SyncOutcome.Ok)
        assertTrue(a.syncOnce() is SyncOutcome.Ok)
        val onA = storeA.read("memory").first { it.id == "A-memory-1" }
        assertTrue("delete arrives as a tombstone", onA.deleted)
        assertTrue(storeA.read("memory").any { it.id == "A-memory-1" })

        // Both write different records before either syncs: no record is lost.
        now = 3000L
        seed(storeA, "memory", SyncRecord("A-memory-2", 3000, false, JSONObject().put("text", "Phone note")))
        seed(storeB, "memory", SyncRecord("B-memory-1", 3001, false, JSONObject().put("text", "Laptop note")))
        assertTrue(a.syncOnce() is SyncOutcome.Ok)
        assertTrue(b.syncOnce() is SyncOutcome.Ok)
        assertTrue(a.syncOnce() is SyncOutcome.Ok)
        val idsA = storeA.read("memory").map { it.id }.toSet()
        val idsB = storeB.read("memory").map { it.id }.toSet()
        assertTrue(idsA.containsAll(setOf("A-memory-1", "A-memory-2", "B-memory-1")))
        assertEquals(idsA, idsB)
        assertEquals("Laptop note", storeA.read("memory").first { it.id == "B-memory-1" }.data.optString("text"))
        assertEquals("Phone note", storeB.read("memory").first { it.id == "A-memory-2" }.data.optString("text"))
    }

    @Test
    fun failedPushLeavesLocalWholeAndRetrySucceeds() {
        val store = SyncStore(tmp.newFolder("a"))
        val remote = FakeRemote()
        seed(store, "memory", SyncRecord("A-memory-1", 1000, false, JSONObject().put("text", "Keep me safe")))
        val engine = SyncEngine(store, remote, key, clock = { 2000L }, deviceId = "A")
        remote.failPut = true
        val out = engine.syncOnce()
        assertTrue(out is SyncOutcome.Failed)
        val kept = store.read("memory")
        assertTrue(kept.any { it.id == "A-memory-1" && it.data.optString("text") == "Keep me safe" })
        assertNull(remote.files[SyncRules.remotePath("memory")])
        // Network comes back; the quiet retry pushes the same record, nothing lost.
        remote.failPut = false
        assertTrue(engine.syncOnce() is SyncOutcome.Ok)
        val storeB = SyncStore(tmp.newFolder("b"))
        val b = SyncEngine(storeB, remote, key, clock = { 3000L }, deviceId = "B")
        assertTrue(b.syncOnce() is SyncOutcome.Ok)
        assertTrue(storeB.read("memory").any { it.data.optString("text") == "Keep me safe" })
        assertTrue(store.read("memory").any { it.id == "A-memory-1" })
    }

    @Test
    fun pushConflictRetriesAndKeepsTheOtherDeviceRecord() {
        val storeA = SyncStore(tmp.newFolder("a"))
        val local = SyncStore(tmp.newFolder("local"))
        val remote = FakeRemote()
        val engineLocal = SyncEngine(local, remote, key, clock = { 1000L }, deviceId = "L")
        seed(local, "memory", SyncRecord("L-memory-1", 1000, false, JSONObject().put("text", "Laptop record")))
        assertTrue(engineLocal.syncOnce() is SyncOutcome.Ok)

        val engine = SyncEngine(storeA, remote, key, clock = { 2000L }, deviceId = "P")
        seed(storeA, "memory", SyncRecord("P-memory-1", 2000, false, JSONObject().put("text", "Phone record")))
        // Another device pushes between our pull and our put: GitHub answers 409.
        remote.conflictNextPut = {
            val path = SyncRules.remotePath("memory")
            val cur = SyncCrypto.decrypt(remote.files[path]!!.plain, key)
            val recs = SyncJson.parseRecords("memory", cur).toMutableList()
            recs.add(SyncRecord("L-memory-2", 2500, false, JSONObject().put("text", "Laptop record two")))
            remote.files[path] = RemoteFile(SyncCrypto.encrypt(SyncJson.canonicalRecords("memory", recs), key), "sha99")
        }
        val out = engine.syncOnce()
        assertTrue(out is SyncOutcome.Ok)
        val merged = storeA.read("memory").map { it.id }.toSet()
        assertTrue(merged.containsAll(setOf("L-memory-1", "L-memory-2", "P-memory-1")))
        val remoteRecs = SyncJson.parseRecords("memory", SyncCrypto.decrypt(remote.files[SyncRules.remotePath("memory")]!!.plain, key))
        assertTrue(remoteRecs.map { it.id }.toSet().containsAll(setOf("L-memory-1", "L-memory-2", "P-memory-1")))
    }

    @Test
    fun statusLineAndAbliteratedGate() {
        assertEquals("Not signed in to GitHub", SyncRules.statusLine(1234L, signedIn = false))
        assertEquals("Last sync: never", SyncRules.statusLine(0L, signedIn = true))
        assertTrue(SyncRules.statusLine(1234L, signedIn = true).startsWith("Last sync: "))
        assertTrue(SyncManager.maySync(incognito = false, token = "t"))
        assertFalse(SyncManager.maySync(incognito = true, token = "t"))
        assertFalse(SyncManager.maySync(incognito = false, token = ""))
        assertFalse(SyncManager.maySync(incognito = false, token = null))
    }

    @Test
    fun githubSyncRemoteCreatesPrivateRepoAndUsesContentsApi() {
        val calls = mutableListOf<Triple<String, String, String?>>()
        val http = GitHubHttp { method, url, body ->
            calls.add(Triple(method, url, body))
            when {
                method == "GET" && url.endsWith("/user") -> HttpX.Res(200, "{\"login\":\"corbin\"}")
                method == "GET" && url.endsWith("/repos/corbin/pocket-agent-sync") -> HttpX.Res(404, "{\"message\":\"Not Found\"}")
                method == "POST" && url.endsWith("/user/repos") -> HttpX.Res(201, "{\"name\":\"pocket-agent-sync\"}")
                else -> HttpX.Res(500, "unexpected")
            }
        }
        val remote = GitHubSyncRemote("tok", "https://api.github.com", http)
        val ensured = remote.ensureRepo()
        assertTrue(ensured is RemoteResult.Ok)
        assertEquals("corbin", (ensured as RemoteResult.Ok).value)
        val post = calls.first { it.first == "POST" && it.second.endsWith("/user/repos") }
        val body = JSONObject(post.third!!)
        assertEquals("pocket-agent-sync", body.getString("name"))
        assertTrue(body.getBoolean("private"))
        assertEquals("GET", calls.first().first)
        assertTrue(calls.first().second.endsWith("/user"))
    }
}
