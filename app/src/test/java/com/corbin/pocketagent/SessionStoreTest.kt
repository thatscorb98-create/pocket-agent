package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStoreTest {
    private fun seed(store: SessionStore, userText: String, reply: String) {
        store.items().add(UiItem.User(userText))
        store.items().add(UiItem.Step("open_url", StepState.DONE))
        store.items().add(UiItem.Agent(reply))
        store.history().add(ChatMessage("user", userText))
        store.history().add(ChatMessage("assistant", reply))
    }

    @Test
    fun normalModeStartsNormalAndKeepsItsChat() {
        val store = SessionStore()
        assertFalse(store.isIncognito())
        seed(store, "hi", "hello")
        store.enterMode(Mode.ABLITERATED)
        assertTrue(store.isIncognito())
        // Normal chat stays in memory, untouched by entering abliterated mode.
        store.enterMode(Mode.NORMAL)
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
    }

    @Test
    fun abliteratedModesChatIsSeparateFromNormal() {
        val store = SessionStore()
        seed(store, "normal question", "normal answer")
        store.enterMode(Mode.ABLITERATED)
        assertTrue(store.items().isEmpty())
        assertTrue(store.history().isEmpty())
        seed(store, "secret question", "secret answer")
        assertEquals(3, store.items().size)
    }

    @Test
    fun leavingAbliteratedWipesItsChatStepsAndHistory() {
        val store = SessionStore()
        store.enterMode(Mode.ABLITERATED)
        seed(store, "secret question", "secret answer")
        store.enterMode(Mode.NORMAL)
        // Back in abliterated mode, nothing from the old session is left.
        store.enterMode(Mode.ABLITERATED)
        assertTrue(store.items().isEmpty())
        assertTrue(store.history().isEmpty())
    }

    @Test
    fun leavingTheAppWipesAbliteratedSessionButKeepsNormal() {
        val store = SessionStore()
        seed(store, "normal question", "normal answer")
        store.enterMode(Mode.ABLITERATED)
        seed(store, "secret question", "secret answer")
        store.onAppLeft()
        assertTrue(store.items().isEmpty())
        assertTrue(store.history().isEmpty())
        store.enterMode(Mode.NORMAL)
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
    }

    @Test
    fun switchingToSameModeDoesNotWipeAbliterated() {
        val store = SessionStore()
        store.enterMode(Mode.ABLITERATED)
        seed(store, "secret question", "secret answer")
        store.enterMode(Mode.ABLITERATED)
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
    }
}
