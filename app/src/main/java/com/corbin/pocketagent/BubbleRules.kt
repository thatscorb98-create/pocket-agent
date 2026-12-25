package com.corbin.pocketagent

/** Actions in the long-press bubble menu (Grok-style popup on any reply bubble). */
enum class BubbleAction { COPY, SAVE_SKILL, RETRY, SHARE, DELETE }

/** Pure rules for the bubble menu and the automatic skill offer, so they can be unit tested. */
object BubbleRules {
    /** Every reply bubble has the long-press menu. Retry is offered on the bot's replies only. */
    fun actionsFor(item: UiItem): List<BubbleAction> = when (item) {
        is UiItem.User -> listOf(BubbleAction.COPY, BubbleAction.SAVE_SKILL, BubbleAction.SHARE, BubbleAction.DELETE)
        is UiItem.Agent -> listOf(BubbleAction.COPY, BubbleAction.SAVE_SKILL, BubbleAction.RETRY, BubbleAction.SHARE, BubbleAction.DELETE)
        else -> emptyList()
    }

    /** True when this bubble can open the long-press menu. */
    fun hasMenu(item: UiItem): Boolean = actionsFor(item).isNotEmpty()

    /** The automatic skill card shows only when the model marked this Normal-mode reply as a repeatable method. */
    fun shouldOfferSkill(item: UiItem, isNormal: Boolean): Boolean =
        isNormal && item is UiItem.Agent && item.offerSkill && !item.isError && item.text.isNotBlank()

    fun label(action: BubbleAction): String = when (action) {
        BubbleAction.COPY -> "Copy"
        BubbleAction.SAVE_SKILL -> "Save as skill"
        BubbleAction.RETRY -> "Retry"
        BubbleAction.SHARE -> "Share"
        BubbleAction.DELETE -> "Delete"
    }
}
