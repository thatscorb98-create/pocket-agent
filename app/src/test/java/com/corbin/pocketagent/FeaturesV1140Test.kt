package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesV1140Test {

    // ---------- Long-press menu on a finished reply ----------

    @Test
    fun finishedReplyMenuHasSaveCopyDeleteInThatOrder() {
        val reply = UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.")
        assertEquals(
            listOf(BubbleAction.SAVE_SKILL, BubbleAction.SAVE_RESULT, BubbleAction.SHARE, BubbleAction.COPY, BubbleAction.DELETE),
            BubbleRules.actionsFor(reply, isNormal = true)
        )
        assertEquals("Save as skill", BubbleRules.label(BubbleAction.SAVE_SKILL))
        assertEquals("Save result", BubbleRules.label(BubbleAction.SAVE_RESULT))
        assertEquals("Copy", BubbleRules.label(BubbleAction.COPY))
        assertEquals("Delete", BubbleRules.label(BubbleAction.DELETE))
    }

    @Test
    fun failedReplyNeverOffersSaveAsSkillInMenu() {
        val failed = UiItem.Agent("Model call failed: timeout", isError = true, offerSkill = true)
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.DELETE), BubbleRules.actionsFor(failed, true))
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.DELETE), BubbleRules.actionsFor(UiItem.Agent("   "), true))
    }

    @Test
    fun abliteratedMenuHasNoSaveAsSkill() {
        val reply = UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.", offerSkill = true)
        val actions = BubbleRules.actionsFor(reply, isNormal = false)
        assertFalse(actions.contains(BubbleAction.SAVE_SKILL))
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.DELETE), actions)
        assertFalse(BubbleRules.canSaveSkill(false))
        assertTrue(BubbleRules.canSaveSkill(true))
    }

    // ---------- Prefilled sheet: name from job, steps from the turn ----------

    @Test
    fun draftNameComesFromTheJobAndStepsComeFromTheTurnToolSteps() {
        val items = mutableListOf<UiItem>(
            UiItem.User("Clear Rook's cache"),
            UiItem.Step("open_app {\"name\":\"Settings\"}", StepState.DONE),
            UiItem.Step("tap_text {\"text\":\"Storage\"}", StepState.DONE),
            UiItem.Agent("Cache cleared.")
        )
        val draft = BubbleRules.skillDraft(items, 3)
        assertNotNull(draft)
        assertEquals("Clear Rook's cache", draft!!.name)
        assertEquals("1. open_app {\"name\":\"Settings\"}\n2. tap_text {\"text\":\"Storage\"}", draft.steps)
    }

    @Test
    fun draftStepsFallBackToTheReplyWhenThereWereNoToolSteps() {
        val reply = "1. Open Settings.\n2. Tap Apps.\n3. Tap Rook."
        val items = mutableListOf<UiItem>(UiItem.User("How do I clear Rook's cache?"), UiItem.Agent(reply))
        val draft = BubbleRules.skillDraft(items, 1)!!
        assertEquals("How do I clear Rook's cache?", draft.name)
        assertEquals(reply, draft.steps)
    }

    @Test
    fun draftIsNullForAnErrorReply() {
        val items = mutableListOf<UiItem>(UiItem.User("Do a job"), UiItem.Agent("Model call failed", isError = true))
        assertEquals(null, BubbleRules.skillDraft(items, 1))
    }

    // ---------- Offer rule ----------

    @Test
    fun offerShowsOnceOnAWorkedMethod() {
        val items = mutableListOf<UiItem>(
            UiItem.User("Clear Rook's cache"),
            UiItem.Step("open_app {\"name\":\"Settings\"}", StepState.DONE),
            UiItem.Step("tap_text {\"text\":\"Storage\"}", StepState.DONE),
            UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.\n4. Clear cache.", offerSkill = true)
        )
        assertTrue(BubbleRules.shouldOfferSkill(items, 3, isNormal = true))
        // Abliterated never offers.
        assertFalse(BubbleRules.shouldOfferSkill(items, 3, isNormal = false))
    }

    @Test
    fun noOfferOnAPlainChatOrQuestionEvenIfTheModelSignalsIt() {
        val chat = mutableListOf<UiItem>(
            UiItem.User("What is the capital of France?"),
            UiItem.Agent("The capital of France is Paris.", offerSkill = true)
        )
        assertFalse(BubbleRules.shouldOfferSkill(chat, 1, isNormal = true))
        val short = mutableListOf<UiItem>(
            UiItem.User("Open example.com"),
            UiItem.Step("open_url {\"url\":\"https://example.com\"}", StepState.DONE),
            UiItem.Agent("Done: Example Domain.", offerSkill = true)
        )
        // A single completed tool step without an ordered method is not a repeatable method.
        assertFalse(BubbleRules.looksLikeMethod("Done: Example Domain."))
        assertFalse(BubbleRules.shouldOfferSkill(short, 2, isNormal = true))
    }

    @Test
    fun noOfferOnAFailedTurn() {
        val failedStep = mutableListOf<UiItem>(
            UiItem.User("Clear Rook's cache"),
            UiItem.Step("open_app {\"name\":\"Settings\"}", StepState.FAILED),
            UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.", offerSkill = true)
        )
        assertFalse(BubbleRules.shouldOfferSkill(failedStep, 2, isNormal = true))
        val error = mutableListOf<UiItem>(
            UiItem.User("Clear Rook's cache"),
            UiItem.Agent("Model call failed", isError = true, offerSkill = true)
        )
        assertFalse(BubbleRules.shouldOfferSkill(error, 1, isNormal = true))
    }

    @Test
    fun atMostOneOfferPerTurn() {
        val items = mutableListOf<UiItem>(
            UiItem.User("Give me the steps"),
            UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.", offerSkill = true),
            UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.", offerSkill = true)
        )
        assertTrue(BubbleRules.shouldOfferSkill(items, 1, isNormal = true))
        assertFalse(BubbleRules.shouldOfferSkill(items, 2, isNormal = true))
    }

    @Test
    fun noOfferForAnUnaskedMethodWithoutTheModelSignal() {
        val items = mutableListOf<UiItem>(
            UiItem.User("Give me the steps"),
            UiItem.Agent("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.", offerSkill = false)
        )
        assertFalse(BubbleRules.shouldOfferSkill(items, 1, isNormal = true))
    }
}
