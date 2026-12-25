package com.corbin.pocketagent

import java.util.Locale

/**
 * Recognises a request to make or edit a picture before the chat model is called.
 * Works the same in Normal and Abliterated mode, so an image request always ends as a real image file
 * made by the free image path (Pollinations), never as text, Markdown or a make_file document.
 */
object ImageRequests {
    enum class Kind { NONE, GENERATE, EDIT }

    private val GENERATE_VERB = Regex("\\b(generate|make|create|draw|paint|design|render|show me|sketch|illustrate|produce|give me|need|want)\\b", RegexOption.IGNORE_CASE)
    private val EDIT_WORD = Regex("\\b(edit|edited|restyle|retouch|modify|transform|convert)\\b", RegexOption.IGNORE_CASE)
    private val EDIT_PHRASE = Regex("\\b(make|turn|change)\\b.*\\b(look like|look as|into|to look)\\b", RegexOption.IGNORE_CASE)
    private val IMAGE_NOUN = Regex("\\b(image|picture|pic|photo|photograph|drawing|illustration|logo|poster|wallpaper|avatar|icon|receipt|screenshot|graphic|painting)\\b", RegexOption.IGNORE_CASE)
    private val SCREENSHOT_ONLY = Regex("\\b(dark mode|youtube|instagram|whatsapp|tiktok|twitter|x app|phone screenshot|app screenshot)\\b.*\\bscreenshot\\b|\\bscreenshot\\b.*\\b(dark mode|youtube|instagram|whatsapp|tiktok|twitter|of)\\b", RegexOption.IGNORE_CASE)
    private val IMAGE_FILE = Regex("[A-Za-z0-9()_\\- ]+\\.(png|jpg|jpeg|webp|gif|bmp)\\b", RegexOption.IGNORE_CASE)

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
        val hasSource = hasImage || namedFile
        if (hasSource) {
            if (EDIT_WORD.containsMatchIn(lower) || EDIT_PHRASE.containsMatchIn(lower)) return Kind.EDIT
            // "make this photo look like a screenshot" or "change this into a dark mode screenshot"
            if (noun && GENERATE_VERB.containsMatchIn(lower) && Regex("\\b(this|it|the photo|the image|the picture)\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
                if (EDIT_PHRASE.containsMatchIn(lower) || lower.contains("look like") || lower.contains("looks like") || lower.contains("into")) return Kind.EDIT
            }
            if (SCREENSHOT_ONLY.containsMatchIn(lower)) return Kind.GENERATE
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

    /** A clear text-to-image prompt for the free image service. */
    fun generatePrompt(text: String): String {
        val t = text.trim()
        val l = t.lowercase(Locale.US)
        return when {
            l.contains("receipt") ->
                "A real-looking photograph of a printed paper store receipt lying on a light wooden table, with a store name, item lines, prices, subtotal, tax and total printed in black ink, crisp legible text, natural daylight."
            l.contains("youtube") && l.contains("screenshot") ->
                "A clean portrait smartphone screenshot of the YouTube app in " + (if (l.contains("dark")) "dark" else "light") +
                    " mode, showing a video thumbnail, video title, channel name, like and comment row, a phone status bar at the top."
            l.contains("screenshot") ->
                "A clean portrait smartphone screenshot " + (if (l.contains("dark")) "in dark mode " else "") + "of: " + t + ". Sharp app interface, status bar at the top."
            l.contains("dark mode") ->
                "A dark mode app screen: " + t + ". Deep dark background, light text, sharp interface."
            else ->
                "A clear, detailed image of: " + t + ". High quality, sharp focus."
        }
    }

    /** File name for the new picture, based on what Corbin asked for. */
    fun fileNameFor(text: String, editing: Boolean): String {
        val l = text.lowercase(Locale.US)
        val base = when {
            editing -> "edited-image"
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
        "You prepare one clean text-to-image prompt for a free image generator. " +
            "You see the source picture and Corbin's edit instruction. Describe the edited result as one detailed prompt of 60 words or less. " +
            "Keep what should stay the same and apply the edit. Reply with ONLY the prompt text, no quotes, no JSON, no tool call."

    fun editAsk(instruction: String): String =
        "Edit this picture as Corbin asks and describe the result as an image prompt.\nEdit instruction: " + instruction.trim()
}
