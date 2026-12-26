package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesV131Test {

    // ---------- Skill offer: only when the model signals a genuine method ----------

    @Test
    fun plainAnswerShowsNoSkillOffer() {
        val parsed = Agent.parseReply("The capital of France is Paris.")
        assertTrue(parsed is ParsedReply.Final)
        val f = parsed as ParsedReply.Final
        assertEquals("The capital of France is Paris.", f.text)
        assertFalse(f.offerSkill)
        val item = UiItem.Agent(f.text, offerSkill = f.offerSkill)
        assertFalse(BubbleRules.shouldOfferSkill(item, isNormal = true))
    }

    @Test
    fun finalObjectWithoutFlagShowsNoSkillOffer() {
        val f = Agent.parseReply("""{"final":"Four."}""") as ParsedReply.Final
        assertEquals("Four.", f.text)
        assertFalse(f.offerSkill)
        assertFalse(BubbleRules.shouldOfferSkill(UiItem.Agent(f.text, offerSkill = f.offerSkill), true))
        val no = Agent.parseReply("Done.\nOFFER_SKILL: no") as ParsedReply.Final
        assertEquals("Done.", no.text)
        assertFalse(no.offerSkill)
    }

    @Test
    fun genuineMethodShowsOneSkillOfferAndHidesTheMarker() {
        val raw = "1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.\n4. Tap Storage and clear cache.\nOFFER_SKILL: yes"
        val f = Agent.parseReply(raw) as ParsedReply.Final
        assertEquals("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.\n4. Tap Storage and clear cache.", f.text)
        assertTrue(f.offerSkill)
        assertFalse(f.text.contains("OFFER_SKILL"))
        val item = UiItem.Agent(f.text, offerSkill = f.offerSkill)
        assertTrue(BubbleRules.shouldOfferSkill(item, isNormal = true))
        // Abliterated never offers to save a skill.
        assertFalse(BubbleRules.shouldOfferSkill(item, isNormal = false))
    }

    @Test
    fun structuredFinalCanCarryTheSkillFlag() {
        val f = Agent.parseReply("""{"final":"1. A\n2. B\n3. C","skill":true}""") as ParsedReply.Final
        assertEquals("1. A\n2. B\n3. C", f.text)
        assertTrue(f.offerSkill)
        val g = Agent.parseReply("""{"final":"Plain answer.","skill":false}""") as ParsedReply.Final
        assertFalse(g.offerSkill)
    }

    @Test
    fun errorAgentCardsNeverOfferASkill() {
        assertFalse(BubbleRules.shouldOfferSkill(UiItem.Agent("Model call failed", isError = true, offerSkill = true), true))
        assertFalse(BubbleRules.shouldOfferSkill(UiItem.Agent("   ", offerSkill = true), true))
    }

    @Test
    fun promptTellsTheModelWhenToOfferASkill() {
        assertTrue(AgentPrompt.SYSTEM.contains("OFFER_SKILL: yes"))
        assertTrue(AgentPrompt.SYSTEM.contains("do not add that line"))
    }

    // ---------- Long-press bubble menu ----------

    @Test
    fun everyBubbleHasTheLongPressMenu() {
        val mine = UiItem.User("Hi Rook")
        val bot = UiItem.Agent("Hello Corbin")
        val error = UiItem.Agent("Model call failed", isError = true)
        val mineActions = BubbleRules.actionsFor(mine)
        val botActions = BubbleRules.actionsFor(bot)
        assertTrue(BubbleRules.hasMenu(mine))
        assertTrue(BubbleRules.hasMenu(bot))
        assertTrue(BubbleRules.hasMenu(error))
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.SHARE, BubbleAction.DELETE), mineActions)
        assertEquals(listOf(BubbleAction.SAVE_SKILL, BubbleAction.SAVE_RESULT, BubbleAction.SHARE, BubbleAction.COPY, BubbleAction.DELETE), botActions)
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.DELETE), BubbleRules.actionsFor(error))
        assertEquals(listOf(BubbleAction.COPY, BubbleAction.DELETE), BubbleRules.actionsFor(bot, isNormal = false))
        assertFalse(mineActions.contains(BubbleAction.SAVE_SKILL))
        assertTrue(BubbleRules.hasMenu(UiItem.Agent("Early reply", offerSkill = false)))
    }

    @Test
    fun nonBubbleItemsHaveNoMenu() {
        assertFalse(BubbleRules.hasMenu(UiItem.Step("open_url", StepState.DONE)))
        assertFalse(BubbleRules.hasMenu(UiItem.FileOffer("a.txt")))
        assertFalse(BubbleRules.hasMenu(UiItem.Typing))
        assertFalse(BubbleRules.hasMenu(UiItem.Welcome("hi")))
    }

    @Test
    fun menuLabelsArePlainWords() {
        assertEquals("Copy", BubbleRules.label(BubbleAction.COPY))
        assertEquals("Save as skill", BubbleRules.label(BubbleAction.SAVE_SKILL))
        assertEquals("Save result", BubbleRules.label(BubbleAction.SAVE_RESULT))
        assertEquals("Retry", BubbleRules.label(BubbleAction.RETRY))
        assertEquals("Share", BubbleRules.label(BubbleAction.SHARE))
        assertEquals("Delete", BubbleRules.label(BubbleAction.DELETE))
    }

    @Test
    fun skillFormStillPrefillsFromTheReply() {
        val pre = SkillRules.prefill("1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.")
        assertEquals("1. Open Settings.", pre.first)
        assertTrue(pre.third.contains("Tap Rook."))
    }

    // ---------- Image requests: generate and edit ----------

    @Test
    fun receiptRequestIsAnImageRequest() {
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("generate a receipt"))
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("Can you make a receipt for a coffee shop?"))
        val prompt = ImageRequests.generatePrompt("generate a receipt")
        assertTrue(prompt.lowercase().contains("receipt"))
        assertEquals("receipt", ImageRequests.fileNameFor("generate a receipt", editing = false))
    }

    @Test
    fun screenshotAndDrawRequestsAreImageRequests() {
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("dark mode YouTube screenshot"))
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("Draw a picture of a rook on a dark blue board"))
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("make me a logo for my chess club"))
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("create a poster for a chess night"))
        assertTrue(ImageRequests.generatePrompt("dark mode YouTube screenshot").lowercase().contains("youtube"))
        assertTrue(ImageRequests.generatePrompt("dark mode YouTube screenshot").lowercase().contains("dark"))
    }

    @Test
    fun editRequestsAreDetectedWithAPicture() {
        // Picked or attached picture.
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("make this photo look like a phone screenshot", hasImage = true))
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("edit this image and make it brighter", hasImage = true))
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("turn this into a dark mode app screenshot", hasImage = true))
        // Picture from the Library or files folder named in the text.
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("make photo.jpg look like a phone screenshot", knownFiles = listOf("photo.jpg")))
        assertEquals("photo.jpg", ImageRequests.sourceFileIn("make photo.jpg look like a phone screenshot", listOf("photo.jpg", "notes.txt")))
        // No picture anywhere: it becomes a generate request for a new picture.
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("make this photo look like a phone screenshot", hasImage = false))
    }

    @Test
    fun plainRequestsAreNotImageRequests() {
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify("make a one-page PDF about chess openings"))
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify("What is two plus two?"))
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify("Extract the table from book.xlsx"))
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify("Open example.com and tell me its title"))
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify("read this screenshot and tell me what it says", hasImage = true))
        assertEquals(ImageRequests.Kind.NONE, ImageRequests.classify(""))
    }

    @Test
    fun editPromptAskKeepsTheInstruction() {
        val ask = ImageRequests.editAsk("make this photo look like a phone screenshot")
        assertTrue(ask.contains("make this photo look like a phone screenshot"))
        assertTrue(ImageRequests.EDIT_SYSTEM.contains("text-to-image prompt"))
        assertEquals("edited-image", ImageRequests.fileNameFor("make this photo look like a phone screenshot", editing = true))
    }
}
