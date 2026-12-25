package com.corbin.pocketagent

/** What kind of shared file Fixer got. */
enum class AttachmentKind { IMAGE, PDF, TEXT, OTHER }

data class AttachmentPack(
    val attachments: List<Attachment> = emptyList(),
    val kind: AttachmentKind = AttachmentKind.OTHER,
    val prompt: String = "",
    val error: String? = null,
    val note: String? = null
)

/** Pure rules for shared files and images. */
object AttachmentRules {
    const val MAX_IMAGE_BYTES = 20L * 1024L * 1024L
    const val MAX_IMAGE_SIDE = 1280
    const val MAX_PDF_PAGES = 3
    const val MAX_TEXT_BYTES = 60_000
    const val MAX_TEXT_CHARS = 8000

    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
    private val TEXT_EXT = setOf("txt", "md", "markdown", "csv", "log", "json", "tsv", "yaml", "yml")

    fun kind(mime: String, name: String): AttachmentKind {
        val m = mime.lowercase().substringBefore(';').trim()
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            m.startsWith("image/") || ext in IMAGE_EXT -> AttachmentKind.IMAGE
            m == "application/pdf" || ext == "pdf" -> AttachmentKind.PDF
            m.startsWith("text/") || ext in TEXT_EXT -> AttachmentKind.TEXT
            else -> AttachmentKind.OTHER
        }
    }

    /** Shrinks a width/height pair so the longest side is at most [maxSide]. */
    fun fit(width: Int, height: Int, maxSide: Int = MAX_IMAGE_SIDE): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        if (width <= maxSide && height <= maxSide) return width to height
        val ratio = maxSide.toFloat() / maxOf(width, height)
        return (width * ratio).toInt().coerceAtLeast(1) to (height * ratio).toInt().coerceAtLeast(1)
    }

    /** In-sample size for big decoded photos before the final scale. */
    fun sampleSize(width: Int, height: Int, maxSide: Int = MAX_IMAGE_SIDE * 2): Int {
        var sample = 1
        while (maxOf(width, height) / sample > maxSide) sample *= 2
        return sample
    }

    fun defaultPrompt(kind: AttachmentKind): String = when (kind) {
        AttachmentKind.IMAGE -> "Tell me what is in this image."
        AttachmentKind.PDF -> "Read this PDF and tell me what it says."
        AttachmentKind.TEXT -> "Read this file and tell me what it says."
        AttachmentKind.OTHER -> ""
    }

    fun tooLargeMessage(): String = "That image is too large for me to read (it is over 20 MB). Pick a smaller image."
}
