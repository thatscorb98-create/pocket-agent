package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piece 30: team research rules (real source, different-query retry, duplicate links, report) and trigger rules. */
class Piece30Test {
    private fun sourced(url: String) = "Shops charge about \$49 for a synthetic oil change. Link: $url"

    @Test
    fun noUrlNoAcceptedAnswer() {
        assertFalse(TeamRules.hasRealSource("I think it is about fifty dollars from memory."))
        assertFalse(TeamRules.hasRealSource("UNSOURCED HELPER RESULT (no real page quote): x Link: https://example.com/"))
        assertFalse(TeamRules.hasRealSource("I stopped after 4 steps. Link: https://example.com/"))
        assertFalse(TeamRules.hasRealSource("Search: https://www.google.com/search?q=oil+change"))
        assertTrue(TeamRules.hasRealSource(sourced("https://shop.example.com/oil")))
        assertTrue(TeamRules.shouldRetry(1, "A finding with no link at all"))
        assertFalse(TeamRules.shouldRetry(1, sourced("https://shop.example.com/oil")))
        assertFalse(TeamRules.shouldRetry(2, "A finding with no link at all"))
    }

    @Test
    fun retryBriefUsesDifferentQueryAndAvoidsBadLinks() {
        val brief = TeamRules.smallerBrief("Find Cleveland oil change prices. Use this page https://bad.example.com/x", listOf("https://bad.example.com/x", "https://blocked.example.com/y"), 2)
        assertTrue(brief.contains("DIFFERENT search query"))
        assertTrue(brief.contains("https://bad.example.com/x"))
        assertTrue(brief.contains("https://blocked.example.com/y"))
        assertTrue(brief.contains("cookie wall"))
        assertFalse(brief.contains("Open this ONE real article"))
    }

