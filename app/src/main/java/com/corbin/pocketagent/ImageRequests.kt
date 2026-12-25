package com.corbin.pocketagent

import java.util.Locale

/**
 * Recognises a request to make or edit a picture before the chat model is called.
 * Works the same in Normal and Abliterated mode, so an image request always ends as a real image file
 * made by the free image path (Pollinations sana), never as text, Markdown or a make_file document.
 */
object ImageRequests {
    enum class Kind { NONE, GENERATE, EDIT }

    private val GENERATE_VERB = Regex("\\b(generate|make|create|draw|paint|design|render|show me|sketch|illustrate|produce|give me|need|want)\\b", RegexOption.IGNORE_CASE)
    private val EDIT_WORD = Regex("\\b(edit|edited|restyle|retouch|modify|transform|convert|change|turn|alter|adjust|update|colorize|age|old|vintage|sepia|older|younger|brighter|darker)\\b", RegexOption.IGNORE_CASE)
    private val EDIT_PHRASE = Regex("\\b(make|turn|change)\\b.*\\b(look like|look as|into|to look|look)\\b", RegexOption.IGNORE_CASE)
    private val READ_ONLY = Regex("\\b(read|describe|explain|what does|what is in|summarize|summarise|transcribe|extract text|tell me what it says|recognize|recognise)\\b", RegexOption.IGNORE_CASE)
    private val IMAGE_NOUN = Regex("\\b(image|picture|pic|photo|photograph|drawing|illustration|logo|poster|wallpaper|avatar|icon|receipt|screenshot|graphic|painting)\\b", RegexOption.IGNORE_CASE)
    private val SCREENSHOT_ONLY = Regex("\\b(dark mode|youtube|instagram|whatsapp|tiktok|twitter|x app|phone screenshot|app screenshot)\\b.*\\bscreenshot\\b|\\bscreenshot\\b.*\\b(dark mode|youtube|instagram|whatsapp|tiktok|twitter|of)\\b", RegexOption.IGNORE_CASE)
    private val IMAGE_FILE = Regex("[A-Za-z0-9()_\\- ]+\\.(png|jpg|jpeg|webp|gif|bmp)\\b", RegexOption.IGNORE_CASE)
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /**
     * Classifies Corbin's text. [hasImage] is true when the message carries a picture attachment.
     * [knownFiles] are the names of files in the active Rook folder that can be found in the text.
     */
    fun classify(text: String, hasImage: Boolean = false, knownFiles: List<String> = emptyList()): Kind {
        val t = text.trim()
        if (t.isEmpty()) return Kind.NONE
        val lower = t.lowercase(Locale.US)
        val noun = IMAGE_NOUN.containsMatchIn(lower)
        val namedFile = sourceFileIn(t, knownFiles) != null
        val editWords = EDIT_WORD.containsMatchIn(lower) || EDIT_PHRASE.containsMatchIn(lower) || lower.contains("look old") || lower.contains("looks old")
        val baseNamed = sourceFileForEdit(t, knownFiles) != null
        val hasSource = hasImage || namedFile || (baseNamed && editWords)
        if (hasSource) {
            // Questions about a picture (read/describe/summarize) stay with the chat model.
            if (READ_ONLY.containsMatchIn(lower) && !EDIT_WORD.containsMatchIn(lower)) return Kind.NONE
            if (EDIT_WORD.containsMatchIn(lower) || EDIT_PHRASE.containsMatchIn(lower)) return Kind.EDIT
            // "make this photo look like a screenshot" or "change this into a dark mode screenshot"
            if (noun && GENERATE_VERB.containsMatchIn(lower) && Regex("\\b(this|it|the photo|the image|the picture|the receipt)\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
                if (lower.contains("look like") || lower.contains("looks like") || lower.contains("into") || lower.contains("look old")) return Kind.EDIT
            }
            if (SCREENSHOT_ONLY.containsMatchIn(lower)) return Kind.GENERATE
            // An attached or named picture plus an instruction like "make the receipt look old" is an edit.
            if (GENERATE_VERB.containsMatchIn(lower)) return Kind.EDIT
            return Kind.NONE
        }
        val wants = GENERATE_VERB.containsMatchIn(lower)
        if (wants && noun) return Kind.GENERATE
        if (SCREENSHOT_ONLY.containsMatchIn(lower)) return Kind.GENERATE
        return Kind.NONE
    }

    /** Finds the name of an image file in the active folder that Corbin mentioned in his text. */
    fun sourceFileIn(text: String, knownFiles: List<String>): String? {
        val lower = text.lowercase(Locale.US)
        knownFiles.firstOrNull { it.isNotBlank() && lower.contains(it.lowercase(Locale.US)) }?.let { return it }
        val m = IMAGE_FILE.find(text) ?: return null
        val raw = m.value.trim()
        return knownFiles.firstOrNull { it.equals(raw, ignoreCase = true) }
    }

    /** Matches a picture by its base name too: "make the receipt look old" finds receipt.jpg. */
    fun sourceFileForEdit(text: String, knownFiles: List<String>): String? {
        sourceFileIn(text, knownFiles)?.let { return it }
        val words = text.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
        val matches = knownFiles.filter { name ->
            val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext !in IMAGE_EXT) return@filter false
            val base = name.substringBeforeLast('.').lowercase(Locale.US)
            base.isNotBlank() && (base in words || words.any { w -> base.contains(w) && w.length >= 4 })
        }
        return matches.firstOrNull()
    }

