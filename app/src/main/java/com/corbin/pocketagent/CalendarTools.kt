package com.corbin.pocketagent

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class CalendarException(message: String) : Exception(message)

data class CalEvent(
    val id: Long,
    val title: String,
    val location: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
    val calendarName: String = "",
    val source: String = "phone",
    val googleId: String = ""
)

/** Pure date, validation and Google Calendar API rules. Unit-testable without Android. */
object CalendarRules {
    const val GOOGLE_BASE = "https://www.googleapis.com/calendar/v3/calendars/primary/events"

    private val FORMATS = listOf(
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd'T'HH:mm",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HHmm"
    )

    fun parseDateTime(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val t = text.trim()
        for (p in FORMATS) {
            try {
                val dt = LocalDateTime.parse(t, DateTimeFormatter.ofPattern(p, Locale.US))
                return dt.atZone(zone).toInstant().toEpochMilli()
            } catch (e: Exception) {
            }
        }
        return null
    }

    fun rfc3339(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(ms), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun parseRfc3339(text: String): Long? = try {
        OffsetDateTime.parse(text).toInstant().toEpochMilli()
    } catch (e: Exception) {
        try {
            Instant.parse(text).toEpochMilli()
        } catch (e2: Exception) {
            null
        }
    }

    fun formatInput(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US))

    fun formatDisplay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone).format(DateTimeFormatter.ofPattern("EEE MMM d, HH:mm", Locale.US))

    /** Cleartext validation for the event form. Returns an error line or null. */
    fun validate(title: String, startMs: Long?, endMs: Long?, startText: String = "", endText: String = ""): String? {
        if (title.trim().isEmpty()) return "Add a title for the event."
        if (startMs == null) return "Start time is not valid${if (startText.isNotBlank()) " (\"$startText\")" else ""}. Use 2026-12-25 09:00."
        if (endMs == null) return "End time is not valid${if (endText.isNotBlank()) " (\"$endText\")" else ""}. Use 2026-12-25 10:00."
        if (endMs <= startMs) return "The end time must be after the start time."
        return null
    }

    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    fun listUrl(base: String, timeMinMs: Long, timeMaxMs: Long, max: Int, zone: ZoneId = ZoneId.systemDefault()): String =
        "$base?timeMin=${enc(rfc3339(timeMinMs, zone))}&timeMax=${enc(rfc3339(timeMaxMs, zone))}" +
            "&singleEvents=true&orderBy=startTime&maxResults=${max.coerceIn(1, 50)}"

    fun eventUrl(base: String, id: String): String = "$base/${enc(id)}"

    fun eventJson(title: String, startMs: Long, endMs: Long, location: String, description: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val o = JSONObject()
            .put("summary", title.trim())
            .put("start", JSONObject().put("dateTime", rfc3339(startMs, zone)))
            .put("end", JSONObject().put("dateTime", rfc3339(endMs, zone)))
        if (location.trim().isNotEmpty()) o.put("location", location.trim())
        if (description.trim().isNotEmpty()) o.put("description", description.trim())
        return o.toString()
    }

    fun parseEvent(o: JSONObject): CalEvent? {
        val id = o.optString("id", "")
        if (id.isEmpty()) return null
        val startObj = o.optJSONObject("start")
        val endObj = o.optJSONObject("end")
        val start = startObj?.optString("dateTime", "")?.takeIf { it.isNotBlank() }?.let { parseRfc3339(it) }
            ?: startObj?.optString("date", "")?.let { d -> parseDateTime("$d 00:00") }
        val end = endObj?.optString("dateTime", "")?.takeIf { it.isNotBlank() }?.let { parseRfc3339(it) }
            ?: endObj?.optString("date", "")?.let { d -> parseDateTime("$d 00:00") }
        if (start == null) return null
        return CalEvent(
            id = 0L,
            title = o.optString("summary", "(no title)").ifBlank { "(no title)" },
            location = o.optString("location", ""),
            description = o.optString("description", ""),
            startMs = start,
            endMs = end ?: start,
            source = "google",
            googleId = id
        )
    }

    fun parseList(json: String): List<CalEvent> {
        val out = mutableListOf<CalEvent>()
        try {
            val arr = JSONObject(json).optJSONArray("items") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("status", "") == "cancelled") continue
                parseEvent(o)?.let { out.add(it) }
            }
        } catch (e: Exception) {
        }
        return out.sortedBy { it.startMs }
    }

    fun formatForModel(events: List<CalEvent>): String {
        if (events.isEmpty()) return "No events found in that range."
        return events.joinToString("\n") { e ->
            val where = if (e.location.isNotBlank()) " at ${e.location}" else ""
            val idLabel = if (e.source == "google") e.googleId else e.id.toString()
            "- [${e.source}:$idLabel] ${e.title} | ${formatDisplay(e.startMs)} to ${formatDisplay(e.endMs)}$where"
        }
    }
}