    @Test
    fun reportBlockShowsEveryFindingLinksAndSourceCount() = runBlocking {
        var team: AgentTeam? = null
        val calls = mutableListOf<String>()
        team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = true,
            runHelper = { name, brief, _ ->
                calls.add("$name:$brief")
                if (name == "helper2" && calls.count { it.startsWith("helper2:") } == 1) {
                    "The page is a cookie wall and has no readable text."
                } else if (name == "helper1") {
                    "Oil changes at this shop cost \$59.99 for up to 5 quarts. Link: https://shop1.example.com/oil"
                } else if (name == "helper2") {
                    "This shop lists a standard oil change at \$49.95. Link: https://shop2.example.com/prices"
                } else {
                    "Full synthetic oil change is \$79.99 at this Cleveland shop. Link: https://shop3.example.com/service"
                }
            }
        )
        val t = team!!
        t.spawn("main", 0, "helper1", "Search shop one Cleveland oil change prices")
        t.spawn("main", 0, "helper2", "Search shop two Cleveland oil change prices")
        t.spawn("main", 0, "helper3", "Search shop three Cleveland oil change prices")
        val inbox = t.readInbox("main", 5000)
        assertTrue(inbox.contains("Helper 'helper2' finished after a retry with a different query"))
        val block = t.reportBlock()
        assertTrue(block.contains("helper1: Oil changes at this shop cost \$59.99"))
        assertTrue(block.contains("Link: https://shop1.example.com/oil"))
        assertTrue(block.contains("helper2: This shop lists a standard oil change at \$49.95"))
        assertTrue(block.contains("Link: https://shop2.example.com/prices"))
        assertTrue(block.contains("helper3: Full synthetic oil change is \$79.99"))
        assertTrue(block.contains("Link: https://shop3.example.com/service"))
        assertTrue(block.contains("3 of 3 helpers came back with a real source."))
        assertEquals(3, t.sourcedCount())
        assertEquals(3, t.helperCount())
    }

    @Test
    fun duplicateLinkIsNotAcceptedAndHelperRetriesWithDifferentQuery() = runBlocking {
        var team: AgentTeam? = null
        val briefs = mutableListOf<String>()
        val calls = mutableMapOf<String, Int>()
        team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = true,
            runHelper = { name, brief, _ ->
                briefs.add(brief)
                val n = calls[name] ?: 0
                calls[name] = n + 1
                if (n > 0) {
                    // Either helper can lose the duplicate race; the retry returns a different link.
                    "Another shop charges \$65. Link: https://other.example.com/oil"
                } else if (name == "helper1") {
                    "First shop charges \$49. Link: https://same.example.com/oil"
                } else {
                    "Same shop charges \$49. Link: https://same.example.com/oil"
                }
            }
        )
        val t = team!!
        t.spawn("main", 0, "helper1", "Find shop A oil prices")
        t.spawn("main", 0, "helper2", "Find shop B oil prices")
        val inbox = t.readInbox("main", 5000)
        assertTrue(inbox.contains("helper2"))
        assertTrue(briefs.any { it.contains("DIFFERENT search query") && it.contains("https://same.example.com/oil") })
        val block = t.reportBlock()
        assertTrue(block.contains("Link: https://same.example.com/oil"))
        assertTrue(block.contains("Link: https://other.example.com/oil"))
        assertTrue(block.contains("2 of 2 helpers came back with a real source."))
    }

    @Test
    fun failedHelperIsCountedHonestly() = runBlocking {
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = true,
            timeCapMs = 250,
            runHelper = { name, _, _ ->
                if (name == "ok") sourced("https://good.example.com/a")
                else kotlinx.coroutines.delay(5000).let { "never" }
            }
        )
        team.spawn("main", 0, "ok", "find one page")
        team.spawn("main", 0, "slow", "find another page")
        team.readInbox("main", 4000)
        assertEquals(1, team.sourcedCount())
        assertEquals(2, team.helperCount())
        val block = team.reportBlock()
        assertTrue(block.contains("1 of 2 helpers came back with a real source."))
        assertTrue(block.contains("slow: no real source"))
    }

    @Test
    fun researchJobGetsThreeDistinctBriefsAndQueries() {
        assertTrue(TeamResearchRules.isResearchJob("find the best Cleveland auto repair shop pricing pages and what they charge for an oil change"))
        assertFalse(TeamResearchRules.isResearchJob("hello"))
        assertFalse(TeamResearchRules.isResearchJob("Run Local Reach Workshop"))
        val briefs = TeamResearchRules.briefs("find the best Cleveland auto repair shop pricing pages and what they charge for an oil change")
        assertEquals(3, briefs.size)
        assertEquals(listOf("helper1", "helper2", "helper3"), briefs.map { it.first })
        val queries = briefs.map { TeamResearchRules.queryOf(it.second) }
        assertEquals(3, queries.distinct().size)
        assertTrue(briefs.all { it.second.contains("Search first with web_search") && it.second.contains("Stop early") && it.second.contains("skip it at once") })
        val page = "Menu\nOur Cleveland shop charges \$59.99 for a standard oil change with up to 5 quarts of oil.\nCall today."
        val line = TeamResearchRules.pickFinding(page, "Cleveland oil change prices")
        assertTrue(line.contains("59.99"))
    }

    // ---- Trigger rules ----

    private fun gh(id: String, name: String = "t", event: String = TriggerRules.EVENT_ISSUE, branch: String = "main") = TriggerItem(
        id = id, name = name, kind = TriggerRules.KIND_GITHUB, repo = "thatscorb98-create/pocket-agent",
        event = event, branch = branch, targetType = TriggerRules.TARGET_INSTRUCTION, instruction = "Tell me what opened."
    )

    @Test
    fun triggerValidationNeedsRepoEventAndTarget() {
        assertNull(TriggerRules.validate(gh("1"), listOf(WorkflowRules.LRW_ID)))
        assertTrue(TriggerRules.validate(gh("1").copy(repo = "not a repo"))!!.contains("owner/repo"))
        assertTrue(TriggerRules.validate(gh("1").copy(event = "starred"))!!.contains("GitHub event"))
        assertTrue(TriggerRules.validate(gh("1", event = TriggerRules.EVENT_PUSH, branch = " "))!!.contains("branch"))
        assertTrue(TriggerRules.validate(gh("1").copy(instruction = " "))!!.contains("what Rook should do"))
        assertTrue(TriggerRules.validate(gh("1").copy(targetType = TriggerRules.TARGET_WORKFLOW, workflowId = "nope"), listOf("money-loop"))!!.contains("not in the workspace"))
        assertNull(TriggerRules.validate(gh("1").copy(targetType = TriggerRules.TARGET_WORKFLOW, workflowId = "money-loop"), listOf("money-loop")))
        val hook = TriggerItem(id = "w", name = "hook", kind = TriggerRules.KIND_WEBHOOK, targetType = TriggerRules.TARGET_INSTRUCTION, instruction = "Read the posted text")
        assertNull(TriggerRules.validate(hook))
    }

    @Test
    fun githubEventsMatchIssuePrAndBranchPush() {
        val issue = JSONObject("""{"id":"1","type":"IssuesEvent","repo":{"name":"thatscorb98-create/pocket-agent"},"created_at":"2026-12-26T13:00:00Z","actor":{"login":"corbin"},"payload":{"action":"opened","issue":{"number":42,"title":"Test trigger","body":"please check","html_url":"https://github.com/thatscorb98-create/pocket-agent/issues/42"}}}""")
        val m = TriggerRules.matchGitHub(gh("1"), issue)
        val issueJsonTextRepo = JSONObject(issue.toString().replace("\"repo\":{\"name\":\"thatscorb98-create/pocket-agent\"}", "\"repo\":\"{\\\"name\\\":\\\"thatscorb98-create/pocket-agent\\\"}\""))
        assertTrue(TriggerRules.matchGitHub(gh("1"), issueJsonTextRepo)!!.contains("issue opened in thatscorb98-create/pocket-agent: #42 Test trigger"))
        assertNotNull(m)
        assertTrue(m!!.contains("issue opened"))
        assertTrue(m.contains("issue opened in thatscorb98-create/pocket-agent: #42 Test trigger"))
        assertTrue(m.contains("https://github.com/thatscorb98-create/pocket-agent/issues/42"))
        assertTrue(m.contains("2026-12-26T13:00:00Z"))
        assertNull(TriggerRules.matchGitHub(gh("1", event = TriggerRules.EVENT_PR), issue))
        assertNull(TriggerRules.matchGitHub(gh("1"), JSONObject(issue.toString().replace("\"opened\"", "\"closed\""))))

        val pr = JSONObject("""{"id":"2","type":"PullRequestEvent","repo":{"name":"r"},"created_at":"2026-12-26T13:01:00Z","actor":{"login":"corbin"},"payload":{"action":"opened","pull_request":{"number":7,"title":"Add triggers","body":"body","html_url":"https://github.com/o/r/pull/7"}}}""")
        val pm = TriggerRules.matchGitHub(gh("2", event = TriggerRules.EVENT_PR), pr)
        assertNotNull(pm)
        assertTrue(pm!!.contains("pull request opened"))
        assertTrue(pm.contains("#7 Add triggers"))

        val push = JSONObject("""{"id":"3","type":"PushEvent","repo":{"name":"o/r"},"created_at":"2026-12-26T13:02:00Z","actor":{"login":"corbin"},"payload":{"ref":"refs/heads/main","head":"abcdef1234567890","commits":[{"message":"Piece 30 live trigger proof"}]}}""")
        val sm = TriggerRules.matchGitHub(gh("3", event = TriggerRules.EVENT_PUSH, branch = "main"), push)
        assertNotNull(sm)
        assertTrue(sm!!.contains("branch main"))
        assertTrue(sm.contains("Piece 30 live trigger proof"))
        assertNull(TriggerRules.matchGitHub(gh("3", event = TriggerRules.EVENT_PUSH, branch = "dev"), push))
    }

    @Test
    fun webhookTokenLinkAndNtfyMessage() {
        val token = TriggerRules.newToken()
        assertTrue(token.startsWith("rook-"))
        assertEquals(29, token.length)
        assertTrue(TriggerRules.webhookLink(token).startsWith("https://ntfy.sh/rook-"))
        assertTrue(token != TriggerRules.newToken())
        val msg = TriggerRules.parseNtfyLine("""{"id":"abc","time":1798288228,"event":"message","topic":"$token","title":"Deploy","message":"Run the check now"}""")
        assertNotNull(msg)
        assertEquals("Deploy\nRun the check now", TriggerRules.webhookText(msg!!))
        assertNull(TriggerRules.parseNtfyLine("""{"id":"x","event":"open","topic":"t"}"""))
        assertNull(TriggerRules.parseNtfyLine("not json"))
    }

    @Test
    fun repoAndTargetLabelsArePlain() {
        assertEquals("thatscorb98-create" to "pocket-agent", TriggerRules.splitRepo("https://github.com/thatscorb98-create/pocket-agent"))
        assertEquals("a" to "b", TriggerRules.splitRepo(" a/b.git "))
        assertNull(TriggerRules.splitRepo("nope"))
        assertEquals("Issue opened", TriggerRules.eventLabel(TriggerRules.EVENT_ISSUE))
        assertTrue(TriggerRules.targetLabel(gh("1").copy(instruction = "Do something plain")).contains("Saved instruction: Do something plain"))
        assertTrue(TriggerRules.targetLabel(gh("1").copy(targetType = TriggerRules.TARGET_WORKFLOW, workflowId = "money-loop")).contains("Workflow: money-loop"))
    }
}
