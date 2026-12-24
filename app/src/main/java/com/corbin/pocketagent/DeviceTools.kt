package com.corbin.pocketagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

class VisionException(message: String) : Exception(message)

/** Photo understanding and text extraction through the built-in vision model (Gemini in Normal mode). */
object Vision {
    fun attachmentFromFile(file: File): Attachment {
        if (!file.isFile) throw VisionException("No file named ${file.name}.")
        if (file.length() > AttachmentRules.MAX_IMAGE_BYTES) throw VisionException(AttachmentRules.tooLargeMessage())
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw VisionException("Rook could not read that image.")
        val opts = BitmapFactory.Options().apply { inSampleSize = AttachmentRules.sampleSize(bounds.outWidth, bounds.outHeight) }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: throw VisionException("Rook could not read that image.")
        val (w, h) = AttachmentRules.fit(bmp.width, bmp.height)
        val scaled = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        return Attachment(file.name, "image/jpeg", base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    suspend fun ask(question: String, file: File, endpoints: List<Endpoint> = BuiltInKeys.normalEndpoints()): String {
        val att = attachmentFromFile(file)
        val eps = Endpoints.forAttachments(endpoints, hasImages = true)
        if (eps.isEmpty()) throw VisionException("No vision model is available in this build.")
        val client = ModelClient()
        var last: Exception? = null
        for (ep in eps) {
            try {
                return client.chat(
                    ep,
                    "You are Rook. Answer using only what is visible in the image. Be exact. If something is not visible, say so plainly.",
                    listOf(ChatMessage("user", question, listOf(att)))
                )
            } catch (e: Exception) {
                last = e
            }
        }
        throw VisionException(last?.message ?: "The vision model did not answer.")
    }

    suspend fun extractText(file: File, endpoints: List<Endpoint> = BuiltInKeys.normalEndpoints()): String {
        val raw = ask(
            "Extract all readable text from this image exactly as it appears. Keep line breaks and numbers exact. Return only the text. If there is no readable text, reply exactly: NO TEXT",
            file, endpoints
        )
        val t = raw.trim()
        return if (t.isBlank() || t.uppercase().startsWith("NO TEXT")) "No readable text was found in this image." else t
    }

    suspend fun summarize(text: String, instruction: String, endpoints: List<Endpoint> = BuiltInKeys.normalEndpoints()): String {
        if (endpoints.isEmpty()) throw VisionException("This build has no built-in model key, so the summary could not run.")
        val client = ModelClient()
        var last: Exception? = null
        for (ep in endpoints) {
            try {
                return client.chat(
                    ep,
                    "You are Rook. Use only the data in the message. Never invent values or rows that are not there.",
                    listOf(ChatMessage("user", instruction.trim() + "\n\n" + text))
                )
            } catch (e: Exception) {
                last = e
            }
        }
        throw VisionException(last?.message ?: "The model did not answer.")
    }
}

interface GmailOps {
    suspend fun search(query: String, max: Int): String
    suspend fun read(id: String): String
    suspend fun send(to: String, subject: String, body: String): String
    suspend fun draft(to: String, subject: String, body: String): String
}

interface CalendarOps {
    suspend fun phoneList(days: Int): String
    suspend fun phoneCreate(title: String, startMs: Long, endMs: Long, location: String, description: String): String
    suspend fun phoneUpdate(id: Long, title: String, startMs: Long, endMs: Long, location: String, description: String): String
    suspend fun phoneDelete(id: Long): String
    suspend fun googleList(days: Int): String
    suspend fun googleCreate(title: String, startMs: Long, endMs: Long, location: String, description: String): String
    suspend fun googleUpdate(id: String, title: String, startMs: Long, endMs: Long, location: String, description: String): String
    suspend fun googleDelete(id: String): String
}

interface ContactOps {
    fun search(query: String): String
    fun sendSms(number: String, message: String): String
    fun openSmsDraft(number: String, message: String): String
    fun shareText(text: String): String
}

interface AutomationToolOps {
    fun create(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): String
    fun list(): String
    fun pause(id: Long): String
    fun resume(id: Long): String
    fun runNow(id: Long): String
    fun history(id: Long): String
    fun delete(id: Long): String
}

interface VisionOps {
    suspend fun readImage(file: File, question: String): String
    suspend fun extractText(file: File): String
    suspend fun summarizeSheet(file: File): String
}

private fun ctx(): Context? = JobApp.context

object RealGmailOps : GmailOps {
    private fun client(): GmailClient {
        val c = ctx() ?: throw GmailException("Gmail is not ready. Open the Rook app and try again.")
        return GmailClient.forContext(c)
    }

    override suspend fun search(query: String, max: Int): String = try {
        val msgs = client().search(query, max)
        if (msgs.isEmpty()) "No Gmail messages matched \"${query.trim()}\"." + (if (query.isBlank()) " Your inbox is empty." else "")
        else "Found ${msgs.size} message(s):\n" + msgs.mapIndexed { i, m -> GmailRules.listLine(i, m) }.joinToString("\n")
    } catch (e: GmailException) {
        "Error: ${e.message}"
    }

    override suspend fun read(id: String): String = try {
        "Error: gmail_read needs a message id." .let { if (id.isBlank()) it else GmailRules.formatMessageForModel(client().get(id)) }
    } catch (e: GmailException) {
        "Error: ${e.message}"
    }

    override suspend fun send(to: String, subject: String, body: String): String = try {
        val sentId = client().send(to, subject, body)
        "Sent the email to $to." + if (sentId.isNotBlank()) " Gmail message id: $sentId." else ""
    } catch (e: GmailException) {
        "Error: ${e.message}"
    }

    override suspend fun draft(to: String, subject: String, body: String): String = try {
        val id = client().createDraft(to, subject, body)
        "Saved the draft in Gmail (draft id: ${id.ifBlank { "unknown" }}). It was not sent."
    } catch (e: GmailException) {
        "Error: ${e.message}"
    }
}

object RealCalendarOps : CalendarOps {
    private fun c(): Context = ctx() ?: throw CalendarException("Calendar is not ready. Open the Rook app and try again.")

    override suspend fun phoneList(days: Int): String = try {
        val now = System.currentTimeMillis()
        val end = now + days.coerceIn(1, 60) * 86_400_000L
        val events = withContext(Dispatchers.IO) { PhoneCalendar.list(c(), now, end) }
        CalendarRules.formatForModel(events)
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun phoneCreate(title: String, startMs: Long, endMs: Long, location: String, description: String): String = try {
        val id = withContext(Dispatchers.IO) { PhoneCalendar.create(c(), title, startMs, endMs, location, description) }
        "Created phone calendar event \"$title\" (id $id): ${CalendarRules.formatDisplay(startMs)} to ${CalendarRules.formatDisplay(endMs)}."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun phoneUpdate(id: Long, title: String, startMs: Long, endMs: Long, location: String, description: String): String = try {
        withContext(Dispatchers.IO) { PhoneCalendar.update(c(), id, title, startMs, endMs, location, description) }
        "Updated phone calendar event $id: \"$title\", ${CalendarRules.formatDisplay(startMs)} to ${CalendarRules.formatDisplay(endMs)}."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun phoneDelete(id: Long): String = try {
        withContext(Dispatchers.IO) { PhoneCalendar.delete(c(), id) }
        "Deleted phone calendar event $id."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    private fun google(): GoogleCalendarClient {
        val context = ctx() ?: throw CalendarException("Google Calendar is not ready. Open the Rook app and try again.")
        return GoogleCalendarClient.forContext(context)
    }

    override suspend fun googleList(days: Int): String = try {
        val now = System.currentTimeMillis()
        val end = now + days.coerceIn(1, 60) * 86_400_000L
        CalendarRules.formatForModel(google().list(now, end, 25))
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun googleCreate(title: String, startMs: Long, endMs: Long, location: String, description: String): String = try {
        val id = google().create(title, startMs, endMs, location, description)
        "Created Google Calendar event \"$title\" (id $id): ${CalendarRules.formatDisplay(startMs)} to ${CalendarRules.formatDisplay(endMs)}."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun googleUpdate(id: String, title: String, startMs: Long, endMs: Long, location: String, description: String): String = try {
        google().update(id, title, startMs, endMs, location, description)
        "Updated Google Calendar event $id: \"$title\"."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }

    override suspend fun googleDelete(id: String): String = try {
        google().delete(id)
        "Deleted Google Calendar event $id."
    } catch (e: CalendarException) {
        "Error: ${e.message}"
    }
}

object RealContactOps : ContactOps {
    override fun search(query: String): String {
        val c = ctx() ?: return "Error: Contacts are not ready. Open the Rook app and try again."
        return try {
            ContactsRules.shortList(ContactsRepository.search(c, query, 12))
        } catch (e: ContactException) {
            "Error: ${e.message}"
        }
    }

    override fun sendSms(number: String, message: String): String {
        val c = ctx() ?: return "Error: SMS is not ready. Open the Rook app and try again."
        return try {
            ContactsRepository.sendSms(c, number, message)
        } catch (e: ContactException) {
            "Error: ${e.message}"
        }
    }

    override fun openSmsDraft(number: String, message: String): String {
        val c = ctx() ?: return "Error: Messaging is not ready. Open the Rook app and try again."
        return AppOpener.openSmsDraft(c, number, message)
    }

    override fun shareText(text: String): String {
        val c = ctx() ?: return "Error: Sharing is not ready. Open the Rook app and try again."
        return AppOpener.shareText(c, text)
    }
}

object RealAutomationOps : AutomationToolOps {
    override fun create(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): String {
        val c = ctx() ?: return "Error: Tasks are not ready. Open the Rook app and try again."
        return AutomationScheduler.create(c, title, kind, source, instruction, intervalMinutes).message
    }

    override fun list(): String {
        val c = ctx() ?: return "Error: Tasks are not ready. Open the Rook app and try again."
        val tasks = MemoryDb(c).automations()
        if (tasks.isEmpty()) return "No tasks yet."
        return tasks.joinToString("\n") { t ->
            "- [#${t.id}] ${t.title} | ${AutomationRules.scheduleLabel(t)} | source: ${AutomationKind.label(t.kind)} ${t.source.take(80)} | last run: ${AutomationRules.timeLabel(t.lastRunAt)}" +
                if (t.lastResult.isNotBlank()) " | last result: ${t.lastResult.replace(Regex("\\s+"), " ").take(140)}" else ""
        }
    }

    override fun pause(id: Long): String = ctx()?.let { AutomationScheduler.pause(it, id) }?.let { if (it.startsWith("Paused") || it.startsWith("already")) it else "Error: $it" } ?: "Error: Tasks are not ready."
    override fun resume(id: Long): String = ctx()?.let { AutomationScheduler.resume(it, id) }?.let { if (it.startsWith("Resumed") || it.startsWith("already")) it else "Error: $it" } ?: "Error: Tasks are not ready."
    override fun runNow(id: Long): String = ctx()?.let { AutomationScheduler.runNow(it, id) }?.let { if (it.startsWith("Started")) it else "Error: $it" } ?: "Error: Tasks are not ready."
    override fun delete(id: Long): String = ctx()?.let { AutomationScheduler.delete(it, id) }?.let { if (it.startsWith("Deleted")) it else "Error: $it" } ?: "Error: Tasks are not ready."

    override fun history(id: Long): String {
        val c = ctx() ?: return "Error: Tasks are not ready."
        val db = MemoryDb(c)
        val t = db.automation(id) ?: return "Error: task #$id was not found."
        val controller = AutomationController(store = db)
        return controller.historyText(t, 8)
    }
}

object RealVisionOps : VisionOps {
    override suspend fun readImage(file: File, question: String): String = try {
        Vision.ask(question, file)
    } catch (e: VisionException) {
        "Error: ${e.message}"
    }

    override suspend fun extractText(file: File): String = try {
        Vision.extractText(file)
    } catch (e: VisionException) {
        "Error: ${e.message}"
    }

    override suspend fun summarizeSheet(file: File): String = try {
        val sheets = SheetReader.readFile(file)
        val text = sheets.joinToString("\n\n") { s -> "Sheet: ${s.name} (${SheetReader.dimensions(s.rows)})\n${SheetReader.toMarkdown(s.rows, 80, 16)}" }.take(14000)
        Vision.summarize(text, "Summarize this spreadsheet for Corbin in 2 to 5 short sentences. Mention the columns, the row count, and any totals, patterns or outliers that are really in the data.")
    } catch (e: Exception) {
        "Error: ${e.message ?: "could not summarize the sheet"}"
    }
}
