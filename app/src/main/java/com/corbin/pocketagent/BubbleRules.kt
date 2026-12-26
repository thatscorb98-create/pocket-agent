package com.corbin.pocketagent

/** Actions in the long-press bubble menu (Grok-style popup on any reply bubble). */
enum class BubbleAction { COPY, SAVE_SKILL, SAVE_RESULT, RETRY, SHARE, DELETE }

/** What the user asked in a turn, plus the tool steps Rook took and the final reply. */
data class TurnSkill(val job: String, val reply: String, val stepStates: List<Pair<String, StepState>>)

/** Values prefilled into the short Save as skill sheet. Both fields stay editable. */
data class SkillDraft(
    val job: String,
    val reply: String,
    val turnSteps: List<String>,
    val name: String,
    val steps: String
)

/** Pure rules for the bubble menu and the automatic skill offer, so they can be unit tested. */
object BubbleRules {
    /**
     * Finished replies get Save as skill, Share, Copy and Delete in Normal mode.
     * Abliterated mode never offers Save as skill or Share; failed replies never save a skill or share.
     * User bubbles keep Copy, Share and Delete. Other cards have no long-press menu.
     */
    fun actionsFor(item: UiItem, isNormal: Boolean = true): List<BubbleAction> = when (item) {
        is UiItem.User -> listOf(BubbleAction.COPY, BubbleAction.SHARE, BubbleAction.DELETE)
        is UiItem.Agent -> {
            if (item.isError || item.text.isBlank()) listOf(BubbleAction.COPY, BubbleAction.DELETE)
            else if (isNormal) listOf(BubbleAction.SAVE_SKILL, BubbleAction.SAVE_RESULT, BubbleAction.SHARE, BubbleAction.COPY, BubbleAction.DELETE)
            else listOf(BubbleAction.COPY, BubbleAction.DELETE)
        }
        else -> emptyList()
    }

    /** True when this bubble can open the long-press menu. */
    fun hasMenu(item: UiItem, isNormal: Boolean = true): Boolean = actionsFor(item, isNormal).isNotEmpty()

    /** Abliterated mode never saves or offers a skill. */
    fun canSaveSkill(isNormal: Boolean): Boolean = isNormal

    /** The model's skill signal only counts on a Normal-mode finished reply. */
    fun shouldOfferSkill(item: UiItem, isNormal: Boolean): Boolean =
        isNormal && item is UiItem.Agent && item.offerSkill && !item.isError && item.text.isNotBlank()

    /** Tool steps between the user ask and this agent reply, in order. */
    fun stepsForTurn(items: List<UiItem>, position: Int): List<Pair<String, StepState>> {
        val out = mutableListOf<Pair<String, StepState>>()
        var i = position - 1
        while (i >= 0) {
            when (val cur = items[i]) {
                is UiItem.Step -> if (cur.label.isNotBlank()) out.add(0, cur.label to cur.state)
                is UiItem.User -> break
                is UiItem.Agent -> break
                else -> {}
            }
            i--
        }
        return out
    }

    /** The user ask, tool steps and final reply for the bubble at [position]. */
    fun turnAt(items: List<UiItem>, position: Int): TurnSkill? {
        val item = items.getOrNull(position) as? UiItem.Agent ?: return null
        if (item.isError || item.text.isBlank()) return null
        var job = ""
        var i = position - 1
        while (i >= 0) {
            val cur = items[i]
            if (cur is UiItem.User) { job = cur.text; break }
            if (cur is UiItem.Agent) break
            i--
        }
        return TurnSkill(job, item.text, stepsForTurn(items, position))
    }

    /** A reply that lists at least three ordered steps is a repeatable method, not a chat reply. */
    fun looksLikeMethod(reply: String): Boolean {
        val ordered = Regex("^\\s*(\\d+[.)]|[-*•])\\s+\\S")
        return reply.lines().count { ordered.containsMatchIn(it) } >= 3
    }

    /**
     * Rook offers to save a skill only when the turn worked and was a repeatable method:
     * Normal mode, finished non-error reply, no failed step, the model marked it, and either
     * at least two completed tool steps or an ordered method in the reply. At most one offer per turn.
     */
    fun shouldOfferSkill(items: List<UiItem>, position: Int, isNormal: Boolean): Boolean {
        val item = items.getOrNull(position) as? UiItem.Agent ?: return false
        if (!shouldOfferSkill(item, isNormal)) return false
        val steps = stepsForTurn(items, position)
        if (steps.any { it.second == StepState.FAILED }) return false
        val worked = steps.size >= 2 && steps.all { it.second == StepState.DONE }
        if (!worked && !looksLikeMethod(item.text)) return false
        // At most one offer per turn: no earlier Agent in the same turn may carry an offer.
        var i = position - 1
        while (i >= 0) {
            val cur = items[i]
            if (cur is UiItem.User) break
            if (cur is UiItem.Agent && cur.offerSkill) return false
            i--
        }
        return true
    }

    /** Builds the prefilled name and steps for the bubble at [position], or null when it cannot be saved. */
    fun skillDraft(items: List<UiItem>, position: Int): SkillDraft? {
        val turn = turnAt(items, position) ?: return null
        val stepLabels = turn.stepStates.map { it.first }
        val (name, steps) = SkillRules.prefill(turn.job, stepLabels, turn.reply)
        return SkillDraft(turn.job, turn.reply, stepLabels, name, steps)
    }

    fun label(action: BubbleAction): String = when (action) {
        BubbleAction.COPY -> "Copy"
        BubbleAction.SAVE_SKILL -> "Save as skill"
        BubbleAction.SAVE_RESULT -> "Save result"
        BubbleAction.RETRY -> "Retry"
        BubbleAction.SHARE -> "Share"
        BubbleAction.DELETE -> "Delete"
    }
}
