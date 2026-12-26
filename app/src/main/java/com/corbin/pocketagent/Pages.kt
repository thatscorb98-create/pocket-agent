package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One saved share page. Content stays on the phone even when publishing fails. */
data class SharedPage(
    val id: String,
    val slug: String,
    val title: String,
    val url: String,
    val content: String,
    val dateText: String,
    val createdAt: Long,
    val published: Boolean,
    val error: String = ""
)

/** Small saved list of share pages, stored only on this phone. */
class SharedPagesStore(private val file: File) {
    fun all(): List<SharedPage> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<SharedPage>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val slug = o.optString("slug")
                if (id.isBlank() || slug.isBlank()) continue
                out.add(SharedPage(
                    id = id,
                    slug = slug,
                    title = o.optString("title"),
                    url = o.optString("url"),
                    content = o.optString("content"),
                    dateText = o.optString("dateText"),
                    createdAt = o.optLong("createdAt"),
                    published = o.optBoolean("published", false),
                    error = o.optString("error")
                ))
            }
            out.sortedByDescending { it.createdAt }
        } catch (e: Exception) { emptyList() }
    }

    fun save(pages: List<SharedPage>) {
        val arr = JSONArray()
        for (p in pages) {
            arr.put(JSONObject()
                .put("id", p.id)
                .put("slug", p.slug)
                .put("title", p.title)
                .put("url", p.url)
                .put("content", p.content)
                .put("dateText", p.dateText)
                .put("createdAt", p.createdAt)
                .put("published", p.published)
                .put("error", p.error))
        }
        file.parentFile?.mkdirs()
        file.writeText(arr.toString())
    }

    fun upsert(page: SharedPage) {
        val pages = all().toMutableList()
        val idx = pages.indexOfFirst { it.id == page.id }
        if (idx >= 0) pages[idx] = page else pages.add(page)
        save(pages)
    }

    fun remove(id: String) {
        save(all().filter { it.id != id })
    }
}

/** Pure share page rules: random slug, safe content, HTML escaping and dark blue page shell. */
object PageRules {
    const val OWNER = "thatscorb98-create"
    const val REPO = "rook-pages"
    const val BRANCH = "main"
    const val BASE_URL = "https://thatscorb98-create.github.io/rook-pages/"
    const val HEADER = "Corbin \u00b7 Rook"
    const val SLUG_LENGTH = 8
    const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
    const val FALLBACK_TITLE = "Rook answer"
    private val SLUG_RE = Regex("^[abcdefghijkmnpqrstuvwxyz23456789]{$SLUG_LENGTH}$")

