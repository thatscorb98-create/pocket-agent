package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesV190Test {
    private fun bot(id: Long, name: String, color: String, archived: Boolean = false) =
        Bot(id, name, "", color, archived, 0L)

    private val bots = listOf(
        bot(1, "Rook", "blue"),
        bot(2, "Worthy", "teal"),
        bot(3, "Ai Page", "red"),
        bot(4, "Dale", "green"),
        bot(5, "Traffy", "amber"),
        bot(6, "Old", "violet", archived = true),
        bot(7, "zoe", "violet")
    )

    @Test
    fun avatarInitialUsesFirstLetterUppercaseAndFallsBack() {
        assertEquals("W", MenuRules.initial("Worthy"))
        assertEquals("Z", MenuRules.initial("zoe"))
        assertEquals("A", MenuRules.initial("  Ai Page"))
        assertEquals("?", MenuRules.initial(""))
        assertEquals("?", MenuRules.initial("   "))
    }

    @Test
    fun contactsListActiveBotsWithTheirOwnColoursAndActiveFlag() {
        val contacts = MenuRules.contacts(bots, activeId = 2, abliterated = false)
        // Rook first, then the other active bots by name. Archived bots are not shown.
        assertEquals(listOf("Rook", "Ai Page", "Dale", "Traffy", "Worthy", "zoe"), contacts.map { it.name })
        assertFalse(contacts.any { it.name == "Old" })
        val worthy = contacts.first { it.id == 2L }
        assertEquals("W", worthy.initial)
        assertEquals(BotColors.of("teal"), worthy.color)
        assertTrue(worthy.active)
        assertEquals(0xFF14B8A6.toInt(), worthy.color)
        assertFalse(contacts.first { it.id == 1L }.active)
        val byName = contacts.associateBy { it.name }
        assertEquals(BotColors.of("red"), byName.getValue("Ai Page").color)
        assertEquals(BotColors.of("green"), byName.getValue("Dale").color)
        assertEquals(BotColors.of("amber"), byName.getValue("Traffy").color)
    }

    @Test
    fun abliteratedShowsNoBotsAndNoChats() {
        assertTrue(MenuRules.contacts(bots, 1L, abliterated = true).isEmpty())
        val rows = listOf(ChatTitleRow(1L, "Rook", "hello there", 100L))
        assertTrue(MenuRules.chats(rows, abliterated = true).isEmpty())
        assertTrue(MenuRules.ABL_EMPTY_LINE.contains("no bots"))
        assertTrue(MenuRules.ABL_EMPTY_LINE.contains("no past chats"))
    }

    @Test
    fun noBotsHasOnePlainLine() {
        assertTrue(MenuRules.contacts(emptyList(), 1L, abliterated = false).isEmpty())
        assertTrue(MenuRules.EMPTY_BOTS_LINE.isNotBlank())
        assertFalse(MenuRules.EMPTY_BOTS_LINE.contains("\n"))
    }

    @Test
    fun chatTitleUsesFirstLineAndCutsLongText() {
        assertEquals("Plan the trip", MenuRules.chatTitle("Plan the trip\nwith less noise"))
        assertEquals("hello world", MenuRules.chatTitle("hello   world"))
        assertEquals("", MenuRules.chatTitle("   \n  \n"))
        val long = "a".repeat(100)
        val title = MenuRules.chatTitle(long)
        assertEquals(MenuRules.MAX_CHAT_TITLE, title.length)
        assertTrue(title.endsWith("\u2026"))
    }

    @Test
    fun pastChatsAreNewestFirstUniqueAndLimited() {
        val rows = listOf(
            ChatTitleRow(1L, "Rook", "first chat", 500L),
            ChatTitleRow(2L, "Worthy", "plan the week", 400L),
            ChatTitleRow(1L, "Rook", "FIRST chat", 300L), // duplicate title for same bot
            ChatTitleRow(2L, "Worthy", "plan the week", 250L), // duplicate from same bot
            ChatTitleRow(3L, "Dale", "first chat", 200L) // same title, different bot: kept
        )
        val chats = MenuRules.chats(rows, abliterated = false)
        assertEquals(listOf("first chat", "plan the week", "first chat"), chats.map { it.title })
        assertEquals(1L, chats[0].botId)
        assertEquals("Rook", chats[0].botName)
        assertEquals(2L, chats[1].botId)
        assertEquals(3L, chats[2].botId)

        val many = (1..20).map { ChatTitleRow(1L, "Rook", "chat number $it", 100L - it) }
        val limited = MenuRules.chats(many, abliterated = false)
        assertEquals(MenuRules.MAX_PAST_CHATS, limited.size)
        assertEquals("chat number 1", limited.first().title)

        assertTrue(MenuRules.chats(listOf(ChatTitleRow(1L, "Rook", "   ", 1L)), abliterated = false).isEmpty())
    }

    @Test
    fun botColoursStayStableAcrossTheApp() {
        // The bot editor offers exactly these keys, and the menu readsthe same colour map.
        val keys = BotColors.keys
        assertTrue(keys.containsAll(listOf("blue", "green", "amber", "violet", "teal", "red")))
        for (k in keys) assertEquals(BotColors.of(k), BotColors.of(bot(2, "X", k)))
        val contacts = MenuRules.contacts(listOf(bot(2, "Worthy", "teal")), 2L, false)
        assertEquals(BotColors.of("teal"), contacts.first().color)
    }
}
