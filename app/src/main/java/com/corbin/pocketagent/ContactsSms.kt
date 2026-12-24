package com.corbin.pocketagent

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Contact(val id: Long, val name: String, val number: String, val label: String = "")
data class SmsItem(val id: Long, val address: String, val body: String, val dateMs: Long)

class ContactException(message: String) : Exception(message)

/** Pure contact search, phone normalization and SMS rules. Unit-testable without Android. */
object ContactsRules {
    fun normalizePhone(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val sb = StringBuilder()
        for ((i, ch) in t.withIndex()) {
            when {
                ch.isDigit() -> sb.append(ch)
                ch == '+' && i == 0 -> sb.append(ch)
                ch == ' ' || ch == '-' || ch == '(' || ch == ')' || ch == '.' || ch == '\u00A0' -> {}
                else -> return null
            }
        }
        val digits = sb.count { it.isDigit() }
        if (digits < 3 || digits > 15) return null
        return sb.toString()
    }

    /** Ranked contact search: prefix of name first, then any word prefix, then contains in name or number. */
    fun search(contacts: List<Contact>, query: String, limit: Int = 30): List<Contact> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return contacts.take(limit)
        val digits = q.filter { it.isDigit() }
        val scored = contacts.mapNotNull { c ->
            val name = c.name.lowercase(Locale.US)
            val number = c.number.filter { it.isDigit() }
            val score = when {
                name.startsWith(q) -> 0
                name.split(" ", "-", "_").any { it.startsWith(q) } -> 1
                name.contains(q) -> 2
                digits.length >= 2 && number.contains(digits) -> 3
                else -> -1
            }
            if (score >= 0) c to score else null
        }
        return scored.sortedWith(compareBy<Pair<Contact, Int>> { it.second }.thenBy { it.first.name.lowercase(Locale.US) })
            .take(limit).map { it.first }
    }

    fun validateMessage(recipient: String, message: String): String? {
        if (normalizePhone(recipient) == null) return "Pick a contact with a valid phone number first."
        if (message.trim().isEmpty()) return "Write the message first."
        if (message.length > 1600) return "That message is too long. Keep it under 1600 characters."
        return null
    }

    /** The exact text shown before any SMS is sent. */
    fun confirmationText(recipientName: String, number: String, message: String): String =
        "To: ${recipientName.ifBlank { number }} ($number)\n\n${message.trim()}"

    /** Splits a long SMS at 153 chars per part when it needs more than one part. */
    fun splitMessage(message: String, singleMax: Int = 160, multiMax: Int = 153): List<String> {
        if (message.length <= singleMax) return listOf(message)
        val out = mutableListOf<String>()
        var rest = message
        while (rest.length > multiMax) {
            var cut = rest.lastIndexOf(' ', multiMax)
            if (cut < multiMax / 2) cut = multiMax
            out.add(rest.substring(0, cut).trimEnd())
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }

    fun shortList(contacts: List<Contact>): String {
        if (contacts.isEmpty()) return "No contacts found."
        return contacts.joinToString("\n") { "- ${it.name}: ${it.number}" }
    }
}

/** Reads contacts and SMS from the phone. Permissions are requested at the point of use. */
object ContactsRepository {
    const val PERM_CONTACTS = Manifest.permission.READ_CONTACTS
    const val PERM_SEND_SMS = Manifest.permission.SEND_SMS
    const val PERM_READ_SMS = Manifest.permission.READ_SMS

    fun hasPermission(context: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    fun search(context: Context, query: String, limit: Int = 40): List<Contact> {
        if (!hasPermission(context, PERM_CONTACTS)) throw ContactException("Contacts permission is off. Open Tools > Contacts and allow contacts access.")
        val cr = context.contentResolver
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val q = query.trim()
        val selection: String?
        val args: Array<String>?
        if (q.isEmpty()) {
            selection = null
            args = null
        } else {
            selection = "(${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?)"
            args = arrayOf("%$q%", "%$q%")
        }
        val raw = LinkedHashMap<String, Contact>()
        try {
            cr.query(uri, projection, selection, args, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")?.use { c ->
                while (c.moveToNext() && raw.size < limit * 3) {
                    val name = c.getString(1)?.trim().orEmpty()
                    val number = c.getString(2)?.trim().orEmpty()
                    if (number.isEmpty()) continue
                    val key = (name.lowercase(Locale.US) + "|" + number.filter { it.isDigit() }.takeLast(10))
                    if (!raw.containsKey(key)) raw[key] = Contact(c.getLong(0), name.ifBlank { number }, number)
                }
            }
        } catch (e: SecurityException) {
            throw ContactException("Contacts permission is off. Open Tools > Contacts and allow contacts access.")
        }
        return ContactsRules.search(raw.values.toList(), q, limit)
    }

    /** Sends an SMS. Returns a plain result line. The caller must show and confirm the exact message first. */
    fun sendSms(context: Context, number: String, message: String): String {
        if (!hasPermission(context, PERM_SEND_SMS)) throw ContactException("SMS permission is off. Open Tools > Contacts and allow SMS.")
        val clean = ContactsRules.normalizePhone(number) ?: throw ContactException("That phone number is not valid.")
        return try {
            @Suppress("DEPRECATION")
            val sms = SmsManager.getDefault()
            val parts = ContactsRules.splitMessage(message.trim())
            if (parts.size <= 1) {
                sms.sendTextMessage(clean, null, parts.first(), null, null)
            } else {
                sms.sendMultipartTextMessage(clean, null, ArrayList(parts), null, null)
            }
            "SMS handed to Android for sending to $clean (${parts.size} part${if (parts.size == 1) "" else "s"})."
        } catch (e: SecurityException) {
            throw ContactException("SMS permission is off. Open Tools > Contacts and allow SMS.")
        } catch (e: Exception) {
            throw ContactException("Could not send the SMS: ${e.message ?: "unknown error"}")
        }
    }

    fun recentSms(context: Context, limit: Int = 15): List<SmsItem> {
        if (!hasPermission(context, PERM_READ_SMS)) throw ContactException("SMS read permission is off. Tap the button again and allow it to read recent messages.")
        val out = mutableListOf<SmsItem>()
        try {
            context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("_id", "address", "body", "date"),
                null, null, "date DESC"
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    out.add(SmsItem(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3)))
                }
            }
        } catch (e: SecurityException) {
            throw ContactException("SMS read permission is off. Tap the button again and allow it to read recent messages.")
        }
        return out
    }
}

