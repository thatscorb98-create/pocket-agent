package com.corbin.pocketagent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pure rules for the in-app file viewer and share-into-Rook handling. */
object FileViewerRules {
    const val PAGE_BYTES = 64 * 1024
    const val MAX_LOADED_BYTES = 512 * 1024
    const val MAX_SHARED_BYTES = 25 * 1024 * 1024

    val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    val TEXT_EXT = setOf(
        "txt", "md", "markdown", "csv", "json", "yaml", "yml", "log", "tsv", "ini", "conf", "properties",
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "html", "htm", "css", "scss", "xml", "sh", "bat",
        "ps1", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "sql", "swift", "gradle", "toml"
    )

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.US)

    fun isImage(name: String): Boolean = ext(name) in IMAGE_EXT

    fun isText(name: String): Boolean = ext(name) in TEXT_EXT

    /** Viewer kind for a file name. */
    fun kind(name: String): String {
        val e = ext(name)
        return when {
            e in IMAGE_EXT -> "image"
            e in TEXT_EXT -> "text"
            e == "pdf" -> "pdf"
            e == "xlsx" -> "xlsx"
            e == "pptx" -> "pptx"
            e == "docx" -> "docx"
            else -> "other"
        }
    }

    fun typeLabel(name: String, mime: String = ""): String {
        val e = ext(name)
        if (e.isNotBlank()) return e.uppercase(Locale.US)
        return mime.ifBlank { "unknown" }
    }

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024L -> "$bytes bytes"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    /** Name, size, type, date and one plain line for types the viewer cannot show. */
    fun infoText(name: String, bytes: Long, modifiedAt: Long, mime: String = ""): String {
        val date = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.US).format(Date(modifiedAt))
        return "Name: $name\nSize: ${sizeLabel(bytes)} ($bytes bytes)\nType: ${typeLabel(name, mime)}\nDate: $date\n\nRook cannot show this file type yet."
    }

    /** Plain notice when only part of a large text file is loaded. */
    fun partialNotice(loadedBytes: Long, totalBytes: Long, maxLoadedBytes: Int = MAX_LOADED_BYTES): String? {
        if (loadedBytes >= totalBytes) return null
        val loaded = sizeLabel(loadedBytes)
        val total = sizeLabel(totalBytes)
        return if (loadedBytes >= maxLoadedBytes) {
            "Showing the first $loaded of $total. This file is only partly shown."
        } else {
            "Showing $loaded of $total. Scroll down to load more; the rest is not shown yet."
        }
    }

    /** A short chat line after sharing files into Rook. */
    fun savedLine(names: List<String>, incognito: Boolean): String {
        if (names.isEmpty()) return ""
        val where = if (incognito) "Incognito files. They will be deleted when you leave Abliterated mode." else "Files."
        return if (names.size == 1) "Saved ${names[0]} to $where"
        else "Saved ${names.size} files to $where ${names.joinToString(", ")}"
    }

    fun shareErrorLine(name: String, reason: String): String = "Could not save $name: $reason"

    /** Checks shared bytes before saving. Returns null when fine, or a plain reason. */
    fun sharedTooLarge(bytes: Long): String? =
        if (bytes > MAX_SHARED_BYTES) "it is too large (over 25 MB)." else null
}
