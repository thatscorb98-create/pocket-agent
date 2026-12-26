package com.corbin.pocketagent

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** SQLite storage in the app's own folder. No account, no sign-in, no cloud. */
class MemoryDb(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION), MemoryBackend, JobStore, AutomationStore, RoutineStore, ApprovalStore, TimerStore {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, learned_at INTEGER NOT NULL, source TEXT NOT NULL, bot_id INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, status TEXT NOT NULL, done TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL, bot_id INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, created_at INTEGER NOT NULL)")
        createJobs(db)
        createAutomations(db)
        createBotTables(db)
        createLibraryTable(db)
        createRoutineTables(db)
        createApprovalsTable(db)
        createTimers(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createJobs(db)
        if (oldVersion < 3) createAutomations(db)
        if (oldVersion < 5) createRoutineTables(db)
        if (oldVersion < 6) createApprovalsTable(db)
        if (oldVersion < 7) createTimers(db)
        if (oldVersion < 8) createLibraryTable(db)
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE facts ADD COLUMN bot_id INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE tasks ADD COLUMN bot_id INTEGER NOT NULL DEFAULT 1")
            createBotTables(db)
            // Old chat moves to Rook's (bot 1) history.
            db.execSQL("INSERT INTO bot_messages (bot_id, role, content, created_at) SELECT 1, role, content, created_at FROM messages")
        }
    }

    private fun createBotTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS bots (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, job TEXT NOT NULL DEFAULT '', color TEXT NOT NULL DEFAULT 'blue', archived INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS skills (id INTEGER PRIMARY KEY AUTOINCREMENT, bot_id INTEGER NOT NULL DEFAULT 1, name TEXT NOT NULL, when_to_use TEXT NOT NULL DEFAULT '', steps TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bot_messages (id INTEGER PRIMARY KEY AUTOINCREMENT, bot_id INTEGER NOT NULL DEFAULT 1, role TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS group_threads (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, bot_ids TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS group_messages (id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER NOT NULL, bot_id INTEGER NOT NULL DEFAULT 0, sender_name TEXT NOT NULL, color TEXT NOT NULL DEFAULT 'blue', text TEXT NOT NULL, is_user INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS file_meta (name TEXT PRIMARY KEY, bot_id INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)")
        db.execSQL("INSERT OR IGNORE INTO bots (id, name, job, color, archived, created_at) VALUES (1, 'Rook', 'Primary bot. Runs chat, memory, files and tools.', 'blue', 0, ?)", arrayOf<Any>(System.currentTimeMillis()))
    }

    /** Per-bot Library items share the existing SQLite database. No new dependency. */
    private fun createLibraryTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS library_items (id INTEGER PRIMARY KEY AUTOINCREMENT, bot_id INTEGER NOT NULL DEFAULT 1, kind TEXT NOT NULL, title TEXT NOT NULL, ref TEXT NOT NULL DEFAULT '', preview TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)")
    }

    private fun createAutomations(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS automation_tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, kind TEXT NOT NULL, source TEXT NOT NULL, instruction TEXT NOT NULL, interval_minutes INTEGER NOT NULL, state TEXT NOT NULL DEFAULT 'active', created_at INTEGER NOT NULL, last_run_at INTEGER NOT NULL DEFAULT 0, last_status TEXT NOT NULL DEFAULT '', last_result TEXT NOT NULL DEFAULT '', next_run_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS automation_runs (id INTEGER PRIMARY KEY AUTOINCREMENT, task_id INTEGER NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'queued', snapshot TEXT NOT NULL DEFAULT '', result TEXT NOT NULL DEFAULT '', steps TEXT NOT NULL DEFAULT '')")
    }

    // ---------- AutomationStore ----------

    override fun addAutomation(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long, nextRunAt: Long, at: Long): Long {
        val v = ContentValues().apply {
            put("title", title); put("kind", kind); put("source", source); put("instruction", instruction)
            put("interval_minutes", intervalMinutes); put("state", AutomationState.ACTIVE); put("created_at", at)
            put("last_run_at", 0L); put("last_status", ""); put("last_result", ""); put("next_run_at", nextRunAt)
        }
        return writableDatabase.insert("automation_tasks", null, v)
    }

    private fun readAutomation(c: Cursor): AutomationTask = AutomationTask(
        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5),
        c.getString(6), c.getLong(7), c.getLong(8), c.getString(9), c.getString(10), c.getLong(11)
    )

    override fun automations(): List<AutomationTask> {
        val out = mutableListOf<AutomationTask>()
        readableDatabase.query(
            "automation_tasks",
            arrayOf("id", "title", "kind", "source", "instruction", "interval_minutes", "state", "created_at", "last_run_at", "last_status", "last_result", "next_run_at"),
            null, null, null, null, "created_at DESC, id DESC"
        ).use { c -> while (c.moveToNext()) out.add(readAutomation(c)) }
        return out
    }

    override fun automation(id: Long): AutomationTask? {
        readableDatabase.query(
            "automation_tasks",
            arrayOf("id", "title", "kind", "source", "instruction", "interval_minutes", "state", "created_at", "last_run_at", "last_status", "last_result", "next_run_at"),
            "id = ?", arrayOf(id.toString()), null, null, null
        ).use { c -> return if (c.moveToFirst()) readAutomation(c) else null }
    }

    override fun updateAutomationState(id: Long, state: String) {
        val v = ContentValues().apply { put("state", state) }
        writableDatabase.update("automation_tasks", v, "id = ?", arrayOf(id.toString()))
    }

    override fun updateAutomationNextRun(id: Long, nextRunAt: Long) {
        val v = ContentValues().apply { put("next_run_at", nextRunAt) }
        writableDatabase.update("automation_tasks", v, "id = ?", arrayOf(id.toString()))
    }

    override fun updateAutomationAfterRun(id: Long, runAt: Long, status: String, result: String, nextRunAt: Long) {
        val v = ContentValues().apply {
            put("last_run_at", runAt); put("last_status", status); put("last_result", result.take(4000)); put("next_run_at", nextRunAt)
        }
        writableDatabase.update("automation_tasks", v, "id = ?", arrayOf(id.toString()))
    }

    override fun deleteAutomation(id: Long) {
        writableDatabase.delete("automation_tasks", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("automation_runs", "task_id = ?", arrayOf(id.toString()))
    }

    override fun addAutomationRun(taskId: Long, startedAt: Long): Long {
        val v = ContentValues().apply {
            put("task_id", taskId); put("started_at", startedAt); put("finished_at", 0L)
            put("status", AutomationRunStatus.QUEUED); put("snapshot", ""); put("result", ""); put("steps", "")
        }
        return writableDatabase.insert("automation_runs", null, v)
    }

    override fun updateAutomationRun(id: Long, status: String, snapshot: String?, result: String?, steps: String?, finishedAt: Long) {
        val cur = automationRun(id) ?: return
        val v = ContentValues().apply {
            put("status", status)
            put("snapshot", snapshot ?: cur.snapshot)
            put("result", result ?: cur.result)
            put("steps", steps ?: cur.steps)
            put("finished_at", if (finishedAt > 0) finishedAt else cur.finishedAt)
        }
        writableDatabase.update("automation_runs", v, "id = ?", arrayOf(id.toString()))
    }

    private fun readAutomationRun(c: Cursor): AutomationRun = AutomationRun(
        c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7)
    )

    override fun automationRun(id: Long): AutomationRun? {
        readableDatabase.query(
            "automation_runs",
            arrayOf("id", "task_id", "started_at", "finished_at", "status", "snapshot", "result", "steps"),
            "id = ?", arrayOf(id.toString()), null, null, null
        ).use { c -> return if (c.moveToFirst()) readAutomationRun(c) else null }
    }

    override fun automationRuns(taskId: Long, limit: Int): List<AutomationRun> {
        val out = mutableListOf<AutomationRun>()
        readableDatabase.query(
            "automation_runs",
            arrayOf("id", "task_id", "started_at", "finished_at", "status", "snapshot", "result", "steps"),
            "task_id = ?", arrayOf(taskId.toString()), null, null, "started_at DESC, id DESC", limit.toString()
        ).use { c -> while (c.moveToNext()) out.add(readAutomationRun(c)) }
        return out
    }

    override fun previousAutomationSnapshot(taskId: Long, excludeRunId: Long): String {
        readableDatabase.query(
            "automation_runs", arrayOf("snapshot"),
            "task_id = ? AND id != ? AND snapshot != ''", arrayOf(taskId.toString(), excludeRunId.toString()),
            null, null, "started_at DESC, id DESC", "1"
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else "" }
    }

    private fun createJobs(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS scheduled_jobs (id INTEGER PRIMARY KEY AUTOINCREMENT, unique_name TEXT NOT NULL UNIQUE, when_text TEXT NOT NULL, what_text TEXT NOT NULL, run_at INTEGER NOT NULL, periodic INTEGER NOT NULL, interval_minutes INTEGER NOT NULL, next_run_at INTEGER NOT NULL, active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS job_results (id INTEGER PRIMARY KEY AUTOINCREMENT, job_id INTEGER NOT NULL, job_text TEXT NOT NULL, result_text TEXT NOT NULL, created_at INTEGER NOT NULL, delivered INTEGER NOT NULL DEFAULT 0, notified INTEGER NOT NULL DEFAULT 0)")
    }

    override fun addJob(uniqueName: String, whenText: String, what: String, runAt: Long, periodic: Boolean, intervalMinutes: Long, nextRunAt: Long, at: Long): Long {
        val v = ContentValues().apply {
            put("unique_name", uniqueName); put("when_text", whenText); put("what_text", what)
            put("run_at", runAt); put("periodic", if (periodic) 1 else 0); put("interval_minutes", intervalMinutes)
            put("next_run_at", nextRunAt); put("active", 1); put("created_at", at)
        }
        return writableDatabase.insert("scheduled_jobs", null, v)
    }

    private fun readJob(c: Cursor): ScheduledJob = ScheduledJob(
        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4),
        c.getInt(5) != 0, c.getLong(6), c.getLong(7), c.getInt(8) != 0, c.getLong(9)
    )

    override fun activeJobs(): List<ScheduledJob> {
        val out = mutableListOf<ScheduledJob>()
        readableDatabase.query("scheduled_jobs", arrayOf("id", "unique_name", "when_text", "what_text", "run_at", "periodic", "interval_minutes", "next_run_at", "active", "created_at"), "active = 1", null, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(readJob(c))
        }
        return out
    }

    override fun job(id: Long): ScheduledJob? {
        readableDatabase.query("scheduled_jobs", arrayOf("id", "unique_name", "when_text", "what_text", "run_at", "periodic", "interval_minutes", "next_run_at", "active", "created_at"), "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) readJob(c) else null
        }
    }

    override fun activeCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM scheduled_jobs WHERE active = 1", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    override fun updateNextRun(id: Long, nextRunAt: Long) {
        val v = ContentValues().apply { put("next_run_at", nextRunAt) }
        writableDatabase.update("scheduled_jobs", v, "id = ?", arrayOf(id.toString()))
    }

    override fun deactivateJob(id: Long) {
        val v = ContentValues().apply { put("active", 0) }
        writableDatabase.update("scheduled_jobs", v, "id = ?", arrayOf(id.toString()))
    }

    override fun addResult(jobId: Long, jobText: String, resultText: String, at: Long): Long {
        val v = ContentValues().apply {
            put("job_id", jobId); put("job_text", jobText); put("result_text", resultText)
            put("created_at", at); put("delivered", 0); put("notified", 0)
        }
        return writableDatabase.insert("job_results", null, v)
    }

    private fun readResult(c: Cursor): JobResult = JobResult(
        c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4), c.getInt(5) != 0, c.getInt(6) != 0
    )

    override fun pendingResults(): List<JobResult> {
        val out = mutableListOf<JobResult>()
        readableDatabase.query("job_results", arrayOf("id", "job_id", "job_text", "result_text", "created_at", "delivered", "notified"), "delivered = 0", null, null, null, "created_at ASC, id ASC").use { c ->
            while (c.moveToNext()) out.add(readResult(c))
        }
        return out
    }

    override fun result(id: Long): JobResult? {
        readableDatabase.query("job_results", arrayOf("id", "job_id", "job_text", "result_text", "created_at", "delivered", "notified"), "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) readResult(c) else null
        }
    }

    override fun markResultDelivered(id: Long) {
        val v = ContentValues().apply { put("delivered", 1) }
        writableDatabase.update("job_results", v, "id = ?", arrayOf(id.toString()))
    }

    override fun markResultNotified(id: Long) {
        val v = ContentValues().apply { put("notified", 1) }
        writableDatabase.update("job_results", v, "id = ?", arrayOf(id.toString()))
    }

    override fun addFact(text: String, source: String, at: Long): Long = addFactFor(BotRules.ROOK_ID, text, source, at)

    override fun addFactFor(botId: Long, text: String, source: String, at: Long): Long {
        val v = ContentValues().apply {
            put("text", text); put("learned_at", at); put("source", source); put("bot_id", botId)
        }
        return writableDatabase.insert("facts", null, v)
    }

    override fun facts(): List<Fact> = factsFor(BotRules.ROOK_ID)

    override fun factsFor(botId: Long): List<Fact> {
        val out = mutableListOf<Fact>()
        readableDatabase.query("facts", arrayOf("id", "text", "learned_at", "source"), "bot_id = ?", arrayOf(botId.toString()), null, null, "learned_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(Fact(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
        }
        return out
    }

    override fun deleteFact(id: Long) {
        writableDatabase.delete("facts", "id = ?", arrayOf(id.toString()))
    }

    override fun addTask(text: String, at: Long): Long = addTaskFor(BotRules.ROOK_ID, text, at)

    override fun addTaskFor(botId: Long, text: String, at: Long): Long {
        val v = ContentValues().apply {
            put("text", text); put("status", TaskStatus.OPEN); put("done", ""); put("updated_at", at); put("bot_id", botId)
        }
        return writableDatabase.insert("tasks", null, v)
    }

    override fun openTasks(): List<TaskItem> = openTasksFor(BotRules.ROOK_ID)

    override fun openTasksFor(botId: Long): List<TaskItem> {
        val out = mutableListOf<TaskItem>()
        readableDatabase.query(
            "tasks", arrayOf("id", "text", "status", "done", "updated_at"),
            "bot_id = ? AND status IN (?, ?)", arrayOf(botId.toString(), TaskStatus.OPEN, TaskStatus.WORKING), null, null, "updated_at DESC, id DESC"
        ).use { c ->
            while (c.moveToNext()) out.add(TaskItem(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    override fun updateTask(id: Long, status: String, done: String, at: Long) {
        val v = ContentValues().apply {
            put("status", status); put("done", done); put("updated_at", at)
        }
        writableDatabase.update("tasks", v, "id = ?", arrayOf(id.toString()))
    }

    override fun addMessage(role: String, content: String, at: Long) = addMessageFor(BotRules.ROOK_ID, role, content, at)

    override fun addMessageFor(botId: Long, role: String, content: String, at: Long) {
        val v = ContentValues().apply {
            put("bot_id", botId); put("role", role); put("content", content); put("created_at", at)
        }
        writableDatabase.insert("bot_messages", null, v)
    }

    override fun recentMessages(limit: Int): List<ChatMessage> = recentMessagesFor(BotRules.ROOK_ID, limit)

    /** Newest-first user messages across all bots, for the side menu's past chat titles. */
    fun recentChatTitleRows(limit: Int = 40): List<ChatTitleRow> {
        val out = mutableListOf<ChatTitleRow>()
        readOnlySafe {
            readableDatabase.rawQuery(
                "SELECT m.bot_id, COALESCE(b.name, 'Rook'), m.content, m.created_at FROM bot_messages m LEFT JOIN bots b ON b.id = m.bot_id WHERE m.role = 'user' ORDER BY m.created_at DESC, m.id DESC LIMIT ?",
                arrayOf(limit.toString())
            ).use { c ->
                while (c.moveToNext()) out.add(ChatTitleRow(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        }
        return out
    }

    private fun readOnlySafe(block: () -> Unit) {
        try { block() } catch (e: Exception) { }
    }

    override fun recentMessagesFor(botId: Long, limit: Int): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        readableDatabase.query(
            "bot_messages", arrayOf("role", "content"), "bot_id = ?", arrayOf(botId.toString()), null, null, "id DESC", limit.toString()
        ).use { c: Cursor ->
            while (c.moveToNext()) out.add(ChatMessage(c.getString(0), c.getString(1)))
        }
        out.reverse()
        return out
    }

    override fun addNote(text: String, at: Long) {
        val v = ContentValues().apply {
            put("text", text); put("created_at", at)
        }
        writableDatabase.insert("notes", null, v)
    }

    override fun notes(): List<Note> {
        val out = mutableListOf<Note>()
        readableDatabase.query("notes", arrayOf("id", "text", "created_at"), null, null, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(Note(c.getLong(0), c.getString(1), c.getLong(2)))
        }
        return out
    }

    // ---------- Bots, skills, groups, library metadata (v1.3.0) ----------

    private fun readBot(c: Cursor) = Bot(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) != 0, c.getLong(5))

    fun bots(): List<Bot> {
        val out = mutableListOf<Bot>()
        readableDatabase.query("bots", arrayOf("id", "name", "job", "color", "archived", "created_at"), null, null, null, null, "id ASC").use { c ->
            while (c.moveToNext()) out.add(readBot(c))
        }
        if (out.isEmpty()) {
            createBotTables(writableDatabase)
            return bots()
        }
        return out
    }

    fun bot(id: Long): Bot? {
        readableDatabase.query("bots", arrayOf("id", "name", "job", "color", "archived", "created_at"), "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) readBot(c) else null
        }
    }

    fun addBot(name: String, job: String, color: String, at: Long): Long {
        val v = ContentValues().apply {
            put("name", name); put("job", job); put("color", color); put("archived", 0); put("created_at", at)
        }
        return writableDatabase.insert("bots", null, v)
    }

    fun updateBot(id: Long, name: String, job: String, color: String) {
        val v = ContentValues().apply { put("name", name); put("job", job); put("color", color) }
        writableDatabase.update("bots", v, "id = ?", arrayOf(id.toString()))
    }

    fun setBotArchived(id: Long, archived: Boolean) {
        if (id == BotRules.ROOK_ID) return
        val v = ContentValues().apply { put("archived", if (archived) 1 else 0) }
        writableDatabase.update("bots", v, "id = ?", arrayOf(id.toString()))
    }

    private fun readSkill(c: Cursor) = Skill(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getLong(6))

    fun skills(botId: Long): List<Skill> {
        val out = mutableListOf<Skill>()
        readableDatabase.query("skills", arrayOf("id", "bot_id", "name", "when_to_use", "steps", "created_at", "updated_at"), "bot_id = ?", arrayOf(botId.toString()), null, null, "updated_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(readSkill(c))
        }
        return out
    }

    fun allSkills(): List<Skill> {
        val out = mutableListOf<Skill>()
        readableDatabase.query("skills", arrayOf("id", "bot_id", "name", "when_to_use", "steps", "created_at", "updated_at"), null, null, null, null, "updated_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(readSkill(c))
        }
        return out
    }

    fun addSkill(botId: Long, name: String, whenToUse: String, steps: String, at: Long): Long {
        val v = ContentValues().apply {
            put("bot_id", botId); put("name", name); put("when_to_use", whenToUse); put("steps", steps); put("created_at", at); put("updated_at", at)
        }
        return writableDatabase.insert("skills", null, v)
    }

    fun updateSkill(id: Long, name: String, whenToUse: String, steps: String, at: Long) {
        val v = ContentValues().apply { put("name", name); put("when_to_use", whenToUse); put("steps", steps); put("updated_at", at) }
        writableDatabase.update("skills", v, "id = ?", arrayOf(id.toString()))
    }

    fun deleteSkill(id: Long) {
        writableDatabase.delete("skills", "id = ?", arrayOf(id.toString()))
    }

    /** Copies a skill to another bot. A name clash on the target gets " (copy)". Returns the new id or -1. */
    fun copySkill(id: Long, toBotId: Long, at: Long): Long {
        val skill = allSkills().firstOrNull { it.id == id } ?: return -1L
        val existing = skills(toBotId)
        var name = skill.name
        var n = 1
        while (existing.any { it.name.equals(name, ignoreCase = true) }) {
            n++
            name = skill.name.take(50) + " (copy" + (if (n > 2) " $n" else "") + ")"
        }
        return addSkill(toBotId, name, skill.whenToUse, skill.steps, at)
    }

    fun threadBotIds(raw: String): List<Long> = raw.split(',').mapNotNull { it.trim().toLongOrNull() }

    fun threads(): List<GroupThread> {
        val out = mutableListOf<GroupThread>()
        readableDatabase.query("group_threads", arrayOf("id", "name", "bot_ids", "created_at"), null, null, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(GroupThread(c.getLong(0), c.getString(1), threadBotIds(c.getString(2)), c.getLong(3)))
        }
        return out
    }

    fun thread(id: Long): GroupThread? {
        readableDatabase.query("group_threads", arrayOf("id", "name", "bot_ids", "created_at"), "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) GroupThread(c.getLong(0), c.getString(1), threadBotIds(c.getString(2)), c.getLong(3)) else null
        }
    }

    fun addThread(name: String, botIds: List<Long>, at: Long): Long {
        val v = ContentValues().apply { put("name", name); put("bot_ids", botIds.joinToString(",")); put("created_at", at) }
        return writableDatabase.insert("group_threads", null, v)
    }

    fun deleteThread(id: Long) {
        writableDatabase.delete("group_threads", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("group_messages", "thread_id = ?", arrayOf(id.toString()))
    }

    fun addGroupMessage(threadId: Long, botId: Long, senderName: String, color: String, text: String, isUser: Boolean, at: Long): Long {
        val v = ContentValues().apply {
            put("thread_id", threadId); put("bot_id", botId); put("sender_name", senderName); put("color", color)
            put("text", text); put("is_user", if (isUser) 1 else 0); put("created_at", at)
        }
        return writableDatabase.insert("group_messages", null, v)
    }

    fun groupMessages(threadId: Long): List<GroupMessage> {
        val out = mutableListOf<GroupMessage>()
        readableDatabase.query("group_messages", arrayOf("id", "thread_id", "bot_id", "sender_name", "color", "text", "is_user", "created_at"), "thread_id = ?", arrayOf(threadId.toString()), null, null, "id ASC").use { c ->
            while (c.moveToNext()) out.add(GroupMessage(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6) != 0, c.getLong(7)))
        }
        return out
    }

    /** Records which bot made or owns a file, so the Library can filter by bot. */
    fun recordFile(name: String, botId: Long, at: Long) {
        val v = ContentValues().apply { put("name", name); put("bot_id", botId); put("created_at", at) }
        writableDatabase.insertWithOnConflict("file_meta", null, v, SQLiteDatabase.CONFLICT_REPLACE)
        if (name.isNotBlank()) addLibrary(botId, LibraryRules.libraryKindOf(name), name, name, "", at)
    }

    fun botMessages(limit: Int = 1000): List<SearchRow> {
        val out = mutableListOf<SearchRow>()
        readableDatabase.rawQuery(
            "SELECT m.id, m.bot_id, COALESCE(b.name, 'Rook'), m.content, m.created_at FROM bot_messages m LEFT JOIN bots b ON b.id = m.bot_id ORDER BY m.id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(SearchRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    fun groupSearchRows(limit: Int = 1000): List<SearchRow> {
        val out = mutableListOf<SearchRow>()
        readableDatabase.rawQuery(
            "SELECT g.id, g.bot_id, CASE WHEN g.is_user = 1 THEN 'You' ELSE g.sender_name END, g.text, g.created_at FROM group_messages g ORDER BY g.id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(SearchRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    fun fileMeta(): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        readableDatabase.query("file_meta", arrayOf("name", "bot_id", "created_at"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1) to c.getLong(2)
        }
        return out
    }

    fun allAutomationRuns(limit: Int = 100): List<Pair<AutomationRun, String>> {
        val out = mutableListOf<Pair<AutomationRun, String>>()
        readableDatabase.rawQuery(
            "SELECT r.id, r.task_id, r.started_at, r.finished_at, r.status, r.snapshot, r.result, r.steps, COALESCE(t.title, 'Deleted task') FROM automation_runs r LEFT JOIN automation_tasks t ON t.id = r.task_id ORDER BY r.started_at DESC, r.id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val run = AutomationRun(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7))
                out.add(run to c.getString(8))
            }
        }
        return out
    }

    fun allJobResults(limit: Int = 200): List<JobResult> {
        val out = mutableListOf<JobResult>()
        readableDatabase.query("job_results", arrayOf("id", "job_id", "job_text", "result_text", "created_at", "delivered", "notified"), null, null, null, null, "created_at DESC, id DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out.add(JobResult(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4), c.getInt(5) != 0, c.getInt(6) != 0))
        }
        return out
    }

    private fun createTimers(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS timers (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, when_text TEXT NOT NULL, kind TEXT NOT NULL, interval_minutes INTEGER NOT NULL DEFAULT 0, at_hour INTEGER NOT NULL DEFAULT 0, at_minute INTEGER NOT NULL DEFAULT 0, day_of_week INTEGER NOT NULL DEFAULT 0, fire_at INTEGER NOT NULL DEFAULT 0, next_fire_at INTEGER NOT NULL DEFAULT 0, enabled INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL DEFAULT 0, last_fired_at INTEGER NOT NULL DEFAULT 0)")
    }

    // ---------- TimerStore ----------

    private fun timerFrom(c: Cursor) = TimerItem(
        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getInt(5), c.getInt(6),
        c.getInt(7), c.getLong(8), c.getLong(9), c.getInt(10) != 0, c.getLong(11), c.getLong(12)
    )

    private val timerCols = arrayOf("id", "text", "when_text", "kind", "interval_minutes", "at_hour", "at_minute", "day_of_week", "fire_at", "next_fire_at", "enabled", "created_at", "last_fired_at")

    override fun timers(): List<TimerItem> {
        val out = mutableListOf<TimerItem>()
        readableDatabase.query("timers", timerCols, null, null, null, null, "next_fire_at ASC, id ASC").use { c ->
            while (c.moveToNext()) out.add(timerFrom(c))
        }
        return out
    }

    override fun timer(id: Long): TimerItem? {
        readableDatabase.query("timers", timerCols, "id = ?", arrayOf(id.toString()), null, null, null, "1").use { c ->
            if (c.moveToNext()) return timerFrom(c)
        }
        return null
    }

    override fun addTimer(t: TimerItem): Long {
        val v = ContentValues().apply {
            put("text", t.text); put("when_text", t.whenText); put("kind", t.kind)
            put("interval_minutes", t.intervalMinutes); put("at_hour", t.hour); put("at_minute", t.minute)
            put("day_of_week", t.dayOfWeek); put("fire_at", t.fireAt); put("next_fire_at", t.nextFireAt)
            put("enabled", if (t.enabled) 1 else 0); put("created_at", t.createdAt); put("last_fired_at", t.lastFiredAt)
        }
        return writableDatabase.insert("timers", null, v)
    }

    override fun updateTimer(t: TimerItem) {
        val v = ContentValues().apply {
            put("text", t.text); put("when_text", t.whenText); put("kind", t.kind)
            put("interval_minutes", t.intervalMinutes); put("at_hour", t.hour); put("at_minute", t.minute)
            put("day_of_week", t.dayOfWeek); put("fire_at", t.fireAt); put("next_fire_at", t.nextFireAt)
            put("enabled", if (t.enabled) 1 else 0); put("last_fired_at", t.lastFiredAt)
        }
        writableDatabase.update("timers", v, "id = ?", arrayOf(t.id.toString()))
    }

    override fun setTimerEnabled(id: Long, enabled: Boolean) {
        writableDatabase.update("timers", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id = ?", arrayOf(id.toString()))
    }

    override fun updateTimerNext(id: Long, nextFireAt: Long) {
        writableDatabase.update("timers", ContentValues().apply { put("next_fire_at", nextFireAt) }, "id = ?", arrayOf(id.toString()))
    }

    override fun markTimerFired(id: Long, at: Long) {
        writableDatabase.update("timers", ContentValues().apply { put("last_fired_at", at) }, "id = ?", arrayOf(id.toString()))
    }

    override fun deleteTimer(id: Long) {
        writableDatabase.delete("timers", "id = ?", arrayOf(id.toString()))
    }

    private fun createRoutineTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS routines (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, what TEXT NOT NULL, trigger TEXT NOT NULL, every_minutes INTEGER NOT NULL DEFAULT 0, at_hour INTEGER NOT NULL DEFAULT 9, at_minute INTEGER NOT NULL DEFAULT 0, bot_id INTEGER NOT NULL DEFAULT 1, enabled INTEGER NOT NULL DEFAULT 1, filter TEXT NOT NULL DEFAULT '', watch_url TEXT NOT NULL DEFAULT '', watch_needle TEXT NOT NULL DEFAULT '', next_run_at INTEGER NOT NULL DEFAULT 0, last_snapshot TEXT NOT NULL DEFAULT '', last_trigger_at INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS routine_runs (id INTEGER PRIMARY KEY AUTOINCREMENT, routine_id INTEGER NOT NULL, routine_name TEXT NOT NULL, bot_id INTEGER NOT NULL DEFAULT 1, scheduled_at INTEGER NOT NULL DEFAULT 0, ran_at INTEGER NOT NULL, late INTEGER NOT NULL DEFAULT 0, trigger_note TEXT NOT NULL DEFAULT '', result TEXT NOT NULL DEFAULT '', shown INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS suggestions (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, kind TEXT NOT NULL, payload TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'pending', created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS file_opens (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, opened_at INTEGER NOT NULL)")
    }

    private fun createApprovalsTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS approvals (id INTEGER PRIMARY KEY AUTOINCREMENT, what TEXT NOT NULL, target TEXT NOT NULL, payload TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'waiting', made INTEGER NOT NULL, decided INTEGER NOT NULL DEFAULT 0)")
    }

    private fun approvalFrom(c: Cursor) = ApprovalRecord(
        id = c.getLong(0), what = c.getString(1), target = c.getString(2), payload = c.getString(3),
        status = c.getString(4), made = c.getLong(5), decided = c.getLong(6)
    )

    override fun addApproval(what: String, target: String, payload: String, made: Long): Long {
        val v = ContentValues().apply {
            put("what", what)
            put("target", target)
            put("payload", payload)
            put("status", "waiting")
            put("made", made)
            put("decided", 0L)
        }
        return writableDatabase.insert("approvals", null, v)
    }

    override fun setApprovalStatus(id: Long, status: String, decided: Long) {
        val v = ContentValues().apply {
            put("status", status)
            put("decided", decided)
        }
        writableDatabase.update("approvals", v, "id = ?", arrayOf(id.toString()))
    }

    override fun waitingApprovals(): List<ApprovalRecord> {
        val out = mutableListOf<ApprovalRecord>()
        readableDatabase.query("approvals", null, "status = ?", arrayOf("waiting"), null, null, "id ASC").use { c ->
            while (c.moveToNext()) out.add(approvalFrom(c))
        }
        return out
    }

    override fun approvals(): List<ApprovalRecord> {
        val out = mutableListOf<ApprovalRecord>()
        readableDatabase.query("approvals", null, null, null, null, null, "id DESC").use { c ->
            while (c.moveToNext()) out.add(approvalFrom(c))
        }
        return out
    }

    private fun routineFrom(c: Cursor) = Routine(
        id = c.getLong(0), name = c.getString(1), what = c.getString(2), trigger = c.getString(3),
        everyMinutes = c.getLong(4), atHour = c.getInt(5), atMinute = c.getInt(6), botId = c.getLong(7),
        enabled = c.getInt(8) != 0, filter = c.getString(9), watchUrl = c.getString(10), watchNeedle = c.getString(11),
        nextRunAt = c.getLong(12), lastSnapshot = c.getString(13), lastTriggerAt = c.getLong(14), createdAt = c.getLong(15)
    )

    override fun routines(): List<Routine> {
        val out = mutableListOf<Routine>()
        readableDatabase.query("routines", null, null, null, null, null, "id ASC").use { c ->
            while (c.moveToNext()) out.add(routineFrom(c))
        }
        return out
    }

    override fun routine(id: Long): Routine? {
        readableDatabase.query("routines", null, "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) return routineFrom(c)
        }
        return null
    }

    override fun addRoutine(r: Routine): Long {
        val v = routineValues(r)
        v.put("created_at", if (r.createdAt > 0) r.createdAt else System.currentTimeMillis())
        return writableDatabase.insert("routines", null, v)
    }

    override fun updateRoutine(r: Routine) {
        writableDatabase.update("routines", routineValues(r), "id = ?", arrayOf(r.id.toString()))
    }

    private fun routineValues(r: Routine) = ContentValues().apply {
        put("name", r.name); put("what", r.what); put("trigger", r.trigger)
        put("every_minutes", r.everyMinutes); put("at_hour", r.atHour); put("at_minute", r.atMinute)
        put("bot_id", r.botId); put("enabled", if (r.enabled) 1 else 0)
        put("filter", r.filter); put("watch_url", r.watchUrl); put("watch_needle", r.watchNeedle)
        put("next_run_at", r.nextRunAt); put("last_snapshot", r.lastSnapshot); put("last_trigger_at", r.lastTriggerAt)
        put("created_at", r.createdAt)
    }

    override fun deleteRoutine(id: Long) {
        writableDatabase.delete("routines", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("routine_runs", "routine_id = ?", arrayOf(id.toString()))
    }

    override fun setRoutineEnabled(id: Long, enabled: Boolean) {
        writableDatabase.update("routines", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id = ?", arrayOf(id.toString()))
    }

    override fun updateRoutineNext(id: Long, nextRunAt: Long) {
        writableDatabase.update("routines", ContentValues().apply { put("next_run_at", nextRunAt) }, "id = ?", arrayOf(id.toString()))
    }

    override fun setRoutineSnapshot(id: Long, snapshot: String) {
        writableDatabase.update("routines", ContentValues().apply { put("last_snapshot", snapshot) }, "id = ?", arrayOf(id.toString()))
    }

    override fun setRoutineTriggerAt(id: Long, at: Long) {
        writableDatabase.update("routines", ContentValues().apply { put("last_trigger_at", at) }, "id = ?", arrayOf(id.toString()))
    }

    private fun runFrom(c: Cursor) = RoutineRun(
        c.getLong(0), c.getLong(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5),
        c.getInt(6) != 0, c.getString(7), c.getString(8), c.getInt(9) != 0
    )

    override fun addRoutineRun(run: RoutineRun): Long {
        val v = ContentValues().apply {
            put("routine_id", run.routineId); put("routine_name", run.routineName); put("bot_id", run.botId)
            put("scheduled_at", run.scheduledAt); put("ran_at", run.ranAt); put("late", if (run.late) 1 else 0)
            put("trigger_note", run.triggerNote); put("result", run.result); put("shown", if (run.shown) 1 else 0)
        }
        return writableDatabase.insert("routine_runs", null, v)
    }

    override fun routineRuns(limit: Int): List<RoutineRun> {
        val out = mutableListOf<RoutineRun>()
        readableDatabase.query("routine_runs", null, null, null, null, null, "ran_at DESC, id DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out.add(runFrom(c))
        }
        return out
    }

    override fun routineRunsFor(routineId: Long, limit: Int): List<RoutineRun> {
        val out = mutableListOf<RoutineRun>()
        readableDatabase.query("routine_runs", null, "routine_id = ?", arrayOf(routineId.toString()), null, null, "ran_at DESC, id DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out.add(runFrom(c))
        }
        return out
    }

    override fun unshownRoutineRuns(): List<RoutineRun> {
        val out = mutableListOf<RoutineRun>()
        readableDatabase.query("routine_runs", null, "shown = 0", null, null, null, "ran_at ASC, id ASC", "50").use { c ->
            while (c.moveToNext()) out.add(runFrom(c))
        }
        return out
    }

    override fun markRoutineRunShown(id: Long) {
        writableDatabase.update("routine_runs", ContentValues().apply { put("shown", 1) }, "id = ?", arrayOf(id.toString()))
    }

    override fun markRoutineRunsShownForBot(botId: Long) {
        writableDatabase.update("routine_runs", ContentValues().apply { put("shown", 1) }, "bot_id = ? AND shown = 0", arrayOf(botId.toString()))
    }

    private fun suggestionFrom(c: Cursor) = Suggestion(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5))

    override fun suggestions(): List<Suggestion> {
        val out = mutableListOf<Suggestion>()
        readableDatabase.query("suggestions", null, null, null, null, null, "id DESC", "100").use { c ->
            while (c.moveToNext()) out.add(suggestionFrom(c))
        }
        return out
    }

    override fun addSuggestion(s: Suggestion): Long {
        val v = ContentValues().apply {
            put("text", s.text); put("kind", s.kind); put("payload", s.payload); put("status", s.status); put("created_at", s.createdAt)
        }
        return writableDatabase.insert("suggestions", null, v)
    }

    override fun setSuggestionStatus(id: Long, status: String) {
        writableDatabase.update("suggestions", ContentValues().apply { put("status", status) }, "id = ?", arrayOf(id.toString()))
    }

    override fun suggestionMadeSince(since: Long): Boolean {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM suggestions WHERE created_at >= ?", arrayOf(since.toString())).use { c ->
            if (c.moveToFirst()) return c.getInt(0) > 0
        }
        return false
    }

    override fun recentUserTexts(botId: Long, limit: Int): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.query("bot_messages", arrayOf("content"), "bot_id = ? AND role = 'user'", arrayOf(botId.toString()), null, null, "id DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        out.reverse()
        return out
    }

    override fun openTasksForBot(botId: Long): List<TaskItem> = openTasksFor(botId).filter { TaskStatus.isOpen(it.status) }

    override fun recordFileOpen(name: String, at: Long) {
        writableDatabase.insert("file_opens", null, ContentValues().apply { put("name", name); put("opened_at", at) })
    }

    override fun fileOpenCount(name: String, since: Long): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM file_opens WHERE name = ? AND opened_at >= ?", arrayOf(name, since.toString())).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    fun fileNamesOpenedSince(since: Long): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT name FROM file_opens WHERE opened_at >= ?", arrayOf(since.toString())).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    override fun botName(id: Long): String = bot(id)?.name ?: "Rook"

    override fun addBotMessage(botId: Long, role: String, content: String, at: Long) = addMessageFor(botId, role, content, at)

    override fun recentMessagesForBot(botId: Long, limit: Int): List<ChatMessage> = recentMessagesFor(botId, limit)

    // ---------- Sync mirror helpers (v1.11.0): raw rows for the shared store ----------

    fun syncFactRows(): List<SyncFactRow> {
        val out = mutableListOf<SyncFactRow>()
        readableDatabase.rawQuery("SELECT id, bot_id, text, source, learned_at FROM facts ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncFactRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    fun syncFactUpdate(id: Long, botId: Long, text: String, source: String, at: Long): Boolean {
        val v = ContentValues().apply { put("bot_id", botId); put("text", text); put("source", source); put("learned_at", at) }
        return writableDatabase.update("facts", v, "id = ?", arrayOf(id.toString())) > 0
    }

    fun syncFactDelete(id: Long) { deleteFact(id) }

    fun syncTaskRows(): List<SyncTaskRow> {
        val out = mutableListOf<SyncTaskRow>()
        readableDatabase.rawQuery("SELECT id, bot_id, text, status, done, updated_at FROM tasks ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncTaskRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
        }
        return out
    }

    fun syncTaskAdd(botId: Long, text: String, status: String, done: String, at: Long): Long {
        val v = ContentValues().apply {
            put("bot_id", botId); put("text", text); put("status", status); put("done", done); put("updated_at", at)
        }
        return writableDatabase.insert("tasks", null, v)
    }

    fun syncTaskUpdate(id: Long, botId: Long, text: String, status: String, done: String, at: Long): Boolean {
        val v = ContentValues().apply { put("bot_id", botId); put("text", text); put("status", status); put("done", done); put("updated_at", at) }
        return writableDatabase.update("tasks", v, "id = ?", arrayOf(id.toString())) > 0
    }

    fun syncTaskDelete(id: Long) { writableDatabase.delete("tasks", "id = ?", arrayOf(id.toString())) }

    fun syncMessageRows(): List<SyncMessageRow> {
        val out = mutableListOf<SyncMessageRow>()
        readableDatabase.rawQuery("SELECT id, bot_id, role, content, created_at FROM bot_messages ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncMessageRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    fun syncMessageAdd(botId: Long, role: String, content: String, at: Long): Long {
        val v = ContentValues().apply {
            put("bot_id", botId); put("role", role); put("content", content); put("created_at", at)
        }
        return writableDatabase.insert("bot_messages", null, v)
    }

    fun syncMessageExists(id: Long): Boolean {
        readableDatabase.rawQuery("SELECT 1 FROM bot_messages WHERE id = ? LIMIT 1", arrayOf(id.toString())).use { c ->
            return c.moveToFirst()
        }
    }

    fun syncMessageDelete(id: Long) { writableDatabase.delete("bot_messages", "id = ?", arrayOf(id.toString())) }

    fun syncBotRows(): List<SyncBotRow> {
        val out = mutableListOf<SyncBotRow>()
        readableDatabase.rawQuery("SELECT id, name, job, color, archived, created_at FROM bots ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncBotRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) != 0, c.getLong(5)))
        }
        if (out.isEmpty()) {
            createBotTables(writableDatabase)
            return syncBotRows()
        }
        return out
    }

    fun syncBotAdd(name: String, job: String, color: String, archived: Boolean, at: Long): Long {
        val v = ContentValues().apply {
            put("name", name); put("job", job); put("color", color); put("archived", if (archived) 1 else 0); put("created_at", at)
        }
        return writableDatabase.insert("bots", null, v)
    }

    fun syncBotUpdate(id: Long, name: String, job: String, color: String, archived: Boolean): Boolean {
        val v = ContentValues().apply {
            put("name", name); put("job", job); put("color", color); put("archived", if (archived) 1 else 0)
        }
        return writableDatabase.update("bots", v, "id = ?", arrayOf(id.toString())) > 0
    }

    fun syncBotDelete(id: Long) {
        if (id == BotRules.ROOK_ID) return
        writableDatabase.delete("bots", "id = ?", arrayOf(id.toString()))
    }

    fun syncSkillRows(): List<SyncSkillRow> {
        val out = mutableListOf<SyncSkillRow>()
        readableDatabase.rawQuery("SELECT id, bot_id, name, when_to_use, steps, created_at, updated_at FROM skills ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncSkillRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getLong(6)))
        }
        return out
    }

    fun syncSkillAdd(botId: Long, name: String, whenToUse: String, steps: String, created: Long, updated: Long): Long {
        val v = ContentValues().apply {
            put("bot_id", botId); put("name", name); put("when_to_use", whenToUse); put("steps", steps)
            put("created_at", created); put("updated_at", updated)
        }
        return writableDatabase.insert("skills", null, v)
    }

    fun syncSkillUpdate(id: Long, botId: Long, name: String, whenToUse: String, steps: String, created: Long, updated: Long): Boolean {
        val v = ContentValues().apply {
            put("bot_id", botId); put("name", name); put("when_to_use", whenToUse); put("steps", steps)
            put("created_at", created); put("updated_at", updated)
        }
        return writableDatabase.update("skills", v, "id = ?", arrayOf(id.toString())) > 0
    }

    fun syncFileRows(): List<SyncFileRow> {
        val out = mutableListOf<SyncFileRow>()
        readableDatabase.rawQuery("SELECT name, bot_id, created_at FROM file_meta ORDER BY name ASC", null).use { c ->
            while (c.moveToNext()) out.add(SyncFileRow(c.getString(0), c.getLong(1), c.getLong(2)))
        }
        return out
    }

    fun syncFileDelete(name: String) { writableDatabase.delete("file_meta", "name = ?", arrayOf(name)) }

    // ---------- Per-bot Library (v1.33.0) ----------

    private fun readLibrary(c: Cursor) = LibraryEntry(
        c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5),
        c.getLong(6), c.getInt(7) != 0, c.getLong(8)
    )

    private val libraryCols = arrayOf("id", "bot_id", "kind", "title", "ref", "preview", "created_at", "pinned", "updated_at")

    /** All Library items for one bot, or all bots when botId <= 0. Newest first. */
    fun libraryItems(botId: Long = 0L): List<LibraryEntry> {
        val out = mutableListOf<LibraryEntry>()
        val where = if (botId > 0L) "bot_id = ?" else null
        val args = if (botId > 0L) arrayOf(botId.toString()) else null
        readableDatabase.query("library_items", libraryCols, where, args, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(readLibrary(c))
        }
        return out
    }

    /** Adds one item. Files, images, pages and links with the same ref in the same bot are updated, not duplicated. */
    fun addLibrary(botId: Long, kind: String, title: String, ref: String, preview: String, at: Long): Long {
        val cleanTitle = title.trim().ifBlank { LibraryRules.kindLabel(kind) }
        if (kind != LibraryRules.RESULT && ref.isNotBlank()) {
            readableDatabase.query("library_items", arrayOf("id"), "bot_id = ? AND kind = ? AND ref = ?", arrayOf(botId.toString(), kind, ref), null, null, "id ASC", "1").use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(0)
                    val v = ContentValues().apply { put("title", cleanTitle); put("preview", preview); put("updated_at", at.coerceAtLeast(1L)) }
                    writableDatabase.update("library_items", v, "id = ?", arrayOf(id.toString()))
                    return id
                }
            }
        }
        val v = ContentValues().apply {
            put("bot_id", botId); put("kind", kind); put("title", cleanTitle); put("ref", ref); put("preview", preview)
            put("created_at", at); put("pinned", 0); put("updated_at", at.coerceAtLeast(1L))
        }
        return writableDatabase.insert("library_items", null, v)
    }

    /** Adds a link found in a bot message once per bot and URL. */
    fun ensureLibraryLink(botId: Long, url: String, preview: String, at: Long): Long =
        addLibrary(botId, LibraryRules.LINK, LibraryRules.host(url), url, preview, at)

    fun renameLibrary(id: Long, title: String, at: Long) {
        val v = ContentValues().apply { put("title", title.trim()); put("updated_at", at.coerceAtLeast(1L)) }
        writableDatabase.update("library_items", v, "id = ?", arrayOf(id.toString()))
    }

    fun setLibraryPinned(id: Long, pinned: Boolean, at: Long) {
        val v = ContentValues().apply { put("pinned", if (pinned) 1 else 0); put("updated_at", at.coerceAtLeast(1L)) }
        writableDatabase.update("library_items", v, "id = ?", arrayOf(id.toString()))
    }

    fun deleteLibrary(id: Long) {
        writableDatabase.delete("library_items", "id = ?", arrayOf(id.toString()))
    }

    fun syncLibraryRows(): List<SyncLibraryRow> {
        val out = mutableListOf<SyncLibraryRow>()
        readableDatabase.query("library_items", libraryCols, null, null, null, null, "id ASC").use { c ->
            while (c.moveToNext()) {
                val e = readLibrary(c)
                out.add(SyncLibraryRow(e.id, e.botId, e.kind, e.title, e.ref, e.preview, e.at, e.pinned, e.updatedAt))
            }
        }
        return out
    }

    fun syncLibraryAdd(botId: Long, kind: String, title: String, ref: String, preview: String, createdAt: Long, pinned: Boolean, updatedAt: Long): Long {
        val v = ContentValues().apply {
            put("bot_id", botId); put("kind", kind); put("title", title); put("ref", ref); put("preview", preview)
            put("created_at", createdAt); put("pinned", if (pinned) 1 else 0); put("updated_at", updatedAt)
        }
        return writableDatabase.insert("library_items", null, v)
    }

    fun syncLibraryUpdate(id: Long, botId: Long, kind: String, title: String, ref: String, preview: String, createdAt: Long, pinned: Boolean, updatedAt: Long): Boolean {
        val v = ContentValues().apply {
            put("bot_id", botId); put("kind", kind); put("title", title); put("ref", ref); put("preview", preview)
            put("created_at", createdAt); put("pinned", if (pinned) 1 else 0); put("updated_at", updatedAt)
        }
        return writableDatabase.update("library_items", v, "id = ?", arrayOf(id.toString())) > 0
    }

    fun syncLibraryExists(id: Long): Boolean {
        readableDatabase.query("library_items", arrayOf("id"), "id = ?", arrayOf(id.toString()), null, null, null, "1").use { c -> return c.moveToFirst() }
    }

    companion object {
        private const val NAME = "fixer_memory.db"
        private const val VERSION = 8
    }
}