    /** A random unguessable slug, for example 8f3k2m9q. Uses SecureRandom by default. */
    fun newSlug(random: SecureRandom = SecureRandom()): String {
        val sb = StringBuilder(SLUG_LENGTH)
        repeat(SLUG_LENGTH) { sb.append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    fun validSlug(slug: String): Boolean = SLUG_RE.matches(slug)

    fun pagePath(slug: String): String = "share/$slug.html"

    fun publicUrl(slug: String): String = BASE_URL + "share/$slug.html"

    /** Same page path with a small query, so Open link after Remove page asks the server fresh instead of browser cache. */
    fun afterRemoveUrl(url: String): String {
        val clean = url.trim()
        if (clean.isEmpty()) return clean
        return clean + (if (clean.contains("?")) "&" else "?") + "removed=1"
    }

    fun canShare(isNormal: Boolean, abliterated: Boolean = false): Boolean = isNormal && !abliterated

    /** Escapes every HTML special character, so model text can never inject markup. */
    fun escapeHtml(text: String): String = buildString(text.length + 16) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /** Removes app keys, common token shapes and precise coordinates before a page is made. */
    fun cleanForPage(content: String): String {
        var out = BuiltInKeys.mask(content)
        out = out.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{12,}"), "$1[removed]")
        out = out.replace(Regex("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{16,}\\b"), "[removed]")
        out = out.replace(Regex("\\bgithub_pat_[A-Za-z0-9_]{16,}\\b"), "[removed]")
        out = out.replace(Regex("\\bsk-[A-Za-z0-9_-]{12,}\\b"), "[removed]")
        out = out.replace(Regex("\\b(?:AIza|tvly-|re_|pk_|rk_|am_)[A-Za-z0-9_-]{10,}\\b"), "[removed]")
        out = out.replace(Regex("(?i)((?:api[_-]?key|token|secret|password|passwd)\\s*[:=]\\s*)[^\\s,;]+"), "$1[removed]")
        out = out.replace(Regex("-?\\d{1,2}\\.\\d{2,}\\s*,\\s*-?\\d{1,3}\\.\\d{2,}"), "[location removed]")
        out = out.replace(Regex("(?i)\\b(lat(?:itude)?|lon(?:gitude)?)\\s*[:=]?\\s*-?\\d{1,3}\\.\\d{2,}"), "$1 [removed]")
        return out.trim()
    }

    fun titleFor(content: String): String {
        val line = content.lineSequence().map { it.trim().trimStart('#', '*', '-', '>', ' ').trim() }
            .firstOrNull { it.isNotEmpty() } ?: ""
        val clean = line.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return FALLBACK_TITLE
        return if (clean.length <= 80) clean else clean.take(79).trimEnd() + "\u2026"
    }

    fun dateText(now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("MMMM d, yyyy", Locale.US).format(Date(now))

    /** Plain readable HTML. Dark blue Normal theme, small name header, content, date, no scripts. */
    fun renderHtml(content: String, now: Long = System.currentTimeMillis()): String {
        val clean = cleanForPage(content)
        val title = escapeHtml(titleFor(clean))
        val body = clean.replace("\r\n", "\n").trim().split(Regex("\n\\s*\n+"))
            .filter { it.isNotBlank() }
            .joinToString("\n") { "<p>" + escapeHtml(it).replace("\n", "<br>") + "</p>" }
        val date = escapeHtml(dateText(now))
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<title>$title</title>
<style>
:root{color-scheme:dark}
*{box-sizing:border-box}
body{margin:0;background:#07111f;color:#e6edf7;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;line-height:1.6}
.page{max-width:720px;margin:0 auto;padding:28px 20px 56px}
header{display:flex;align-items:center;justify-content:space-between;gap:12px;padding-bottom:14px;border-bottom:1px solid #1d3352;color:#8fb3ff;font-size:13px;letter-spacing:.04em;text-transform:uppercase}
header span:last-child{color:#7f95b3;text-transform:none;letter-spacing:0}
h1{font-size:30px;line-height:1.2;margin:26px 0 8px;color:#f4f8ff;overflow-wrap:anywhere}
time{display:block;color:#8fa6c4;font-size:14px;margin-bottom:24px}
main p{margin:0 0 16px;font-size:17px;overflow-wrap:anywhere;white-space:normal}
main{background:#0c1b30;border:1px solid #1d3352;border-radius:18px;padding:20px}
footer{margin-top:22px;color:#7f95b3;font-size:13px}
</style>
</head>
<body>
<div class="page">
<header><span>Corbin &middot; Rook</span><span>Shared page</span></header>
<h1>$title</h1>
<time datetime="${java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))}">$date</time>
<main>
$body
</main>
<footer>Made by Rook for Corbin.</footer>
</div>
</body>
</html>
"""
    }
}

/** Talks to GitHub Pages through the saved GitHub connection. */
class PagesService(
    private val owner: String = PageRules.OWNER,
    private val repo: String = PageRules.REPO,
    private val branch: String = PageRules.BRANCH,
    private val client: GitHubClient? = GitHubSession.token()?.let { GitHubClient(it, base = GitHubSession.apiBase) }
) {
    val connected: Boolean get() = client != null

    /** Returns "" on success, else a plain reason. */
    fun publish(slug: String, html: String, message: String = "Add shared page"): String {
        val c = client ?: return "GitHub is not connected on this phone. Open Tools > Connectors and tap Connect GitHub, then try again."
        return c.putFile(owner, repo, PageRules.pagePath(slug), html, message, branch)
    }

    /** Returns "" on success, else a plain reason. A page file that is already gone counts as removed. */
    fun remove(slug: String, message: String = "Remove shared page"): String {
        val c = client ?: return "GitHub is not connected on this phone. Open Tools > Connectors and tap Connect GitHub, then try again."
        val r = c.deleteFile(owner, repo, PageRules.pagePath(slug), message, branch)
        return if (r == "GONE") "" else r
    }

    /** Turns a raw GitHub error into a short plain sentence. Never shows a token. */
    fun plainError(raw: String): String {
        val clean = BuiltInKeys.mask(raw).replace(Regex("\\s+"), " ").trim()
        return when {
            clean.contains("not connected", ignoreCase = true) -> clean
            clean.contains("404") -> "The page repository or file was not found."
            clean.contains("403") || clean.contains("401") -> "GitHub did not allow the page change. Check the GitHub connection."
            clean.contains("422") -> "GitHub refused the page change."
            clean.contains("unreachable", ignoreCase = true) -> "GitHub could not be reached. Check the internet connection."
            else -> "GitHub refused the page change. " + clean.take(140)
        }
    }
}

/** Makes the saved page, tries to publish it, and keeps the content locally on failure. */
object SharePages {
    const val PUBLISH_FAILED_PREFIX = "Could not publish the page. "
    const val REMOVE_FAILED_PREFIX = "Could not remove the page. "

    fun createDraft(content: String, now: Long = System.currentTimeMillis(), random: SecureRandom = SecureRandom()): SharedPage {
        val clean = PageRules.cleanForPage(content)
        val slug = PageRules.newSlug(random)
        return SharedPage(
            id = slug,
            slug = slug,
            title = PageRules.titleFor(clean),
            url = "",
            content = clean,
            dateText = PageRules.dateText(now),
            createdAt = now,
            published = false
        )
    }

    fun publish(draft: SharedPage, service: PagesService, now: Long = System.currentTimeMillis()): SharedPage {
        val html = PageRules.renderHtml(draft.content, now)
        val err = service.publish(draft.slug, html)
        return if (err.isEmpty()) draft.copy(url = PageRules.publicUrl(draft.slug), published = true, error = "") else draft.copy(published = false, url = "", error = PUBLISH_FAILED_PREFIX + service.plainError(err) + " The content is saved on this phone.")
    }

    fun remove(page: SharedPage, service: PagesService): SharedPage {
        val err = service.remove(page.slug)
        return if (err.isEmpty()) page.copy(published = false, url = "") else page.copy(error = REMOVE_FAILED_PREFIX + service.plainError(err))
    }
}
