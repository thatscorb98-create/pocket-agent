package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Piece18Test {
    private class MemStore : GitHubTokenStore {
        var t = ""; var l = ""; var s = ""
        override fun saveToken(token: String) { t = token }
        override fun token(): String? = t
        override fun saveLogin(login: String) { l = login }
        override fun login(): String = l
        override fun clear() { t = ""; l = ""; s = "" }
        override fun saveScopes(scopes: String) { s = scopes }
        override fun scopes(): String = s
    }
    private class MemWait : GitHubWaitStore {
        var code: DeviceCode? = null; var next = 0L
        override fun save(code: DeviceCode, nextPollAt: Long) { this.code = code; next = nextPollAt }
        override fun load(): Pair<DeviceCode, Long>? = code?.let { it to next }
        override fun clear() { code = null; next = 0L }
    }
    private fun code(now: Long) = DeviceCode("dev", "ABCD-1234", "https://github.com/login/device", 900, 5, now)

    @Test fun waitingCodeSurvivesNewConnectorAndClearsOnToken() {
        val store = MemStore(); val wait = MemWait(); var now = 1_000_000L
        var result: PollResult = PollResult.Pending
        val flow = GitHubDeviceFlow(post = { url, _ -> if (url.contains("device/code")) HttpX.Res(200, "{\"device_code\":\"dev\",\"user_code\":\"ABCD-1234\",\"expires_in\":900,\"interval\":5}") else when (result) {
            is PollResult.Pending -> HttpX.Res(200, "{\"error\":\"authorization_pending\"}")
            is PollResult.Token -> HttpX.Res(200, "{\"access_token\":\"tok\"}")
            else -> HttpX.Res(500, "{}")
        } }, clock = { now })
        val c1 = GitHubConnector(flow, store, { now }, wait)
        assertTrue(c1.start() is GitHubState.Waiting)
        assertEquals("ABCD-1234", wait.code?.userCode)
        assertNotNull(wait.next)
        val c2 = GitHubConnector(flow, store, { now }, wait)
        assertTrue(c2.reload() is GitHubState.Waiting)
        assertTrue(c2.pollOnce() is GitHubState.Waiting)
        result = PollResult.Token("tok")
        val done = c2.pollOnce()
        assertTrue(done is GitHubState.Connected)
        assertEquals("tok", store.t)
        assertEquals(null, wait.code)
    }

    @Test fun expiredWaitingCodeExpiresCleanly() {
        val store = MemStore(); val wait = MemWait(); var now = 1_000_000L
        wait.save(code(now), now + 5000)
        assertTrue(GitHubConnector(GitHubDeviceFlow(post = { _, _ -> HttpX.Res(500, "{}") }), store, { now }, wait).state is GitHubState.Waiting)
        now += 901_000L
        assertTrue(GitHubConnector(GitHubDeviceFlow(post = { _, _ -> HttpX.Res(500, "{}") }), store, { now }, wait).state is GitHubState.Disconnected)
    }

    @Test fun missingRepoOrWorkflowIsReportedAndKept() {
        val store = MemStore(); store.t = "tok"; store.l = "corbin"
        val c = GitHubConnector(GitHubDeviceFlow(post = { _, _ -> HttpX.Res(500, "{}") }), store)
        c.applyIdentity("corbin", listOf("read:user"))
        val s = c.state as GitHubState.Connected
        assertEquals(listOf("repo", "workflow"), s.missingScopes)
        c.applyIdentity("corbin", listOf("repo", "workflow", "read:user"))
        assertTrue((c.state as GitHubState.Connected).missingScopes.isEmpty())
        assertEquals("tok", store.t)
    }

    @Test fun oneWorkspaceScopeCoversMailCalendarAndDrive() {
        val granted = GoogleScopes.WORKSPACE.joinToString(" ")
        assertEquals(emptyList<String>(), OAuthRules.missingScopes(granted, GoogleScopes.WORKSPACE))
        assertTrue(OAuthRules.hasScope(granted, GoogleScopes.DRIVE))
        assertTrue(OAuthRules.hasScope(granted, GoogleScopes.CALENDAR_EVENTS))
        assertTrue(GoogleScopes.GMAIL.all { OAuthRules.hasScope(granted, it) })
        assertFalse(OAuthRules.hasScope(GoogleScopes.GMAIL.joinToString(" "), GoogleScopes.DRIVE))
    }

    @Test fun driveUrlsEncodeFolderSearchAndLink() {
        assertTrue(DriveRules.listUrl("").contains("root"))
        assertTrue(DriveRules.searchUrl("my report").contains("my%20report"))
        assertTrue(DriveRules.permissionUrl("abc").endsWith("/abc/permissions"))
        assertEquals("https://drive.google.com/file/d/abc/view", DriveRules.fileLink("abc"))
    }
}