/** Google Calendar API client. Throws CalendarException with plain messages. */
class GoogleCalendarClient(
    private val baseUrl: String = CalendarRules.GOOGLE_BASE,
    private val tokenProvider: suspend (requiredScope: String) -> String,
    private val rest: GoogleRest = GoogleRest(),
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    private suspend fun token(): String = try {
        tokenProvider(GoogleScopes.CALENDAR_EVENTS)
    } catch (e: OAuthException) {
        throw CalendarException(e.message ?: "Google Calendar is not connected.")
    }

    suspend fun list(timeMinMs: Long, timeMaxMs: Long, max: Int = 25): List<CalEvent> {
        val t = token()
        val res = rest.get(CalendarRules.listUrl(baseUrl, timeMinMs, timeMaxMs, max, zone), t)
        if (!res.ok) throw CalendarException(GoogleRest.errorMessage(res, "Google Calendar list"))
        return CalendarRules.parseList(res.body)
    }

    suspend fun create(title: String, startMs: Long, endMs: Long, location: String, description: String): String {
        val t = token()
        val res = rest.post(baseUrl, t, CalendarRules.eventJson(title, startMs, endMs, location, description, zone))
        if (!res.ok) throw CalendarException(GoogleRest.errorMessage(res, "Google Calendar create"))
        return try {
            JSONObject(res.body).optString("id", "")
        } catch (e: Exception) {
            ""
        }
    }

    suspend fun update(id: String, title: String, startMs: Long, endMs: Long, location: String, description: String): Boolean {
        val t = token()
        val res = rest.patch(CalendarRules.eventUrl(baseUrl, id), t, CalendarRules.eventJson(title, startMs, endMs, location, description, zone))
        if (!res.ok) throw CalendarException(GoogleRest.errorMessage(res, "Google Calendar edit"))
        return true
    }

    suspend fun delete(id: String): Boolean {
        val t = token()
        val res = rest.delete(CalendarRules.eventUrl(baseUrl, id), t)
        if (!res.ok) throw CalendarException(GoogleRest.errorMessage(res, "Google Calendar delete"))
        return true
    }

    companion object {
        fun forContext(context: Context): GoogleCalendarClient = GoogleCalendarClient(
            baseUrl = CalendarRules.GOOGLE_BASE,
            tokenProvider = { scope -> GoogleAuth.accessToken(context, scope) }
        )
    }
}

/** Reads and writes the phone's own calendar through the Calendar Provider. Works with no sign-in. */
object PhoneCalendar {
    const val PERM_READ = Manifest.permission.READ_CALENDAR
    const val PERM_WRITE = Manifest.permission.WRITE_CALENDAR

    fun hasRead(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERM_READ) == PackageManager.PERMISSION_GRANTED

    fun hasWrite(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERM_WRITE) == PackageManager.PERMISSION_GRANTED

    fun list(context: Context, fromMs: Long, toMs: Long, limit: Int = 40): List<CalEvent> {
        if (!hasRead(context)) throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        val out = mutableListOf<CalEvent>()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(fromMs.toString())
            .appendPath(toMs.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME
        )
        try {
            context.contentResolver.query(uri, projection, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    out.add(
                        CalEvent(
                            id = c.getLong(0),
                            title = c.getString(1) ?: "(no title)",
                            location = c.getString(2).orEmpty(),
                            description = c.getString(3).orEmpty(),
                            startMs = c.getLong(4),
                            endMs = c.getLong(5),
                            calendarName = c.getString(6).orEmpty(),
                            source = "phone"
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        }
        return out
    }

    /** Finds a writable local or synced calendar. Creates a local "Rook" calendar if the phone has none. */
    private fun writableCalendarId(context: Context): Long? {
        val cr = context.contentResolver
        val proj = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.VISIBLE)
        runCatching {
            cr.query(CalendarContract.Calendars.CONTENT_URI, proj, CalendarContract.Calendars.DELETED + " = 0", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val level = c.getInt(1)
                    val visible = c.getInt(2)
                    if (visible == 1 && level >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) return c.getLong(0)
                }
            }
        }
        return createLocalCalendar(context)
    }

    private fun createLocalCalendar(context: Context): Long? {
        val accountName = "Rook"
        val accountType = "LOCAL"
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, accountType)
            put(CalendarContract.Calendars.NAME, "Rook")
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "Rook")
            put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF0A84FF.toInt())
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, ZoneId.systemDefault().id)
        }
        val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, accountType)
            .build()
        return try {
            context.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
    }

    fun create(context: Context, title: String, startMs: Long, endMs: Long, location: String, description: String): Long {
        if (!hasWrite(context)) throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        val calId = writableCalendarId(context) ?: throw CalendarException("No writable calendar was found on this phone. Add a calendar account in the Calendar app first.")
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, title.trim())
            put(CalendarContract.Events.DTSTART, startMs)
            put(CalendarContract.Events.DTEND, endMs)
            put(CalendarContract.Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            put(CalendarContract.Events.EVENT_LOCATION, location.trim())
            put(CalendarContract.Events.DESCRIPTION, description.trim())
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
        val uri = try {
            context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        } catch (e: SecurityException) {
            throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        }
        return uri?.lastPathSegment?.toLongOrNull()
            ?: throw CalendarException("Could not create the event in the phone calendar.")
    }

    fun update(context: Context, id: Long, title: String, startMs: Long, endMs: Long, location: String, description: String): Boolean {
        if (!hasWrite(context)) throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        val values = ContentValues().apply {
            put(CalendarContract.Events.TITLE, title.trim())
            put(CalendarContract.Events.DTSTART, startMs)
            put(CalendarContract.Events.DTEND, endMs)
            put(CalendarContract.Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            put(CalendarContract.Events.EVENT_LOCATION, location.trim())
            put(CalendarContract.Events.DESCRIPTION, description.trim())
        }
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        val rows = try {
            context.contentResolver.update(uri, values, null, null)
        } catch (e: SecurityException) {
            throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        }
        if (rows <= 0) throw CalendarException("That event was not found in the phone calendar.")
        return true
    }

    fun delete(context: Context, id: Long): Boolean {
        if (!hasWrite(context)) throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        val rows = try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: SecurityException) {
            throw CalendarException("Calendar permission is off. Open Tools > Calendar and allow calendar access.")
        }
        if (rows <= 0) throw CalendarException("That event was not found in the phone calendar.")
        return true
    }
}