    /** The prompt sent is Corbin's own words, trimmed; never the whole chat. */
    fun generatePrompt(text: String): String = text.trim().take(2000)

    /** Sensible default is square 768x768; Corbin can ask for a size in words. */
    fun sizeFor(text: String): Pair<Int, Int> {
        val l = text.lowercase(Locale.US)
        return when {
            Regex("\\b(landscape|wide|16:9|horizontal|banner)\\b").containsMatchIn(l) -> 768 to 432
            Regex("\\b(portrait|tall|vertical|phone|9:16|story)\\b").containsMatchIn(l) -> 432 to 768
            Regex("\\b(4:3|three by four)\\b").containsMatchIn(l) -> 768 to 576
            Regex("\\b(3:4|four by three)\\b").containsMatchIn(l) -> 576 to 768
            Regex("\\b(small|thumbnail|tiny|little)\\b").containsMatchIn(l) -> 512 to 512
            Regex("\\b(square|1:1)\\b").containsMatchIn(l) -> 768 to 768
            else -> 768 to 768
        }
    }

    /** File name for the new picture, based on what Corbin asked for. */
    fun fileNameFor(text: String, editing: Boolean, sourceName: String? = null): String {
        if (editing) {
            val base = sourceName?.substringBeforeLast('.')?.trim().orEmpty()
            return if (base.isNotBlank()) "edited-$base" else "edited-image"
        }
        val l = text.lowercase(Locale.US)
        val base = when {
            l.contains("receipt") -> "receipt"
            l.contains("youtube") -> "youtube-screenshot"
            l.contains("screenshot") -> "screenshot"
            l.contains("logo") -> "logo"
            l.contains("poster") -> "poster"
            l.contains("wallpaper") -> "wallpaper"
            l.contains("avatar") -> "avatar"
            else -> "image"
        }
        return base
    }

    /** System line for the vision model that turns an edit request into an image prompt. */
    const val EDIT_SYSTEM =
        "You prepare one clean text-to-image prompt for the free image generator. " +
            "You see the source picture and Corbin's edit instruction. Describe the edited result as one short prompt of 60 words or less. " +
            "Keep what should stay the same and apply the edit. Reply with ONLY the prompt text, no quotes, no JSON, no tool call."

    fun editAsk(instruction: String): String =
        "Edit this picture as Corbin asks and describe the result as an image prompt.\nEdit instruction: " + instruction.trim()
}
