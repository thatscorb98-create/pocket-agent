package com.corbin.pocketagent

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** SQLite storage in the app's own folder. No account, no sign-in, no cloud. */
class MemoryDb(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION), MemoryBackend, JobStore, AutomationStore {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, learned_at INTEGER NOT NULL, source TEXT NOT NULL)")
        db.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, status TEXT NOT NULL, done TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, created_at INTEGER NOT NULL)")
        createJobs(db)
        createAutomations(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createJobs(db)
        if (oldVersion < 3) createAutomations(db)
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

    override fun addFact(text: String, source: String, at: Long): Long {
        val v = ContentValues().apply {
            put("text", text); put("learned_at", at); put("source", source)
        }
        return writableDatabase.insert("facts", null, v)
    }

    override fun facts(): List<Fact> {
        val out = mutableListOf<Fact>()
        readableDatabase.query("facts", arrayOf("id", "text", "learned_at", "source"), null, null, null, null, "learned_at DESC, id DESC").use { c ->
            while (c.moveToNext()) out.add(Fact(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
        }
        return out
    }

    override fun deleteFact(id: Long) {
        writableDatabase.delete("facts", "id = ?", arrayOf(id.toString()))
    }

    override fun addTask(text: String, at: Long): Long {
        val v = ContentValues().apply {
            put("text", text); put("status", TaskStatus.OPEN); put("done", ""); put("updated_at", at)
        }
        return writableDatabase.insert("tasks", null, v)
    }

    override fun openTasks(): List<TaskItem> {
        val out = mutableListOf<TaskItem>()
        readableDatabase.query(
            "tasks", arrayOf("id", "text", "status", "done", "updated_at"),
            "status IN (?, ?)", arrayOf(TaskStatus.OPEN, TaskStatus.WORKING), null, null, "updated_at DESC, id DESC"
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

    override fun addMessage(role: String, content: String, at: Long) {
        val v = ContentValues().apply {
            put("role", role); put("content", content); put("created_at", at)
        }
        writableDatabase.insert("messages", null, v)
    }

    override fun recentMessages(limit: Int): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        readableDatabase.query(
            "messages", arrayOf("role", "content"), null, null, null, null, "id DESC", limit.toString()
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

    companion object {
        private const val NAME = "fixer_memory.db"
        private const val VERSION = 3
    }
}
