package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom

/** Piece 32: debug-only token seed and publish-later path for saved drafts. */
class Piece32Test {
    private val now = 1798297200000L
    private fun seeded(n: Long) = SecureRandom().apply { setSeed(n) }

    private class FakeStore(var savedToken: String? = null) : GitHubTokenStore {
        var savedLogin = ""
        var savedScopes = ""
        override fun saveToken(token: String) { savedToken = token }
        override fun token(): String? = savedToken
        override fun saveLogin(login: String) { savedLogin = login }
        override fun login(): String = savedLogin
        override fun clear() { savedToken = null; savedLogin = ""; savedScopes = "" }
        override fun saveScopes(scopes: String) { savedScopes = scopes }
        override fun scopes(): String = savedScopes
    }

    @Test
    fun debugTokenSeedsOnlyABlankStoreAndIsNotUsedWhenBlank() {
        val store = FakeStore()
        DebugGitHubSeed.seed("", store)
        assertEquals(null, store.token())
        DebugGitHubSeed.seed(null, store)
        assertEquals(null, store.token())
        DebugGitHubSeed.seed("  test-token-value  ", store)
        assertEquals("test-token-value", store.token())
        assertEquals("debug-test", store.login())
        assertEquals("repo", store.scopes())
        // An existing real GitHub connection must never be overwritten by the debug setting.
        DebugGitHubSeed.seed("other-token", store)
        assertEquals("test-token-value", store.token())
    }

    @Test
    fun failedDraftPublishesLaterWithOneTapOnceConnectionExists() {
        val draft = SharePages.createDraft("Saved answer that publishes later.", now, seeded(32))
        val disk = File.createTempFile("rook-p32-pages", ".json")
        disk.delete()
        try {
            val store = SharedPagesStore(disk)
            store.upsert(draft)
            val failed = SharePages.publish(draft, PagesService(client = null), now)
            assertFalse(failed.published)
            assertTrue(failed.error.contains("GitHub is not connected on this phone"))
            store.upsert(failed)
            assertEquals(1, SharedPagesStore(disk).all().size)

            val calls = ArrayList<String>()
            val client = GitHubClient("test-token", http = { method, url, body ->
                calls.add("$method $url")
                if (method == "PUT") HttpX.Res(201, "{}") else HttpX.Res(200, "{}")
            }, base = "https://api.github.com")
            // Same saved draft, one publish call later after the connection exists.
            val out = SharePages.publish(store.all()[0], PagesService(client = client), now)
            assertTrue(out.error, out.published)
            assertEquals(PageRules.publicUrl(draft.slug), out.url)
            assertTrue(calls.any { it.startsWith("PUT ") && it.contains("/repos/thatscorb98-create/rook-pages/contents/share/${draft.slug}.html") })
            assertEquals("", out.error)
        } finally {
            disk.delete()
        }
    }

    @Test
    fun openLinkAfterRemoveUsesFreshQueryOnSamePagePath() {
        val url = PageRules.publicUrl("abcdefgh")
        val again = PageRules.afterRemoveUrl(url)
        assertEquals("https://thatscorb98-create.github.io/rook-pages/share/abcdefgh.html?removed=1", again)
        assertEquals("https://example.test/share/abcdefgh.html?x=1&removed=1", PageRules.afterRemoveUrl("https://example.test/share/abcdefgh.html?x=1"))
        assertEquals("", PageRules.afterRemoveUrl("  "))
    }
}
