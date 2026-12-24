package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentParserTest {
    @Test
    fun plainTextIsFinal() {
        val r = AgentParserTestHelper.parse("Hello Corbin, here is what I found.")
        assertTrue(r is ParsedReply.Final)
        assertEquals("Hello Corbin, here is what I found.", (r as ParsedReply.Final).text)
    }

    @Test
    fun toolCallWithArgs() {
        val r = Agent.parseReply("""{"tool":"open_url","args":{"url":"https://example.com"}}""")
        assertTrue(r is ParsedReply.Tool)
        val call = (r as ParsedReply.Tool).call
        assertEquals("open_url", call.name)
        assertEquals("https://example.com", call.args.optString("url"))
    }

    @Test
    fun toolCallFlatForm() {
        val r = Agent.parseReply("""{"tool":"open_url","url":"https://example.org"}""")
        assertTrue(r is ParsedReply.Tool)
        assertEquals("https://example.org", (r as ParsedReply.Tool).call.args.optString("url"))
    }

    @Test
    fun toolCallInCodeFence() {
        val r = Agent.parseReply("```json\n{\"tool\":\"open_url\",\"args\":{\"url\":\"https://a.test\"}}\n```")
        assertTrue(r is ParsedReply.Tool)
        assertEquals("open_url", (r as ParsedReply.Tool).call.name)
    }

    @Test
    fun toolCallWrappedInSentence() {
        val r = Agent.parseReply("Sure, I will open it. {\"tool\":\"open_url\",\"args\":{\"url\":\"https://b.test\"}}")
        assertTrue(r is ParsedReply.Tool)
        assertEquals("https://b.test", (r as ParsedReply.Tool).call.args.optString("url"))
    }

    @Test
    fun finalObjectBecomesText() {
        val r = Agent.parseReply("""{"final":"Done. I opened the page."}""")
        assertTrue(r is ParsedReply.Final)
        assertEquals("Done. I opened the page.", (r as ParsedReply.Final).text)
    }

    @Test
    fun unknownJsonWithoutToolIsPlainText() {
        val r = Agent.parseReply("""{"foo":"bar"}""")
        assertTrue(r is ParsedReply.Final)
    }
}

private object AgentParserTestHelper {
    fun parse(s: String) = Agent.parseReply(s)
}
