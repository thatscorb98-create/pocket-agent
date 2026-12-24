package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EndpointsTest {
    @Test
    fun normalPrefersGeminiWhenBothKeysExist() {
        val ep = Endpoints.normal("gem-key", "nv-key")
        assertNotNull(ep)
        assertEquals("gemini", ep!!.provider)
        assertEquals("gemini-2.5-flash", ep.model)
        assertEquals("https://generativelanguage.googleapis.com/v1beta", ep.baseUrl)
    }

    @Test
    fun normalUsesNvidiaWhenGeminiMissing() {
        val ep = Endpoints.normal("", "nv-key")
        assertNotNull(ep)
        assertEquals("nvidia", ep!!.provider)
        assertEquals("https://integrate.api.nvidia.com/v1", ep.baseUrl)
        assertEquals("meta/llama-3.3-70b-instruct", ep.model)
    }

    @Test
    fun normalIsNullWhenNoBuiltInKey() {
        assertNull(Endpoints.normal("", ""))
        assertNull(Endpoints.normal("   ", "  "))
    }

    @Test
    fun customNeedsAllThreeFields() {
        assertNull(Endpoints.custom("https://host/v1", "", "model"))
        assertNull(Endpoints.custom("", "key", "model"))
        assertNull(Endpoints.custom("https://host/v1", "key", ""))
        assertNull(Endpoints.custom("ftp://host/v1", "key", "model"))
        val ep = Endpoints.custom(" https://host/v1/ ", " key ", " model-id ")
        assertNotNull(ep)
        assertEquals("custom", ep!!.provider)
        assertEquals("https://host/v1", ep.baseUrl)
        assertEquals("key", ep.key)
        assertEquals("model-id", ep.model)
    }

    @Test
    fun urlsAreBuiltWithoutDoubleSlashes() {
        assertEquals("https://host/v1/chat/completions", Endpoints.chatCompletionsUrl("https://host/v1/"))
        assertEquals("https://host/v1/chat/completions", Endpoints.chatCompletionsUrl("https://host/v1"))
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            Endpoints.geminiUrl(Endpoints.GEMINI_BASE, Endpoints.GEMINI_MODEL)
        )
    }
}
