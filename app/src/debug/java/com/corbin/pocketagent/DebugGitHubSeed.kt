package com.corbin.pocketagent

import android.content.Context
import android.provider.Settings

/**
 * Debug builds only: seeds the app's normal GitHub token store from an adb setting
 * (`settings put global rook_debug_github_token ...`) so the real stored-token path can be
 * tested on an emulator without a browser sign-in. The token is never logged or put in a file
 * by this code. Release builds have a no-op version of this object in src/release.
 */
object DebugGitHubSeed {
    const val SETTING = "rook_debug_github_token"

    fun apply(context: Context, store: GitHubTokenStore) {
        val token = try {
            Settings.Global.getString(context.contentResolver, SETTING)
        } catch (e: Exception) {
            null
        }
        seed(token, store)
    }

    /** Uses the token only when the store has no saved token yet. */
    fun seed(token: String?, store: GitHubTokenStore) {
        val clean = token?.trim().orEmpty()
        if (clean.isEmpty()) return
        if (!store.token().isNullOrBlank()) return
        store.saveToken(clean)
        store.saveLogin("debug-test")
        store.saveScopes("repo")
    }
}
