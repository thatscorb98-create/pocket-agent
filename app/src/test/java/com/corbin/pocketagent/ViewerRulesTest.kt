package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ViewerRulesTest {
    @Test
    fun viewerKindsCoverImagesTextPdfXlsxPptxAndOther() {
        assertEquals("image", FileViewerRules.kind("photo.JPG"))
        assertEquals("image", FileViewerRules.kind("shot.webp"))
        assertEquals("text", FileViewerRules.kind("notes.txt"))
        assertEquals("text", FileViewerRules.kind("README.md"))
        assertEquals("text", FileViewerRules.kind("data.csv"))
        assertEquals("text", FileViewerRules.kind("config.yaml"))
        assertEquals("text", FileViewerRules.kind("app.log"))
        assertEquals("text", FileViewerRules.kind("Main.kt"))
        assertEquals("pdf", FileViewerRules.kind("doc.pdf"))
        assertEquals("xlsx", FileViewerRules.kind("book.xlsx"))
        assertEquals("pptx", FileViewerRules.kind("deck.pptx"))
        assertEquals("other", FileViewerRules.kind("archive.zip"))
        assertTrue(FileViewerRules.isImage("a.png"))
        assertFalse(FileViewerRules.isText("a.png"))
    }

    @Test
    fun binaryLineShowsNameSizeTypeDateAndPlainNotice() {
        val text = FileViewerRules.infoText("archive.zip", 2048, 0L)
        assertTrue(text.contains("Name: archive.zip"))
        assertTrue(text.contains("Size: 2.0 KB (2048 bytes)"))
        assertTrue(text.contains("Type: ZIP"))
        assertTrue(text.contains("Date: "))
        assertTrue(text.contains("Rook cannot show this file type yet."))
    }

    @Test
    fun partialNoticeIsPlainForLargeFiles() {
        val small = FileViewerRules.partialNotice(1024, 4096)
        assertNotNull(small)
        assertTrue(small!!.contains("only partly") || small.contains("not shown yet"))
        val maxed = FileViewerRules.partialNotice(FileViewerRules.MAX_LOADED_BYTES.toLong(), 1024L * 1024L)
        assertNotNull(maxed)
        assertTrue(maxed!!.contains("only partly shown"))
        assertNull(FileViewerRules.partialNotice(100, 100))
    }

    @Test
    fun savedAndErrorLinesNameFiles() {
        assertEquals("Saved receipt.jpg to Files.", FileViewerRules.savedLine(listOf("receipt.jpg"), false))
        val multi = FileViewerRules.savedLine(listOf("a.jpg", "b.pdf"), false)
        assertTrue(multi.contains("2 files"))
        assertTrue(multi.contains("a.jpg") && multi.contains("b.pdf"))
        val incog = FileViewerRules.savedLine(listOf("secret.jpg"), true)
        assertTrue(incog.contains("Incognito files"))
        assertTrue(incog.contains("deleted"))
        assertEquals("Could not save big.bin: it is too large (over 25 MB).", FileViewerRules.shareErrorLine("big.bin", "it is too large (over 25 MB)."))
        assertEquals("it is too large (over 25 MB).", FileViewerRules.sharedTooLarge(FileViewerRules.MAX_SHARED_BYTES + 1L))
        assertNull(FileViewerRules.sharedTooLarge(10L))
    }

    @Test
    fun sharedBytesKeepOwnDisplayNameAndFollowModeRules() {
        val root = Files.createTempDirectory("rook-share-test").toFile()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        var incognito = false
        val files = FileStore(docs, tmp) { incognito }

        val normal = files.saveSharedBytes("Holiday Photo (1).png", byteArrayOf(1, 2, 3))
        assertTrue(normal.ok)
        assertEquals("Holiday Photo (1).png", normal.file?.name)
        assertTrue(File(docs, "Holiday Photo (1).png").isFile)

        incognito = true
        val secret = files.saveSharedBytes("secret.pdf", byteArrayOf(4, 5, 6))
        assertTrue(secret.ok)
        assertTrue(File(tmp, "secret.pdf").isFile)
        assertFalse(File(docs, "secret.pdf").exists())
        files.wipeTemp()
        assertFalse(tmp.exists())

        val zero = files.saveSharedBytes("empty.txt", ByteArray(0))
        assertTrue(zero.ok)
        assertEquals(0L, zero.file?.length())
    }
}
