package com.corbin.pocketagent

import java.io.File
import java.util.Locale

/**
 * File tools storage. Normal mode writes to the app's documents folder.
 * Incognito mode writes only to a temporary folder that is wiped when the mode ends.
 */
class FileStore(
    val docsDir: File,
    val tempDir: File,
    private val incognito: () -> Boolean = { false }
) {
    fun activeDir(): File = if (incognito()) tempDir else docsDir

    /** Keeps only a safe base file name. Returns null when nothing usable is left. */
    fun sanitize(name: String): String? {
        val base = name.trim().substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty() || base == "." || base == "..") return null
        val cleaned = base.replace(Regex("[^A-Za-z0-9 ._\\-]"), "_").trim().trimStart('.')
        if (cleaned.isEmpty()) return null
        return cleaned.take(80)
    }

    fun write(name: String, text: String): String {
        val clean = sanitize(name) ?: return "Error: write_file needs a plain file name, for example notes.txt."
        val dir = activeDir()
        dir.mkdirs()
        val file = File(dir, clean)
        file.writeText(text, Charsets.UTF_8)
        val where = if (incognito()) "the temporary incognito folder (wiped when you leave this mode)" else "the app's documents folder"
        return "Wrote $clean (${file.length()} bytes) to $where."
    }

    fun list(): String {
        val files = activeDir().listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
        if (files.isEmpty()) return "No files yet."
        return files.joinToString("\n") { "${it.name} (${it.length()} bytes)" }
    }

    fun find(name: String): File? {
        val clean = sanitize(name) ?: return null
        val file = File(activeDir(), clean)
        return if (file.isFile) file else null
    }

    fun wipeTemp() {
        tempDir.deleteRecursively()
    }

    companion object {
        fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "txt", "md", "csv", "log", "json" -> "text/plain"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }
}
