package com.hdrdualcontroller.app.ui.main

import java.time.Instant
import java.util.Locale

internal data class RecentGame(
    val name: String, val image: String, val ps5: Boolean, val date: String,
    val titleId: String = "", val locallyDetected: Boolean = false
) {
    val nameKey: String get() = name.trim().lowercase(Locale.ROOT) + if (ps5) ":ps5" else ":ps4"
    val key: String get() = titleId.ifBlank { nameKey }
}

internal object RecentHistoryPolicy {
    private fun stamp(game: RecentGame): Instant =
        runCatching { Instant.parse(game.date) }.getOrDefault(Instant.MIN)

    /** Prefer real PSN metadata when the same title was observed locally. */
    fun merge(remote: List<RecentGame>, local: List<RecentGame>): List<RecentGame> {
        val titles = linkedMapOf<String, RecentGame>()
        (remote + local).filter { it.name.isNotBlank() }.forEach { game ->
            val previous = titles[game.nameKey]
            if (previous == null) titles[game.nameKey] = game
            else {
                val newest = if (stamp(game) > stamp(previous)) game else previous
                val metadata = if (previous.locallyDetected && !game.locallyDetected) game else previous
                titles[game.nameKey] = metadata.copy(
                    image = metadata.image.ifBlank { game.image },
                    titleId = metadata.titleId.ifBlank { game.titleId },
                    date = newest.date, locallyDetected = newest.locallyDetected)
            }
        }
        return titles.values.sortedByDescending(::stamp).take(12)
    }

    /** A sign-in hint must not hide titles already observed on a registered console. */
    fun caption(signedIn: Boolean, remoteMessage: String?, gameCount: Int): String? {
        if(gameCount > 0 && !signedIn) return null
        return remoteMessage
    }

    /** History failed because the PSN session is gone; TV users need a direct re-sign-in action. */
    fun signInExpired(message: String?): Boolean {
        if(message.isNullOrBlank()) return false
        val text = message.lowercase()
        return text.contains("psn sign-in expired") || text.contains("auth expired")
    }

    fun permissionDenied(message: String?): Boolean {
        if(message.isNullOrBlank()) return false
        return message.lowercase().contains("permission denied")
    }

    /** Refresh without a usable refresh token must open sign-in instead of failing silently. */
    fun refreshNeedsSignIn(signedIn: Boolean, hasRefreshToken: Boolean, message: String?): Boolean {
        if(!signedIn || !hasRefreshToken) return true
        return signInExpired(message)
    }

    fun expiredBanner(signedIn: Boolean, hasRefreshToken: Boolean, message: String?): String? {
        if(!signedIn) return "Sign in to PSN to load account history"
        if(!hasRefreshToken || signInExpired(message))
            return "PSN sign-in expired. Re-sign in to refresh Recently Played."
        return null
    }
}
