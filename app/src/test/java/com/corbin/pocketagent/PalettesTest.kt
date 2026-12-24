package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PalettesTest {
    @Test
    fun normalModeIsDarkBlueWithBlueAccentAndLayeredSurfaces() {
        val p = Palettes.forMode(Mode.NORMAL)
        assertEquals(Palettes.NORMAL, p)
        assertEquals(0xFF05070C.toInt(), p.background) // deep black-blue
        assertEquals(0xFF0A84FF.toInt(), p.accentFill) // blue accent
        assertFalse(p.showIncognitoBadge)
        assertFalse(p.pillText.contains("Abliterated"))
        // Assistant surface is a dark lifted layer, not a flat white block.
        val card = p.cardFill
        assertTrue("assistant surface stays dark", (card shr 16 and 0xFF) < 0x40)
        // Hairline border is subtle: clearly different from the surface fill.
        assertTrue(p.cardStroke != p.cardFill)
        // Blue is the strongest channel and red is the weakest: it is blue-black, not red.
        val bg = p.background
        val red = (bg shr 16) and 0xFF
        val green = (bg shr 8) and 0xFF
        val blue = bg and 0xFF
        assertTrue(blue > red && blue > green)
    }

    @Test
    fun abliteratedModeIsDarkRedWithIncognitoBadgeAndNoPink() {
        val p = Palettes.forMode(Mode.ABLITERATED)
        assertEquals(Palettes.ABLITERATED, p)
        assertEquals("Abliterated", p.pillText)
        assertTrue(p.showIncognitoBadge)
        assertEquals(0xFF0B0708.toInt(), p.background) // near-black with a red hint
        assertNotNull(p.glow)
        // Cards and outlines are red-dominant but dark (no pink, no pastel).
        for (c in listOf(p.cardFill, p.cardStroke, p.userFill, p.accentFill, p.glow!!)) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            assertTrue("red must lead", r > g && r > b)
            assertTrue("must stay dark, not pastel", r <= 0xE0)
            assertTrue("green must not be high (no pink)", g < 0x60)
        }
    }
}
