package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FeaturesV1100Test {

    @Test
    fun hostReadsFromUrl() {
        assertEquals("cpdocket.cp.cuyahogacounty.gov", BrowserRules.host("https://cpdocket.cp.cuyahogacounty.gov/tos.aspx"))
        assertEquals("example.com", BrowserRules.host("http://example.com/a/b?c=d"))
        assertEquals("example.com", BrowserRules.host("example.com/page"))
        assertEquals("", BrowserRules.host(""))
    }

    @Test
    fun statusLineNamesSpectatingOrTakeover() {
        assertEquals(
            "Rook is browsing: cpdocket.cp.cuyahogacounty.gov",
            BrowserRules.status("https://cpdocket.cp.cuyahogacounty.gov/tos.aspx", false)
        )
        assertEquals(
            "You have control. Rook is waiting.",
            BrowserRules.status("https://cpdocket.cp.cuyahogacounty.gov/tos.aspx", true)
        )
        assertEquals("Rook is browsing", BrowserRules.status("", false))
    }

    @Test
    fun actionLinesShowTapAndTyping() {
        assertEquals("Rook tapped: CRIMINAL SEARCH BY NAME", BrowserRules.tapped("CRIMINAL SEARCH BY NAME"))
        assertEquals("Rook typed into: Last Name", BrowserRules.typed("Last Name"))
        assertEquals("Rook tapped: Search by case number", BrowserRules.tapped("  Search\n  by case number "))
    }

    @Test
    fun failedStepNamesStepTargetAndWhatPageShowed() {
        val msg = BrowserRules.failedStep(
            "click",
            "#SheetContentPlaceHolder_rbCrName",
            "https://cpdocket.cp.cuyahogacounty.gov/Search.aspx",
            "Criminal Search",
            "The requested field is not on this page"
        )
        assertTrue(msg.contains("step click failed"))
        assertTrue(msg.contains("#SheetContentPlaceHolder_rbCrName"))
        assertTrue(msg.contains("Search.aspx"))
        assertTrue(msg.contains("Criminal Search"))
        assertTrue(msg.contains("Page showed: The requested field is not on this page"))
        assertTrue(msg.contains("Page: https://cpdocket.cp.cuyahogacounty.gov/Search.aspx (Criminal Search)"))
    }

    @Test
    fun failedStepHandlesEmptyPage() {
        val msg = BrowserRules.failedStep("type_into", "Last Name", "", "", "")
        assertTrue(msg.contains("step type_into failed"))
        assertTrue(msg.contains("Page: (no page loaded)"))
        assertTrue(msg.contains("(the page was empty)"))
    }

    @Test
    fun loadFailedKeepsReasonAndSaysTryAnotherUrl() {
        val msg = BrowserRules.loadFailed("https://cpdocket.cp.cuyahogacounty.gov/CrCaseSearch.aspx", "net::ERR_NAME_NOT_RESOLVED")
        assertTrue(msg.contains("step open_url failed"))
        assertTrue(msg.contains("CrCaseSearch.aspx"))
        assertTrue(msg.contains("ERR_NAME_NOT_RESOLVED"))
        assertTrue(msg.contains("Try another URL or the next search result"))
    }

    @Test
    fun loadFailedWithBlankReasonStillHasMessage() {
        val msg = BrowserRules.loadFailed("https://example.com", "")
        assertTrue(msg.contains("step open_url failed"))
        assertTrue(msg.contains("the page did not load"))
        assertTrue(msg.contains("Try another URL"))
    }

    @Test
    fun promptTellsRookToRetryAndFollowPostbacks() {
        val p = AgentPrompt.SYSTEM
        assertTrue(p.contains("try another URL or the next search result"))
        assertTrue(p.contains("__doPostBack"))
        assertTrue(p.contains("postback"))
        assertTrue(p.contains("Type into fields by their label"))
        assertTrue(p.contains("names the exact step and what the page showed"))
        assertTrue(p.contains("do not blame the site"))
    }
}
