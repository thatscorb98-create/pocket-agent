package com.corbin.pocketagent

import java.io.File
import java.util.Locale

data class MakeFileResult(val ok: Boolean, val file: File?, val message: String)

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
    fun sanitize(name: String): String? = sanitizeForFile(name)

    fun write(name: String, text: String): String {
        val clean = sanitize(name) ?: return "Error: write_file needs a plain file name, for example notes.txt."
        val dir = activeDir()
        dir.mkdirs()
        val file = File(dir, clean)
        file.writeText(text, Charsets.UTF_8)
        val where = if (incognito()) "the temporary incognito folder (wiped when you leave this mode)" else "the app's documents folder"
        return "Wrote $clean (${file.length()} bytes) to $where."
    }

    /** Builds a real file (pdf, docx, csv, txt, md, xlsx or pptx), capped at 2 MB, with a safe unique name. */
    fun makeFile(rawName: String, rawFormat: String, content: String): MakeFileResult {
        val format = FileRules.normalizeFormat(rawFormat)
            ?: return MakeFileResult(false, null, "Error: make_file format must be pdf, docx, csv, txt, md, xlsx or pptx.")
        val safeName = FileRules.fileNameFor(rawName, format)
            ?: return MakeFileResult(false, null, "Error: make_file needs a plain file name, for example report.pdf.")
        if (content.toByteArray(Charsets.UTF_8).size > FileRules.MAX_FILE_BYTES) {
            return MakeFileResult(false, null, FileRules.tooLargeMessage("That file"))
        }
        val bytes = try {
            when (format) {
                "pdf" -> PdfMaker.build(content, safeName.substringBeforeLast('.'))
                "docx" -> DocxBuilder.build(content, safeName.substringBeforeLast('.'))
                "csv" -> CsvBuilder.build(content)
                "md", "txt" -> content.toByteArray(Charsets.UTF_8)
                "xlsx" -> XlsxWriter.build(TableInput.sheetsFrom(content, safeName.substringBeforeLast('.')))
                "pptx" -> PptxWriter.build(safeName.substringBeforeLast('.'), Slides.parse(content, safeName.substringBeforeLast('.')))
                else -> return MakeFileResult(false, null, "Error: make_file format must be pdf, docx, csv, txt, md, xlsx or pptx.")
            }
        } catch (e: OutOfMemoryError) {
            return MakeFileResult(false, null, FileRules.tooLargeMessage("That file"))
        } catch (e: Exception) {
            return MakeFileResult(false, null, "Error: could not make $safeName: ${e.message ?: "unknown error"}")
        }
        if (bytes.size > FileRules.MAX_FILE_BYTES) {
            return MakeFileResult(false, null, FileRules.tooLargeMessage(safeName))
        }
        val dir = activeDir()
        dir.mkdirs()
        val file = runCatching { uniqueFile(dir, safeName) }.getOrNull()
            ?: return MakeFileResult(false, null, "Error: could not write $safeName.")
        return try {
            file.writeBytes(bytes)
            val label = format.uppercase(Locale.US)
            val message = if (incognito()) {
                "Made ${file.name} (${bytes.size} bytes, $label) in the temporary incognito folder. " +
                    "It is offered for sharing now and will be deleted when you leave Abliterated mode."
            } else {
                "Made ${file.name} (${bytes.size} bytes, $label) in the app's files folder. " +
                    "Open or share it from the card or the Files screen."
            }
            MakeFileResult(true, file, message)
        } catch (e: Exception) {
            runCatching { file.delete() }
            MakeFileResult(false, null, "Error: could not write $safeName: ${e.message ?: "unknown error"}")
        }
    }

    /** Saves generated image bytes in the active folder (temp folder in Abliterated mode). */
    fun saveImageBytes(rawName: String, bytes: ByteArray): MakeFileResult {
        if (bytes.isEmpty()) return MakeFileResult(false, null, "Error: the image was empty.")
        if (bytes.size > 8L * 1024L * 1024L) return MakeFileResult(false, null, "Error: that image is too large to save (over 8 MB).")
        val ext = ImageGen.extensionFor(bytes)
        val raw = rawName.trim().ifBlank { "image-${System.currentTimeMillis()}" }
        val safe = sanitize(raw) ?: "image-${System.currentTimeMillis()}"
        val lower = safe.lowercase(Locale.US)
        val base = when {
            lower.endsWith(".jpeg") -> safe.dropLast(5)
            lower.endsWith(".jpg") -> safe.dropLast(4)
            lower.endsWith(".png") -> safe.dropLast(4)
            lower.endsWith(".webp") -> safe.dropLast(5)
            else -> safe
        }.ifBlank { "image-${System.currentTimeMillis()}" }
        val fileName = "$base.$ext"
        val dir = activeDir()
        dir.mkdirs()
        val file = runCatching { uniqueFile(dir, fileName) }.getOrNull()
            ?: return MakeFileResult(false, null, "Error: could not write $fileName.")
        return try {
            file.writeBytes(bytes)
            val where = if (incognito()) {
                "the temporary incognito folder. It will be deleted when you leave Abliterated mode."
            } else {
                "the app's files folder. Tap it in the chat or Files screen to view it inside Rook."
            }
            MakeFileResult(true, file, "Made ${file.name} (${file.length()} bytes, ${ext.uppercase(Locale.US)} image) in $where")
        } catch (e: Exception) {
            runCatching { file.delete() }
            MakeFileResult(false, null, "Error: could not write $fileName: ${e.message ?: "unknown error"}")
        }
    }

    /** Saves a file shared into Rook with its own display name in the active folder (temp in Abliterated). */
    fun saveSharedBytes(rawName: String, bytes: ByteArray): MakeFileResult {
        if (bytes.size > 25 * 1024 * 1024) return MakeFileResult(false, null, "Error: that file is too large to save (over 25 MB).")
        val fallback = "shared-file-${System.currentTimeMillis()}"
        val safe = sanitize(rawName) ?: sanitize(fallback) ?: fallback
        val dir = activeDir()
        dir.mkdirs()
        val file = runCatching { uniqueFile(dir, safe) }.getOrNull()
            ?: return MakeFileResult(false, null, "Error: could not write $safe.")
        return try {
            file.writeBytes(bytes)
            val where = if (incognito()) "the temporary incognito folder. It will be deleted when you leave Abliterated mode."
                else "the app's files folder. Tap it in Files to view it."
            MakeFileResult(true, file, "Saved ${file.name} (${file.length()} bytes) to $where")
        } catch (e: Exception) {
            runCatching { file.delete() }
            MakeFileResult(false, null, "Error: could not write $safe: ${e.message ?: "unknown error"}")
        }
    }

    /** Never overwrites a different file: adds a number before the extension. */
    private fun uniqueFile(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 2..999) {
            val candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "$base-${System.currentTimeMillis()}$ext")
    }

    fun list(): String {
        val files = activeDir().listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
        if (files.isEmpty()) return "No files yet."
        return files.joinToString("\n") { "${it.name} (${it.length()} bytes)" }
    }

    /** Newest first, for the Files screen. */
    fun newestFirst(): List<File> = activeDir().listFiles()?.filter { it.isFile }
        ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name.lowercase(Locale.US) })
        .orEmpty()

    fun find(name: String): File? {
        val clean = sanitize(name) ?: return null
        val file = File(activeDir(), clean)
        return if (file.isFile) file else null
    }

    fun hasTempFiles(): Boolean = tempDir.exists() && (tempDir.listFiles()?.isNotEmpty() == true)

    fun wipeTemp() {
        tempDir.deleteRecursively()
    }

    companion object {
        fun sanitizeForFile(name: String): String? {
            val base = name.trim().substringAfterLast('/').substringAfterLast('\\')
            if (base.isEmpty() || base == "." || base == "..") return null
            val cleaned = base.replace(Regex("[^A-Za-z0-9 ._()\\-]"), "_").trim().trimStart('.')
            if (cleaned.isEmpty()) return null
            return cleaned.take(80)
        }

        fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "txt", "md", "markdown", "csv", "log", "json" -> when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
                "md", "markdown" -> "text/markdown"
                "csv" -> "text/csv"
                else -> "text/plain"
            }
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "yaml", "yml" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
