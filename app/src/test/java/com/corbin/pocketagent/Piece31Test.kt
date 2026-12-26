package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/** Piece 31: share pages (slug, escaping, removal) and location-aware answer rules. */
class Piece31Test {
    private val now = 1798297200000L // 2026-12-26 in UTC
    private val parma = Place("Parma", "Cuyahoga County", "Ohio", 41.40, -81.72)
    private fun seeded(n: Long) = SecureRandom().apply { setSeed(n) }

    @Test
    fun slugsAreRandomValidAndUnique() {
        val seen = HashSet<String>()
        repeat(800) {
            val slug = PageRules.newSlug()
            assertTrue("valid slug: $slug", PageRules.validSlug(slug))
            assertEquals(PageRules.SLUG_LENGTH, slug.length)
            assertTrue("unique slug: $slug", seen.add(slug))
        }
        val a = PageRules.newSlug(seeded(1))
        val b = PageRules.newSlug(seeded(2))
        assertTrue(PageRules.validSlug(a) && PageRules.validSlug(b))
        assertEquals("share/$a.html", PageRules.pagePath(a))
        assertEquals("https://thatscorb98-create.github.io/rook-pages/share/$a.html", PageRules.publicUrl(a))
    }

    @Test
    fun modelMarkupIsEscaped() {
        val answer = "Use <script>alert('x')</script> & <img src=x onerror=alert(1)> and \"quotes\"."
        val html = PageRules.renderHtml(answer, now)
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<img src=x"))
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"))
        assertTrue(html.contains("&amp;"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"))
        assertTrue(html.contains("&quot;quotes&quot;"))
        assertTrue(html.contains("Corbin"))
        assertTrue(html.contains("Rook"))
        assertTrue(html.contains("#07111f"))
        assertTrue(html.contains("<!doctype html>"))
        assertFalse(html.contains("<script"))
    }

    @Test
    fun titleAndHeaderAreEscapedAndDated() {
        val html = PageRules.renderHtml("# <b>Title</b> & more\n\nBody", now)
        assertFalse(html.contains("<b>Title</b>"))
        assertTrue(html.contains("&lt;b&gt;Title&lt;/b&gt; &amp; more"))
        assertTrue(html.contains("December 26, 2026"))
        assertTrue(html.contains("Corbin &middot; Rook"))
    }

    @Test
    fun pageNeverGetsSecretsOrPreciseCoordinates() {
        val text = "key ghp_abcdefghijklmnopqrstuvwxyz123456 and sk-abcdefghijklmnop1234\n" +
            "Authorization: Bearer abcdefghijklmnopqrstuvwxyz\n" +
            "token: supersecretvalue\n" +
            "home 41.404812, -81.722945\nlat 41.404812"
        val clean = PageRules.cleanForPage(text)
        listOf("ghp_abcdefghijklmnopqrstuvwxyz123456", "sk-abcdefghijklmnop1234", "abcdefghijklmnopqrstuvwxyz", "supersecretvalue", "41.404812", "41.404812, -81.722945").forEach {
            assertFalse("must not contain $it", clean.contains(it))
        }
        assertTrue(clean.contains("[removed]"))
        assertTrue(clean.contains("[location removed]"))
        val html = PageRules.renderHtml(text, now)
        assertFalse(html.contains("ghp_"))
        assertFalse(html.contains("41.404812"))
    }

    @Test
    fun failedPublishKeepsContentLocally() {
        val draft = SharePages.createDraft("Plain answer about oil changes.", now, seeded(3))
        val disk = File.createTempFile("rook-pages-test", ".json")
        disk.delete()
        val store = SharedPagesStore(disk)
        store.upsert(draft)
        val out = SharePages.publish(draft, PagesService(client = null), now)
        assertFalse(out.published)
        assertTrue(out.url.isEmpty())
        assertTrue(out.error.startsWith(SharePages.PUBLISH_FAILED_PREFIX))
        assertTrue(out.error.contains("saved on this phone"))
        store.upsert(out)
        val saved = SharedPagesStore(disk).all()
        assertEquals(1, saved.size)
        assertEquals("Plain answer about oil changes.", saved[0].content)
        assertFalse(saved[0].published)
        disk.delete()
    }

    @Test
    fun removalDeletesThePageFile() {
        val calls = ArrayList<String>()
        val client = GitHubClient("test-token", http = { method, url, _ ->
            calls.add("$method $url")
            when {
                method == "PUT" -> HttpX.Res(201, "{}")
                method == "GET" -> HttpX.Res(200, "{\"sha\":\"blob123\"}")
                method == "DELETE" -> HttpX.Res(200, "{}")
                else -> HttpX.Res(405, "{}")
            }
        }, base = "https://api.github.com")
        val service = PagesService(client = client)
        val draft = SharePages.createDraft("Answer to remove.", now, seeded(4))
        val html = PageRules.renderHtml(draft.content, now)
        assertEquals("", service.publish(draft.slug, html))
        assertTrue(calls.any { it.startsWith("PUT ") && it.contains("/repos/thatscorb98-create/rook-pages/contents/share/${draft.slug}.html") })
        assertEquals("", service.remove(draft.slug))
        val delete = calls.last()
        assertTrue(delete.startsWith("DELETE "))
        assertTrue(delete.contains("/repos/thatscorb98-create/rook-pages/contents/share/${draft.slug}.html"))
        assertTrue(calls.any { it.startsWith("GET ") && it.contains("/contents/share/${draft.slug}.html?ref=main") })
        // A second remove still succeeds when GitHub says the file is already gone.
        val gone = GitHubClient("t", http = { m, _, _ -> if (m == "GET") HttpX.Res(404, "{}") else HttpX.Res(200, "{}") })
        assertEquals("", PagesService(client = gone).remove("abcdefgh"))
    }

    @Test
    fun publishFailureFromGitHubIsPlainAndKeepLocal() {
        val calls = AtomicInteger(0)
        val client = GitHubClient("t", http = { _, _, _ -> calls.incrementAndGet(); HttpX.Res(403, "{\"message\":\"Resource not accessible by integration\"}") })
        val service = PagesService(client = client)
        val draft = SharePages.createDraft("Keep me.", now, seeded(5))
        val out = SharePages.publish(draft, service, now)
        assertFalse(out.published)
        assertTrue(out.error.startsWith("Could not publish the page. "))
        assertTrue(out.error.contains("saved on this phone"))
        assertTrue(calls.get() >= 1)
        assertFalse(out.content.isBlank())
    }

    @Test
    fun shareIsOffInAbliterated() {
        assertTrue(BubbleRules.actionsFor(UiItem.Agent("done"), isNormal = true).contains(BubbleAction.SHARE))
        assertFalse(BubbleRules.actionsFor(UiItem.Agent("done"), isNormal = false).contains(BubbleAction.SHARE))
        assertFalse(BubbleRules.actionsFor(UiItem.Agent("failed", isError = true), isNormal = true).contains(BubbleAction.SHARE))
        assertFalse(PageRules.canShare(isNormal = false))
        assertFalse(PageRules.canShare(isNormal = true, abliterated = true))
        assertTrue(PageRules.canShare(isNormal = true))
    }

    @Test
    fun locationQuestionDetection() {
        assertTrue(LocationRules.needsLocation("find the best auto repair shops near me"))
        assertTrue(LocationRules.needsLocation("what is the closest pharmacy?"))
        assertTrue(LocationRules.needsLocation("How far is the airport?"))
        assertTrue(LocationRules.needsLocation("What's around here for lunch?"))
        assertTrue(LocationRules.needsLocation("where am I"))
        assertFalse(LocationRules.needsLocation("what is the capital of Ohio"))
        assertFalse(LocationRules.needsLocation("write a poem about rain"))
    }

    @Test
    fun placeIsCoarseAndSearchQueryUsesIt() {
        assertEquals(41.4, LocationRules.coarse(41.404812), 0.00001)
        assertEquals(-81.72, LocationRules.coarse(-81.722945), 0.00001)
        val p = LocationRules.placeFrom("Parma", "Cuyahoga County", "Ohio", 41.404812, -81.722945)
        assertEquals("Parma, Ohio", p.label)
        assertEquals("41.40, -81.72", p.coarsePair())
        assertEquals("auto repair shops near Parma, Ohio", LocationRules.applyToQuery("auto repair shops near me", p))
        assertEquals("auto repair shops near Parma, Ohio", LocationRules.applyToQuery("auto repair shops near me", p))
        assertEquals("auto repair shops near Parma, Ohio", LocationRules.applyToQuery("auto repair shops nearby", p))
        assertEquals("plumbers in Parma, Ohio", LocationRules.applyToQuery("plumbers in Parma, Ohio", p))
        assertTrue(LocationRules.contextLine(p).contains("41.40, -81.72"))
        assertTrue(LocationRules.contextLine(p).contains("Looking around Parma, Ohio."))
        // Precise digits are never in the model context.
        assertFalse(LocationRules.contextLine(p).contains("41.404"))
        assertFalse(LocationRules.contextLine(p).contains("81.722"))
    }

    @Test
    fun lookingLineAndUnknownLineAreGuaranteed() {
        assertEquals("Looking around Parma, Ohio.\n\nTry Joe's Garage.", LocationRules.ensureLocationLine("Try Joe's Garage.", parma, true))
        assertEquals("Try Joe's Garage.", LocationRules.ensureLocationLine("Try Joe's Garage.", parma, false))
        assertEquals("Looking around Parma, Ohio.\n\nTry Joe's Garage.", LocationRules.ensureLocationLine("Looking around Parma, Ohio.\n\nTry Joe's Garage.", parma, true))
        assertEquals("I do not know where you are.\n\nHere is general advice.", LocationRules.ensureLocationLine("Here is general advice.", null, true))
        assertEquals("I do not know where you are, so here is general advice.", LocationRules.ensureLocationLine("I do not know where you are, so here is general advice.", null, true))
    }

    @Test
    fun nominatimAnswerGivesCityAreaRegion() {
        val body = "{\"address\":{\"city\":\"Parma\",\"county\":\"Cuyahoga County\",\"state\":\"Ohio\",\"postcode\":\"44129\"}}"
        val p = LocationRules.parseNominatim(body, 41.4, -81.72)
        assertNotNull(p)
        assertEquals("Parma", p!!.city)
        assertEquals("Cuyahoga County", p.area)
        assertEquals("Ohio", p.region)
        assertEquals("Parma, Ohio", p.label)
        assertEquals("Cuyahoga County, Ohio", p.areaLine)
        assertEquals("Parma, Ohio", LocalRulesPlace(p))
    }

    private fun LocalRulesPlace(p: Place): String = p.label
}
