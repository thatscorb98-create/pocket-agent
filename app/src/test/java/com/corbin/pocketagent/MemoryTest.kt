package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTest {
    @Test
    fun rememberThenRecallFindsTheFact() {
        val backend = InMemoryBackend()
        val m = MemoryService(backend)
        val r = m.remember("Corbin's favorite color is blue")
        assertTrue(r.startsWith("Remembered"))
        val hits = m.recall("what is my favorite color")
        assertEquals(listOf("Corbin's favorite color is blue"), hits)
        assertTrue(m.recallText("favorite color").contains("blue"))
    }

    @Test
    fun rememberSkipsDuplicatesAndNewestFactIsFirst() {
        val backend = InMemoryBackend()
        var now = 1000L
        val m = MemoryService(backend, incognito = { false }, clock = { now })
        m.remember("Corbin lives in Texas")
        now = 2000L
        m.remember("Corbin likes coffee")
        assertTrue(m.remember("corbin likes coffee").startsWith("Already remembered"))
        val facts = m.facts()
        assertEquals(2, facts.size)
        assertEquals("Corbin likes coffee", facts.first().text)
        assertEquals("chat", facts.first().source)
    }

    @Test
    fun deleteFactRemovesIt() {
        val backend = InMemoryBackend()
        val m = MemoryService(backend)
        m.remember("Corbin has a cat")
        val id = m.facts().first().id
        assertTrue(m.deleteFact(id))
        assertTrue(m.facts().isEmpty())
        assertTrue(m.recall("cat").isEmpty())
    }

    @Test
    fun promptBlockHasAtMost15FactsAndOpenTasksAndStaysSmall() {
        val backend = InMemoryBackend()
        var now = 0L
        val m = MemoryService(backend, incognito = { false }) { ++now }
        for (i in 1..30) m.remember("Fact number $i about Corbin and his work")
        m.startTask("Write the weekly report to a file")
        val block = m.promptBlock("report")
        val factLines = block.lines().filter { it.startsWith("- ") && it.contains("(learned ") }
        val taskLines = block.lines().filter { it.startsWith("- [") }
        assertEquals(15, factLines.size)
        assertEquals(1, taskLines.size)
        assertTrue(taskLines[0].contains("Write the weekly report"))
        assertTrue("prompt block too big: ${block.length}", block.length <= MemoryService.MAX_PROMPT_CHARS)
    }

    @Test
    fun promptBlockIsEmptyWhenNothingIsKnown() {
        val m = MemoryService(InMemoryBackend())
        assertEquals("", m.promptBlock("hello"))
    }

    @Test
    fun taskSurvivesServiceRestart() {
        val backend = InMemoryBackend()
        val first = MemoryService(backend, incognito = { false }, clock = { 100L })
        val id = first.startTask("Open example.com and read the page")
        assertNotNull(id)
        first.touchTask(id, TaskStatus.WORKING, "open_url https://example.com")

        // Simulate app restart: a new service over the same on-phone store.
        val second = MemoryService(backend, incognito = { false }, clock = { 200L })
        val open = second.openTasks()
        assertEquals(1, open.size)
        assertEquals("Open example.com and read the page", open[0].text)
        assertEquals(TaskStatus.WORKING, open[0].status)
        assertTrue(open[0].done.contains("open_url"))
        assertTrue(second.promptBlock("example").contains("Open example.com"))

        second.finishTask(open[0].id, TaskStatus.DONE, "Answered.")
        assertTrue(MemoryService(backend).openTasks().isEmpty())
    }

    @Test
    fun failedTaskIsNoLongerOpen() {
        val backend = InMemoryBackend()
        val m = MemoryService(backend)
        val id = m.startTask("Do something")
        m.finishTask(id, TaskStatus.FAILED, "Model call failed")
        assertTrue(m.openTasks().isEmpty())
    }

    @Test
    fun messagesAndSessionNotesAreSavedInNormalMode() {
        val backend = InMemoryBackend()
        val m = MemoryService(backend)
        m.saveMessage("user", "hello")
        m.saveMessage("assistant", "hi there")
        assertEquals(2, m.recentMessages(10).size)
        m.logSession()
        assertEquals(1, backend.notes().size)
        assertTrue(backend.notes()[0].text.contains("2 messages"))
        assertEquals("hi there", m.recentMessages(1).single().content)
    }

    @Test
    fun incognitoWritesNothingToFactsTasksMessagesOrNotes() {
        val backend = InMemoryBackend()
        var incognito = true
        val m = MemoryService(backend, incognito = { incognito })

        val r = m.remember("Corbin's secret is blue")
        assertTrue(r.contains("Not saved"))
        assertNull(m.startTask("Secret task"))
        m.touchTask(1, TaskStatus.WORKING, "step") // no-op in incognito
        m.finishTask(1, TaskStatus.DONE, "done")
        m.saveMessage("user", "secret message")
        m.saveMessage("assistant", "secret answer")
        m.logSession()

        // Nothing touched the store: no facts, no tasks (open or closed), no messages, no notes.
        assertTrue(backend.facts().isEmpty())
        assertTrue(backend.openTasks().isEmpty())
        assertTrue(backend.recentMessages(100).isEmpty())
        assertTrue(backend.notes().isEmpty())
        assertTrue(m.recall("secret").isEmpty())
        assertTrue(m.recallText("secret").contains("off in incognito"))
        assertTrue(m.facts().isEmpty())
        assertFalse(m.deleteFact(1))
        assertEquals("", m.promptBlock("secret"))

        // Even after leaving incognito mode, the disk store is still empty.
        incognito = false
        assertTrue(backend.facts().isEmpty())
        assertTrue(backend.recentMessages(100).isEmpty())
        assertTrue(backend.notes().isEmpty())
        assertTrue(m.openTasks().isEmpty())
    }

    @Test
    fun factsAreNotWrittenInIncognitoEvenIfBackendIsSharedWithNormal() {
        val backend = InMemoryBackend()
        val m = MemoryService(backend, incognito = { false })
        m.remember("Corbin's normal fact")
        val inc = MemoryService(backend, incognito = { true })
        inc.remember("incognito fact")
        assertEquals(1, backend.facts().size)
        assertEquals("Corbin's normal fact", backend.facts()[0].text)
    }
}
