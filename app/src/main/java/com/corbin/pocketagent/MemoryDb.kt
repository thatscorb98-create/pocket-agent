package com.corbin.pocketagent

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** SQLite storage in the app's own folder. No account, no sign-in, no cloud. */
class MemoryDb(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION), MemoryBackend {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, learned_at INTEGER NOT NULL, source TEXT NOT NULL)")
        db.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, status TEXT NOT NULL, done TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, created_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first schema. Future versions migrate here.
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
        private const val VERSION = 1
    }
}
