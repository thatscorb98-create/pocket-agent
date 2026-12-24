package com.corbin.pocketagent

/**
 * Colour set for one mode. Pure data so it can be unit tested without Android.
 * Normal mode: dark iMessage feel (black-blue background, soft blue sent bubbles, white cards).
 * Abliterated mode: charcoal background, dark red cards with thin red outlines, red glow.
 */
data class Palette(
    val background: Int,
    val cardFill: Int,
    val cardStroke: Int,
    val textOnCard: Int,
    val userFill: Int,
    val userStroke: Int,
    val textOnUser: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val divider: Int,
    val accentFill: Int,
    val accentText: Int,
    val buttonFill: Int,
    val buttonText: Int,
    val buttonDisabled: Int,
    val stepFill: Int,
    val stepStroke: Int,
    val stepText: Int,
    val inputFill: Int,
    val inputStroke: Int,
    val inputText: Int,
    val inputHint: Int,
    val errorText: Int,
    val glow: Int?,
    val pillText: String,
    val showIncognitoBadge: Boolean
)

object Palettes {
    val NORMAL = Palette(
        background = 0xFF070C16.toInt(),
        cardFill = 0xFFFFFFFF.toInt(),
        cardStroke = 0xFF8C9FBC.toInt(),
        textOnCard = 0xFF0B1424.toInt(),
        userFill = 0xFF3E77D8.toInt(),
        userStroke = 0xFF5B90EA.toInt(),
        textOnUser = 0xFFFFFFFF.toInt(),
        textPrimary = 0xFFFFFFFF.toInt(),
        textSecondary = 0xFF9FB3D1.toInt(),
        divider = 0xFF22304A.toInt(),
        accentFill = 0xFF2F7BFF.toInt(),
        accentText = 0xFFFFFFFF.toInt(),
        buttonFill = 0xFF2F7BFF.toInt(),
        buttonText = 0xFFFFFFFF.toInt(),
        buttonDisabled = 0xFF2A3B5C.toInt(),
        stepFill = 0xFF101A2E.toInt(),
        stepStroke = 0xFF33486B.toInt(),
        stepText = 0xFFB9C9E2.toInt(),
        inputFill = 0xFF101A2E.toInt(),
        inputStroke = 0xFF33486B.toInt(),
        inputText = 0xFFFFFFFF.toInt(),
        inputHint = 0xFF7E93B3.toInt(),
        errorText = 0xFFFF6B6B.toInt(),
        glow = 0xFF2F7BFF.toInt(),
        pillText = "\u25CF Online",
        showIncognitoBadge = false
    )

    val ABLITERATED = Palette(
        background = 0xFF101012.toInt(),
        cardFill = 0xFF2A1216.toInt(),
        cardStroke = 0xFFB3262E.toInt(),
        textOnCard = 0xFFFBEDEE.toInt(),
        userFill = 0xFF4A151B.toInt(),
        userStroke = 0xFFC22B33.toInt(),
        textOnUser = 0xFFFBEDEE.toInt(),
        textPrimary = 0xFFF5EDEE.toInt(),
        textSecondary = 0xFFC9A7AA.toInt(),
        divider = 0xFF3A1D21.toInt(),
        accentFill = 0xFF9E1C24.toInt(),
        accentText = 0xFFFFE9EA.toInt(),
        buttonFill = 0xFFA8232B.toInt(),
        buttonText = 0xFFFFF1F1.toInt(),
        buttonDisabled = 0xFF4A2326.toInt(),
        stepFill = 0xFF211214.toInt(),
        stepStroke = 0xFF8E2329.toInt(),
        stepText = 0xFFE5B9BC.toInt(),
        inputFill = 0xFF1A1214.toInt(),
        inputStroke = 0xFF7E2228.toInt(),
        inputText = 0xFFF7ECEC.toInt(),
        inputHint = 0xFFB08E91.toInt(),
        errorText = 0xFFFF8A80.toInt(),
        glow = 0xFFE03131.toInt(),
        pillText = "Abliterated",
        showIncognitoBadge = true
    )

    fun forMode(mode: Mode): Palette = if (mode == Mode.ABLITERATED) ABLITERATED else NORMAL
}