/** Pure builders for app deep links. Where an app has no public API, Rook opens it with the message ready. */
object IntentRules {
    fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    fun spotifyUri(action: String, query: String = ""): String {
        val q = enc(query.trim())
        return when (action) {
            "search" -> if (q.isEmpty()) "spotify:" else "spotify:search:$q"
            "play" -> "spotify:play"
            "pause" -> "spotify:pause"
            else -> "spotify:"
        }
    }

    fun mapsUri(action: String, query: String = ""): String {
        val q = enc(query.trim())
        return when (action) {
            "search" -> if (q.isEmpty()) "geo:0,0" else "geo:0,0?q=$q"
            "navigate" -> if (q.isEmpty()) "google.navigation:q=" else "google.navigation:q=$q"
            else -> "geo:0,0"
        }
    }

    fun smsUri(number: String, body: String): String {
        val clean = ContactsRules.normalizePhone(number) ?: number.trim()
        return "smsto:$clean?sms_body=${enc(body)}"
    }

    fun mapsPackage(): String = "com.google.android.apps.maps"
    fun spotifyPackage(): String = "com.spotify.music"
}

/** Opens external apps. Used by shortcuts and messaging tools. Never pretends an app sent something. */
object AppOpener {
    fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: Exception) {
        // Package visibility may hide an app; fall back to asking whether its launch intent resolves.
        try {
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        } catch (e2: Exception) {
            false
        }
    }

    /** Opens a VIEW intent. Returns a plain line. */
    fun openUri(context: Context, uri: String, packageName: String? = null): String {
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            if (packageName != null) i.setPackage(packageName)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            "Opened."
        } catch (e: Exception) {
            if (packageName != null) {
                try {
                    val web = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                    web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(web)
                    "Opened in the browser."
                } catch (e2: Exception) {
                    "Could not open that app."
                }
            } else {
                "Could not open that app."
            }
        }
    }

    /** Opens the default SMS app with the message ready. The user must press send. */
    fun openSmsDraft(context: Context, number: String, body: String): String {
        return try {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse(IntentRules.smsUri(number, body)))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            "Opened the messaging app with the message ready. You must press send there."
        } catch (e: Exception) {
            "Could not open a messaging app for that SMS draft."
        }
    }

    /** Opens the Android share sheet with text. The user picks the app and presses send there. */
    fun shareText(context: Context, text: String): String {
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(send, "Send with")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            "Chose an app in the share sheet. The app opens with the message ready. You must press send there."
        } catch (e: Exception) {
            "Could not open the share sheet."
        }
    }

    /** The notes app that handles new notes, if any. */
    fun notesAppLabel(context: Context): String? {
        return try {
            val i = Intent("android.intent.action.CREATE_NOTE")
            val r = context.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            r?.activityInfo?.packageName?.takeIf { it != "android" }?.let { appLabel(context, it) }
        } catch (e: Exception) {
            null
        }
    }

    fun newNote(context: Context, text: String): String {
        return try {
            val i = Intent("android.intent.action.CREATE_NOTE").apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, "Rook note")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
            "Opened the notes app with a new note ready. You must tap save there."
        } catch (e: Exception) {
            try {
                shareText(context, text)
            } catch (e2: Exception) {
                "No notes app is installed that accepts new notes. Install a notes app, or use Rook's own notes."
            }
        }
    }

    fun appLabel(context: Context, pkg: String): String = try {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        context.packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg
    }

    fun timeLabel(ms: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(ms))
}

/** Reads the Android notes role / recent SMS helpers used by the UI. */
object NotesStatus {
    fun label(context: Context): String = AppOpener.notesAppLabel(context) ?: "No notes app is set up"
}
