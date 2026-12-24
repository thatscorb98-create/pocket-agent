package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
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

class FeaturesV130Test {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rook = Bot(1, "Rook", "Primary bot.", "blue", false, 10)
    private val scout = Bot(2, "Scout", "Finds facts on pages.", "green", false, 20)
    private val coder = Bot(3, "Coder", "Writes small code.", "violet", false, 30)
    private val reviewer = Bot(4, "Reviewer", "Checks the work.", "amber", false, 40)

    // ---------- Bots ----------

    @Test
    fun botRulesValidateAndProtectRook() {
        assertNull(BotRules.validate("Scout", "Finds facts", listOf(rook)))
        assertNotNull(BotRules.validate("", "", listOf(rook)))
        assertNotNull(BotRules.validate("scout", "", listOf(rook, scout)))
        assertNull(BotRules.validate("scout", "", listOf(rook, scout), editingId = 2))
        assertFalse(BotRules.canArchive(rook))
        assertFalse(BotRules.canDelete(rook))
        assertTrue(BotRules.canArchive(scout))
        assertTrue(BotRules.canDelete(scout))
    }

    @Test
    fun activeBotListKeepsRookFirstAndResolvesArchived() {
        val archived = scout.copy(archived = true)
        val list = BotRules.active(listOf(archived, coder, rook))
        assertEquals(listOf(1L, 3L), list.map { it.id })
        assertEquals(rook.id, BotRules.resolveActive(listOf(rook, archived), 2L).id)
        assertEquals(coder.id, BotRules.resolveActive(listOf(rook, coder), 3L).id)
    }

    // ---------- Per-bot memory (no leakage) ----------

    private class BotBackend : MemoryBackend {
        data class F(val id: Long, val bot: Long, val text: String, val source: String, val at: Long)
        data class T(val id: Long, val bot: Long, var status: String, var done: String, var at: Long, val text: String)
        data class M(val bot: Long, val role: String, val content: String)
        val facts = mutableListOf<F>()
        val tasks = mutableListOf<T>()
        val msgs = mutableListOf<M>()
        var seq = 0L
        override fun addFact(text: String, source: String, at: Long): Long = addFactFor(1, text, source, at)
        override fun addFactFor(botId: Long, text: String, source: String, at: Long): Long {
            val id = ++seq; facts.add(F(id, botId, text, source, at)); return id
        }
        override fun facts(): List<Fact> = factsFor(1)
        override fun factsFor(botId: Long): List<Fact> = facts.filter { it.bot == botId }.sortedByDescending { it.id }.map { Fact(it.id, it.text, it.at, it.source) }
        override fun deleteFact(id: Long) { facts.removeAll { it.id == id } }
        override fun addTask(text: String, at: Long): Long = addTaskFor(1, text, at)
        override fun addTaskFor(botId: Long, text: String, at: Long): Long {
            val id = ++seq; tasks.add(T(id, botId, TaskStatus.OPEN, "", at, text)); return id
        }
        override fun openTasks(): List<TaskItem> = openTasksFor(1)
        override fun openTasksFor(botId: Long): List<TaskItem> = tasks.filter { it.bot == botId && TaskStatus.isOpen(it.status) }.map { TaskItem(it.id, it.text, it.status, it.done, it.at) }
        override fun updateTask(id: Long, status: String, done: String, at: Long) { tasks.firstOrNull { it.id == id }?.let { it.status = status; it.done = done; it.at = at } }
        override fun addMessage(role: String, content: String, at: Long) = addMessageFor(1, role, content, at)
        override fun addMessageFor(botId: Long, role: String, content: String, at: Long) { msgs.add(M(botId, role, content)) }
        override fun recentMessages(limit: Int): List<ChatMessage> = recentMessagesFor(1, limit)
        override fun recentMessagesFor(botId: Long, limit: Int): List<ChatMessage> = msgs.filter { it.bot == botId }.takeLast(limit).map { ChatMessage(it.role, it.content) }
        override fun addNote(text: String, at: Long) {}
        override fun notes(): List<Note> = emptyList()
    }

