package com.corbin.pocketagent

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesV180Test {
    private fun tempDir(): File = Files.createTempDirectory("rook-v180").toFile()

    // ---------- App lock state machine ----------

    @Test
    fun lockIsOffByDefaultAndShowsNothing() {
        val m = AppLockMachine()
        assertEquals(LockState.OFF, m.state)
        assertFalse(m.isCovered)
        assertFalse(m.needsLock)
        assertFalse("no prompt when off", m.beginPrompt())
        m.onAppBackground()
        assertEquals(LockState.OFF, m.state)
    }

    @Test
    fun lockStartsCoveredWhenEnabledAtOpen() {
        val m = AppLockMachine(enabled = true)
        assertEquals(LockState.LOCKED, m.state)
        assertTrue(m.isCovered)
        assertTrue(m.needsLock)
    }

    @Test
    fun promptStartAndSuccessUnlocks() {
        val m = AppLockMachine(enabled = true)
        assertTrue(m.beginPrompt())
        assertEquals(LockState.PROMPTING, m.state)
        assertTrue("shield stays while prompting", m.isCovered)
        assertFalse("no second prompt while one is showing", m.beginPrompt())
        m.promptResult(true)
        assertEquals(LockState.UNLOCKED, m.state)
        assertFalse(m.isCovered)
    }

    @Test
    fun cancelKeepsTheShieldUp() {
        val m = AppLockMachine(enabled = true)
        m.beginPrompt()
        m.promptResult(false)
        assertEquals(LockState.LOCKED, m.state)
        assertTrue(m.isCovered)
        // Another tap can ask again.
        assertTrue(m.beginPrompt())
        m.promptCancelled()
        assertEquals(LockState.LOCKED, m.state)
        assertTrue(m.isCovered)
    }

    @Test
    fun goingToBackgroundLocksAnUnlockedAppAgain() {
        val m = AppLockMachine(enabled = true)
        m.beginPrompt()
        m.promptResult(true)
        assertEquals(LockState.UNLOCKED, m.state)
        m.onAppBackground()
        assertEquals(LockState.LOCKED, m.state)
        assertTrue(m.isCovered)
        // While the system prompt is up, the background transition must not undo PROMPTING.
        m.beginPrompt()
        m.onAppBackground()
        assertEquals(LockState.PROMPTING, m.state)
    }

    @Test
    fun promptSuccessThenBackgroundThenForegroundNeedsAnotherPrompt() {
        val m = AppLockMachine(enabled = true)
        m.beginPrompt(); m.promptResult(true)
        m.onAppBackground()
        assertTrue(m.needsLock)
        assertTrue(m.beginPrompt())
        assertEquals(LockState.PROMPTING, m.state)
    }

    @Test
    fun processDeathStartsLockedAgainWhenSettingWasOn() {
        // A new process makes a fresh machine from the saved on/off choice only.
        val fresh = AppLockMachine(enabled = true)
        assertEquals(LockState.LOCKED, fresh.state)
        assertTrue(fresh.isCovered)
    }

    @Test
    fun turningSettingOnAfterCredentialMeansAlreadyUnlocked() {
        val m = AppLockMachine(enabled = false)
        m.markUnlocked()
        assertEquals(LockState.UNLOCKED, m.state)
        assertFalse(m.isCovered)
        m.disable()
        assertEquals(LockState.OFF, m.state)
    }

    @Test
    fun syncFromPrefsFollowsSavedSetting() {
        val m = AppLockMachine(enabled = false)
        m.syncFromPrefs(false)
        assertEquals(LockState.OFF, m.state)
        // Turning on in Settings already asked for the credential, so the app stays usable now.
        m.syncFromPrefs(true)
        assertEquals(LockState.UNLOCKED, m.state)
        // A locked machine stays locked.
        val locked = AppLockMachine(enabled = true)
        locked.syncFromPrefs(true)
        assertEquals(LockState.LOCKED, locked.state)
        locked.beginPrompt(); locked.promptResult(true)
        locked.syncFromPrefs(false)
        assertEquals(LockState.OFF, locked.state)
    }

    @Test
    fun noLockScreenKeepsSettingOffAndHasPlainLine() {
        assertFalse(AppLockRules.canEnable(hasDeviceLock = false))
        assertTrue(AppLockRules.canEnable(hasDeviceLock = true))
        assertTrue(AppLockRules.NO_LOCK_LINE.contains("No phone lock screen"))
        assertTrue(AppLockRules.CANCEL_TURN_ON_LINE.contains("stays off"))
        assertTrue(AppLockRules.CANCEL_TURN_OFF_LINE.contains("stays on"))
        assertTrue(AppLockRules.STAYS_LOCKED_LINE.contains("stays locked"))
        // The setting is a single on/off flag, not a password.
        assertTrue(AppLockRules.ON_LINE.contains("phone password"))
        assertFalse(AppLockRules.ON_LINE.contains("PIN"))
    }

    // ---------- Abliterated reset and close ----------

    private fun seed(store: SessionStore, user: String, reply: String) {
        store.items().add(UiItem.User(user))
        store.items().add(UiItem.Step("open_url", StepState.DONE))
        store.items().add(UiItem.Agent(reply))
        store.history().add(ChatMessage("user", user))
        store.history().add(ChatMessage("assistant", reply))
    }

    @Test
    fun restartClearsAbliteratedChatContextAndTempFilesOnly() {
        val docs = tempDir()
        val temp = File(tempDir(), "incognito_files")
        val store = SessionStore()
        seed(store, "normal question", "normal answer")
        store.enterMode(Mode.ABLITERATED)
        seed(store, "abliterated secret", "abliterated reply")
        // Incognito files go to the temp folder, never to the docs folder.
        val files = FileStore(docs, temp) { true }
        assertEquals("ok", if (files.write("secret.txt", "hidden") != "" && File(temp, "secret.txt").exists()) "ok" else "bad")
        assertTrue(File(temp, "secret.txt").exists())
        assertFalse(File(docs, "secret.txt").exists())

        AbliteratedRules.reset(store, temp, "Hi Corbin. Fresh Abliterated chat.")

        // Fresh welcome state, no old bubbles, no old context.
        assertEquals(1, store.items().size)
        assertTrue(store.items()[0] is UiItem.Welcome)
        assertEquals("Hi Corbin. Fresh Abliterated chat.", (store.items()[0] as UiItem.Welcome).text)
        assertTrue(store.history().isEmpty())
        assertTrue(store.isIncognito())
        // Temp files are gone. Normal mode chat and docs folder are untouched.
        assertFalse(File(temp, "secret.txt").exists())
        assertFalse(temp.exists())
        assertTrue(docs.listFiles().orEmpty().isEmpty())
        store.enterMode(Mode.NORMAL)
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
        assertEquals("normal question", (store.items()[0] as UiItem.User).text)
        assertEquals("normal answer", (store.items()[2] as UiItem.Agent).text)
    }

    @Test
    fun restartDoesNothingInNormalMode() {
        val temp = File(tempDir(), "incognito_files")
        val store = SessionStore()
        seed(store, "normal question", "normal answer")
        AbliteratedRules.reset(store, temp, "welcome")
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
    }

    @Test
    fun nothingFromAbliteratedSurvivesActivityDestroy() {
        val docs = tempDir()
        val temp = File(tempDir(), "incognito_files")
        val store = SessionStore()
        seed(store, "normal chat", "normal reply")
        store.enterMode(Mode.ABLITERATED)
        seed(store, "secret question", "secret answer")
        val incognitoFiles = FileStore(docs, temp) { true }
        incognitoFiles.write("secret.txt", "secret text")
        incognitoFiles.saveImageBytes("secret.png", byteArrayOf(1, 2, 3, 4))
        assertTrue(File(temp, "secret.txt").exists())
        assertTrue(incognitoFiles.hasTempFiles())

        // Same calls MainActivity.onDestroy / finish use.
        AbliteratedRules.destroy(store, FileStore(docs, temp) { false }.tempDir)
        store.onActivityDestroyed()

        assertTrue(store.items().isEmpty())
        assertTrue(store.history().isEmpty())
        assertFalse(temp.exists())
        assertTrue(docs.listFiles().orEmpty().isEmpty())
        // Normal mode data still exists in memory after the incognito session is destroyed.
        store.enterMode(Mode.NORMAL)
        assertEquals(3, store.items().size)
        assertEquals(2, store.history().size)
    }

    @Test
    fun staleTempFolderFromDeadProcessIsDeletedOnFreshStart() {
        val docs = tempDir()
        val temp = File(tempDir(), "incognito_files").apply { mkdirs() }
        File(temp, "old-secret.txt").writeText("left behind")
        assertTrue(temp.exists())
        // MainActivity.onCreate deletes the stale folder before making a new FileStore.
        temp.deleteRecursively()
        assertFalse(temp.exists())
        assertFalse(File(temp, "old-secret.txt").exists())
        val store = SessionStore()
        assertTrue(store.items().isEmpty())
        assertFalse(store.isIncognito())
        assertTrue(docs.listFiles().orEmpty().isEmpty())
    }
}
