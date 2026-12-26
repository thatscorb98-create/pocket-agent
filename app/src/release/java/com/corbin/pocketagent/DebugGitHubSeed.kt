package com.corbin.pocketagent

import android.content.Context

/** Release builds have no debug token path. */
object DebugGitHubSeed {
    fun apply(context: Context, store: GitHubTokenStore) {
        // Intentionally empty in release.
    }
}