    @Test
    fun eachBotHasOwnMemoryChatAndTasksWithNoLeakage() {
        val backend = BotBackend()
        val rookMem = MemoryService(backend, clock = { 1000L }, botId = 1)
        val scoutMem = MemoryService(backend, clock = { 2000L }, botId = 2)
        rookMem.remember("Corbin likes tea")
        scoutMem.remember("Corbin is testing bots")
        rookMem.saveMessage("user", "hello rook")
        scoutMem.saveMessage("user", "hello scout")
        rookMem.startTask("rook task")
        scoutMem.startTask("scout task")

        assertEquals(listOf("Corbin likes tea"), rookMem.facts().map { it.text })
        assertEquals(listOf("Corbin is testing bots"), scoutMem.facts().map { it.text })
        assertFalse(rookMem.promptBlock("scout").contains("testing bots"))
        assertFalse(scoutMem.promptBlock("tea").contains("likes tea"))
        assertEquals(listOf("hello rook"), rookMem.recentMessages().map { it.content })
        assertEquals(listOf("hello scout"), scoutMem.recentMessages().map { it.content })
        assertEquals(listOf("rook task"), rookMem.openTasks().map { it.text })
        assertEquals(listOf("scout task"), scoutMem.openTasks().map { it.text })
    }

    @Test
    fun abliteratedWritesNothingToAnyBot() {
        val backend = BotBackend()
        val mem = MemoryService(backend, incognito = { true }, botId = 2)
        assertTrue(mem.remember("secret").startsWith("Not saved"))
        mem.saveMessage("user", "secret chat")
        assertNull(mem.startTask("secret task"))
        assertTrue(backend.facts.isEmpty())
        assertTrue(backend.msgs.isEmpty())
        assertTrue(backend.tasks.isEmpty())
    }

    // ---------- Skills ----------

    @Test
    fun skillRulesValidatePrefillAndMatch() {
        val existing = listOf(Skill(1, 1, "Weekly report", "When Corbin asks for the weekly report", "1. Gather\n2. Write"))
        assertNull(SkillRules.validate("Daily standup", "Every morning", "1. Check tasks", existing))
        assertNotNull(SkillRules.validate("", "x", "steps", existing))
        assertNotNull(SkillRules.validate("Weekly report", "x", "steps", existing))
        assertNotNull(SkillRules.validate("New", "x", "  ", existing))
        assertNull(SkillRules.validate("weekly report", "x", "steps", existing, editingId = 1))
        val pre = SkillRules.prefill("I made the report and saved it.\nSecond line")
        assertEquals("I made the report and saved it.", pre.first)
        assertEquals("I made the report and saved it.\nSecond line", pre.third)
        assertEquals(1L, SkillRules.match(existing, "weekly report")?.id)
        assertEquals(1L, SkillRules.match(existing, "Weekly")?.id)
        assertNull(SkillRules.match(existing, "nope"))
        val turn = SkillRules.formatForTurn(existing[0])
        assertTrue(turn.contains("Skill \"Weekly report\" is now active"))
        assertTrue(turn.contains("1. Gather"))
        assertEquals("\n\nSkill used: Weekly report", SkillRules.feedbackLine(listOf("Weekly report", "Weekly report")))
        assertEquals("", SkillRules.feedbackLine(emptyList()))
        assertTrue(SkillRules.promptBlock(existing).contains("Weekly report"))
    }

    private class FakeSkills : SkillOps {
        val store = mutableListOf<Skill>()
        var seq = 0L
        override fun list(botId: Long): List<Skill> = store.filter { it.botId == botId }
        override fun save(botId: Long, name: String, whenToUse: String, steps: String): String {
            val err = SkillRules.validate(name, whenToUse, steps, list(botId))
            if (err != null) return "Error: $err"
            store.add(Skill(++seq, botId, name.trim(), whenToUse.trim(), steps.trim(), 1, 1))
            return "Saved skill \"${name.trim()}\" for this bot."
        }
    }

    @Test
    fun toolsSaveUseAndListSkillsPerBot() = runBlocking {
        val backend = BotBackend()
        val mem = MemoryService(backend, clock = { 1000L }, botId = 2)
        val files = FileStore(tmp.newFolder("docs"), tmp.newFolder("tmp")) { false }
        val skills = FakeSkills()
        val used = mutableListOf<String>()
        val runner = ToolRunner(memory = mem, files = files, skillOps = skills, agentName = "Scout", onSkillUsed = { used.add(it) })

        val saved = runner.run(ToolCall("save_skill", JSONObject().put("name", "Cite sources").put("when", "When asked for facts").put("steps", "1. Open page\n2. Quote title")))
        assertTrue(saved.ok)
        assertEquals(2L, skills.store.first().botId)

        // Another bot cannot see or use Scout's skill.
        val rookRunner = ToolRunner(memory = MemoryService(backend, botId = 1), files = files, skillOps = skills)
        val miss = rookRunner.run(ToolCall("use_skill", JSONObject().put("name", "Cite sources")))
        assertFalse(miss.ok)
        assertTrue(miss.text.contains("no skill named"))

        val use = runner.run(ToolCall("use_skill", JSONObject().put("name", "cite sources")))
        assertTrue(use.ok)
        assertTrue(use.text.contains("1. Open page"))
        assertEquals(listOf("Cite sources"), used)

        val listed = runner.run(ToolCall("list_skills", JSONObject()))
        assertTrue(listed.text.contains("Cite sources"))
        val none = rookRunner.run(ToolCall("list_skills", JSONObject()))
        assertEquals("No skills saved for this bot.", none.text)

        // Incognito refuses to save or use skills.
        val incogRunner = ToolRunner(memory = MemoryService(backend, incognito = { true }, botId = 2), files = files, skillOps = skills)
        val blocked = incogRunner.run(ToolCall("save_skill", JSONObject().put("name", "X").put("steps", "Y")))
        assertFalse(blocked.ok)
        assertTrue(blocked.text.startsWith("Not saved"))
        assertEquals(1, skills.store.size)
    }

