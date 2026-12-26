package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class Piece34Test {

    private fun entry(id: Long, botId: Long, kind: String, title: String, ref: String = "", at: Long = 0L, pinned: Boolean = false) =
        LibraryEntry(id, botId, kind, title, ref, "", at, pinned, at)

    @Test
    fun typeChipsAreTheSixLibraryFiltersInOrder() {
        assertEquals(
            listOf("All", "Files", "Pages", "Images", "Links", "Results"),
            LibraryRules.typeChips.map { it.second }
        )
        assertEquals(LibraryRules.IMAGE, LibraryRules.libraryKindOf("rook-picture.jpg"))
        assertEquals(LibraryRules.FILE, LibraryRules.libraryKindOf("brief.pdf"))
        assertEquals(LibraryRules.FILE, LibraryRules.libraryKindOf("budget.xlsx"))
    }

    @Test
    fun countsAndTypeFilterWork() {
        val items = listOf(
            entry(1, 1, LibraryRules.FILE, "brief.pdf"),
            entry(2, 1, LibraryRules.IMAGE, "rook.jpg"),
            entry(3, 1, LibraryRules.PAGE, "Today page", "https://thatscorb98-create.github.io/rook-pages/share/abc.html"),
            entry(4, 2, LibraryRules.LINK, "example.com", "https://example.com/a"),
            entry(5, 2, LibraryRules.RESULT, "Saved answer")
        )
        val counts = LibraryRules.counts(items)
        assertEquals(5, counts[LibraryRules.ALL])
        assertEquals(1, counts[LibraryRules.FILE])
        assertEquals(1, counts[LibraryRules.PAGE])
        assertEquals(1, counts[LibraryRules.IMAGE])
        assertEquals(1, counts[LibraryRules.LINK])
        assertEquals(1, counts[LibraryRules.RESULT])
        assertEquals(listOf("brief.pdf"), LibraryRules.filterEntries(items, LibraryRules.FILE, "", emptyMap()).map { it.title })
        assertEquals(listOf("Today page"), LibraryRules.filterEntries(items, LibraryRules.PAGE, "", emptyMap()).map { it.title })
        assertEquals(listOf("rook.jpg"), LibraryRules.filterEntries(items, LibraryRules.IMAGE, "", emptyMap()).map { it.title })
        assertEquals(listOf("example.com"), LibraryRules.filterEntries(items, LibraryRules.LINK, "", emptyMap()).map { it.title })
        assertEquals(listOf("Saved answer"), LibraryRules.filterEntries(items, LibraryRules.RESULT, "", emptyMap()).map { it.title })
    }

    @Test
    fun oneBotLibraryNeverShowsAnotherBotsItems() {
        val items = listOf(
            entry(1, 1, LibraryRules.FILE, "rook-file.pdf"),
            entry(2, 2, LibraryRules.FILE, "scout-file.pdf"),
            entry(3, 2, LibraryRules.RESULT, "Scout result")
        )
        val names = mapOf(1L to "Rook", 2L to "Scout")
        val scout = items.filter { LibraryRules.visibleTo(it, 2L) }
        assertEquals(2, scout.size)
        assertTrue(scout.all { it.botId == 2L })
        assertTrue(scout.none { it.title == "rook-file.pdf" })
        val all = items.filter { LibraryRules.visibleTo(it, 0L) }
        assertEquals(3, all.size)
        assertEquals(listOf("rook-file.pdf"), LibraryRules.filterEntries(items, LibraryRules.ALL, "", names).filter { it.botId == 1L }.map { it.title })
    }

    @Test
    fun searchFindsByTitleAndByBotName() {
        val items = listOf(
            entry(1, 1, LibraryRules.FILE, "Chess report.pdf"),
            entry(2, 2, LibraryRules.RESULT, "Launch checklist")
        )
        val names = mapOf(1L to "Rook", 2L to "Scout")
        assertEquals(listOf("Chess report.pdf"), LibraryRules.filterEntries(items, LibraryRules.ALL, "chess", names).map { it.title })
        assertEquals(listOf("Launch checklist"), LibraryRules.filterEntries(items, LibraryRules.ALL, "scout", names).map { it.title })
        assertEquals(1, LibraryRules.filterEntries(items, LibraryRules.ALL, "rook", names).size)
        assertEquals(0, LibraryRules.filterEntries(items, LibraryRules.ALL, "nothing", names).size)
    }

    @Test
    fun groupsAreTodayYesterdayThisWeekEarlierNewestFirst() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 26, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        fun at(daysAgo: Int, hour: Int): Long = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, -daysAgo)
            set(Calendar.HOUR_OF_DAY, hour)
        }.timeInMillis
        val items = listOf(
            entry(1, 1, LibraryRules.FILE, "earlier", at = at(20, 9)),
            entry(2, 1, LibraryRules.FILE, "old today", at = at(0, 8)),
            entry(3, 1, LibraryRules.FILE, "new today", at = at(0, 10)),
            entry(4, 1, LibraryRules.FILE, "yesterday", at = at(1, 9)),
            entry(5, 1, LibraryRules.FILE, "this week", at = at(4, 9))
        )
        val grouped = LibraryRules.grouped(items, now)
        assertEquals(listOf("Today", "Yesterday", "This week", "Earlier"), grouped.map { it.first })
        assertEquals(listOf("new today", "old today"), grouped[0].second.map { it.title })
        assertEquals(listOf("yesterday"), grouped[1].second.map { it.title })
        assertEquals(listOf("this week"), grouped[2].second.map { it.title })
        assertEquals(listOf("earlier"), grouped[3].second.map { it.title })
    }

    @Test
    fun pinnedItemsSitApartFromRecencyGroups() {
        val now = System.currentTimeMillis()
        val items = listOf(
            entry(1, 1, LibraryRules.FILE, "pinned file", at = now - 10_000, pinned = true),
            entry(2, 1, LibraryRules.FILE, "normal file", at = now - 5_000)
        )
        assertEquals(listOf("pinned file"), LibraryRules.pinned(items).map { it.title })
        assertEquals(listOf("normal file"), LibraryRules.unpinned(items).map { it.title })
        assertEquals(listOf("normal file"), LibraryRules.grouped(LibraryRules.unpinned(items), now).flatMap { it.second }.map { it.title })
    }

    @Test
    fun factsShowKindSizeAndHost() {
        assertEquals("example.com", LibraryRules.host("https://example.com/a/b?x=1"))
        assertEquals("thatscorb98-create.github.io", LibraryRules.host("https://thatscorb98-create.github.io/rook-pages/share/abc.html"))
        assertEquals("Page · thatscorb98-create.github.io", LibraryRules.pageFact("https://thatscorb98-create.github.io/rook-pages/share/abc.html"))
        assertEquals("Link · example.com", LibraryRules.linkFact("https://example.com/a"))
        assertEquals("PDF · 2.0 KB", LibraryRules.fileFact("brief.pdf", 2048))
        assertEquals("IMAGE · 500 B", LibraryRules.fileFact("pic.png", 500))
        assertEquals("1.5 MB", LibraryRules.sizeText(1024L * 1024L + 512L * 1024L))
    }

    @Test
    fun savedResultTitleComesFromTheFirstLine() {
        val text = "# Launch checklist\n\n- Ship the Library\n- Tell Corbin"
        assertEquals("Launch checklist", LibraryRules.titleFromText(text))
        assertEquals("Launch checklist - Ship the Library - Tell Corbin", LibraryRules.previewLine(text))
        assertEquals("Saved result", LibraryRules.titleFromText("   \n  "))
    }

    @Test
    fun labelsArePlainWords() {
        assertEquals("File", LibraryRules.kindLabel(LibraryRules.FILE))
        assertEquals("Page", LibraryRules.kindLabel(LibraryRules.PAGE))
        assertEquals("Image", LibraryRules.kindLabel(LibraryRules.IMAGE))
        assertEquals("Link", LibraryRules.kindLabel(LibraryRules.LINK))
        assertEquals("Result", LibraryRules.kindLabel(LibraryRules.RESULT))
        assertEquals("Save result", BubbleRules.label(BubbleAction.SAVE_RESULT))
        assertTrue(BubbleRules.actionsFor(UiItem.Agent("Done")).contains(BubbleAction.SAVE_RESULT))
        assertFalse(BubbleRules.actionsFor(UiItem.Agent("Done"), isNormal = false).contains(BubbleAction.SAVE_RESULT))
        assertFalse(BubbleRules.actionsFor(UiItem.User("Hi")).contains(BubbleAction.SAVE_RESULT))
    }
}