    // ---------- Group chat ----------

    @Test
    fun groupRulesEnforceSizeMentionAndAbliteratedCap() {
        assertNotNull(GroupRules.validateThread("Team", listOf(1L), false))
        assertNull(GroupRules.validateThread("Team", listOf(1L, 2L), false))
        assertNull(GroupRules.validateThread("Team", listOf(1L, 2L, 3L, 4L, 5L, 6L), false))
        assertNotNull(GroupRules.validateThread("Team", listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L), false))
        assertNotNull(GroupRules.validateThread("", listOf(1L, 2L), false))
        // Abliterated allows at most 2 bots.
        assertNull(GroupRules.validateThread("Secret", listOf(1L, 2L), true))
        assertNotNull(GroupRules.validateThread("Secret", listOf(1L, 2L, 3L), true))
        assertEquals(6, GroupRules.maxBots(false))
        assertEquals(2, GroupRules.maxBots(true))

        val bots = listOf(rook, scout, coder, reviewer)
        assertEquals(listOf("Coder"), GroupRules.mentions("@Coder can you check this", bots).map { it.name })
        assertEquals(listOf("Rook", "Scout"), GroupRules.mentions("@Rook and @scout thanks", bots).map { it.name })
        // @Scouter does not match Scout.
        assertTrue(GroupRules.mentions("@Scouter hi", bots).isEmpty())
        assertEquals(listOf("Scout"), GroupRules.targets("@Scout find this", bots).map { it.name })
        assertEquals(listOf("Rook", "Scout", "Coder", "Reviewer"), GroupRules.targets("everyone think", bots).map { it.name })
        assertTrue(GroupRules.canHandoff(2))
        assertFalse(GroupRules.canHandoff(3))
    }

    @Test
    fun groupTeamCapsHandoffsAtThreeAndNamesTargets() = runBlocking {
        val bots = listOf(rook, scout, coder, reviewer)
        val team = GroupTeamOps(bots, "Scout")
        val first = team.send("Scout", "Coder", "Please write a function")
        assertTrue(first.startsWith("Handed to Coder"))
        assertTrue(team.send("Scout", "Reviewer", "Check it").startsWith("Handed to Reviewer"))
        assertTrue(team.send("Scout", "Rook", "Summarize").startsWith("Handed to Rook"))
        assertEquals(3, team.handoffs.size)
        // Fourth hand-off is refused; the thread waits for Corbin.
        val fourth = team.send("Scout", "Coder", "One more")
        assertTrue(fourth.startsWith("Error"))
        assertTrue(team.limitHit)
        assertEquals(3, team.handoffs.size)
        assertTrue(GroupRules.limitReachedLine(3).contains("waits for Corbin"))

        val self = GroupTeamOps(bots, "Coder")
        assertTrue(self.send("Coder", "Coder", "hi").startsWith("Error"))
        assertTrue(self.send("Coder", "Ghost", "hi").contains("no bot named"))
        assertTrue(self.spawn("Coder", 1, "h", "b").startsWith("Error"))
    }

    @Test
    fun groupPromptNamesBotsAndHandoffBudget() {
        val p = BotPrompt.group(scout, "", emptyList(), listOf(rook, coder), 2)
        assertTrue(p.contains("\"Scout\""))
        assertTrue(p.contains("Rook, Coder"))
        assertTrue(p.contains("2 left"))
        assertTrue(p.contains("send_message"))
        val single = BotPrompt.single(scout, "fact block", listOf(Skill(1, 2, "Cite", "For facts", "1. Quote")))
        assertTrue(single.contains("\"Scout\""))
        assertTrue(single.contains("fact block"))
        assertTrue(single.contains("Cite"))
        val rookSingle = BotPrompt.single(rook, "", emptyList())
        assertFalse(rookSingle.contains("a bot inside Rook"))
    }

    // ---------- Search ----------

    @Test
    fun searchGroupsRealStoredDataByKindWithBotAndDate() {
        val data = SearchData(
            bots = listOf(rook, scout),
            chats = listOf(
                SearchRow(1, 1, "Rook", "Hello Corbin, I am Rook. Budget is ready.", 500),
                SearchRow(2, 2, "Scout", "The budget page says 1264.50", 600),
                SearchRow(3, 2, "Scout", "Unrelated note", 700)
            ),
            files = listOf(
                FileRow("budget.xlsx", 2, "Scout", 650, LibraryRules.SHEET, "Sheet: budget row budget"),
                FileRow("memo.docx", 1, "Rook", 400, LibraryRules.DOC, "Weekly memo")
            ),
            skills = listOf(Skill(1, 2, "Check budget", "When the budget is asked", "1. Read sheet", 1, 800)),
            routines = listOf(RoutineRow(1, "Task", "Watch budget page", "page: report changes", 300)),
            runs = listOf(RunRow(1, 1, "Watch budget page", "done", "Budget changed to 1300", 900))
        )
        val groups = SearchEngine.search("budget", data)
        val kinds = groups.map { it.kind }
        assertEquals(listOf(SearchKind.CHAT, SearchKind.FILE, SearchKind.SKILL, SearchKind.ROUTINE, SearchKind.RUN), kinds)
        val chatHits = groups.first { it.kind == SearchKind.CHAT }.hits
        assertEquals(2, chatHits.size)
        assertEquals("Scout", chatHits.first().botName)
        assertEquals(600L, chatHits.first().at)
        val fileHit = groups.first { it.kind == SearchKind.FILE }.hits.first()
        assertEquals("budget.xlsx", fileHit.title)
        assertEquals("Scout", fileHit.botName)
        assertEquals("Check budget", groups.first { it.kind == SearchKind.SKILL }.hits.first().title)
        // Bot search by name.
        val botGroups = SearchEngine.search("scout", data)
        assertEquals(SearchKind.BOT, botGroups.first().kind)
        // File text is searchable too.
        assertTrue(SearchEngine.search("1264.50", data).any { it.kind == SearchKind.CHAT })
        // Empty query has no hits and a plain message.
        assertTrue(SearchEngine.search("   ", data).isEmpty())
        assertTrue(SearchEngine.emptyMessage("zzz").contains("No stored results"))
        assertTrue(SearchEngine.emptyMessage("").contains("offline"))
    }

    // ---------- Library ----------

    @Test
    fun libraryKindsLinksPreviewAndFilters() {
        assertEquals(LibraryRules.IMAGE, LibraryRules.kindOf("rook-picture.jpg"))
        assertEquals(LibraryRules.DOC, LibraryRules.kindOf("brief.pdf"))
        assertEquals(LibraryRules.DOC, LibraryRules.kindOf("memo.docx"))
        assertEquals(LibraryRules.SHEET, LibraryRules.kindOf("budget.xlsx"))
        assertEquals(LibraryRules.SHEET, LibraryRules.kindOf("fruits.csv"))
        assertEquals(LibraryRules.SLIDE, LibraryRules.kindOf("deck.pptx"))
        assertEquals(LibraryRules.OTHER, LibraryRules.kindOf("data.zip"))
        assertEquals(listOf("https://example.com/a", "http://example.org/b"), LibraryRules.extractLinks("Read https://example.com/a. Also http://example.org/b, thanks"))
        assertEquals("Image 640 x 480", LibraryRules.preview(LibraryRules.IMAGE, "pic.jpg", "640x480"))

        val f1 = File("budget.xlsx")
        val f2 = File("rook-picture.jpg")
        val items = listOf(
            LibraryRules.fromFile(f1, 2, "Scout", 200, "Sheet: budget row"),
            LibraryRules.fromFile(f2, 1, "Rook", 300, "640x480"),
            LibraryRules.fromLink("https://example.com", "See https://example.com for the budget", 2, "Scout", 400)
        )
        val all = LibraryRules.filter(items, LibraryRules.ALL, 0)
        assertEquals(listOf("Link", "Image", "Sheet"), all.map { LibraryRules.label(it.kind) })
        assertEquals(1, LibraryRules.filter(items, LibraryRules.IMAGE, 0).size)
        assertEquals(1, LibraryRules.filter(items, LibraryRules.ALL, 1).size)
        assertEquals(2, LibraryRules.filter(items, LibraryRules.ALL, 2).size)
        assertEquals(1, LibraryRules.filter(items, LibraryRules.SHEET, 2).size)
        assertTrue(items[0].preview.contains("budget"))
        assertEquals("https://example.com", items[2].url)
    }
}
