package com.hdrdualcontroller.app.ui.main

import java.time.Duration
import java.time.Instant
import java.util.Locale

internal data class RecentGame(
    val name: String, val image: String, val ps5: Boolean, val date: String,
    val titleId: String = "", val locallyDetected: Boolean = false,
    val lastConsole: String = ""
) {
    val nameKey: String get() = name.trim().lowercase(Locale.ROOT) + if (ps5) ":ps5" else ":ps4"
    val normalizedId: String get() = titleId.trim().uppercase(Locale.ROOT)
    val key: String get() = normalizedId.ifBlank { nameKey }
}

internal object RecentHistoryPolicy {
    private fun stamp(game: RecentGame): Instant =
        runCatching { Instant.parse(game.date) }.getOrDefault(Instant.MIN)

    /** Prefer real PSN metadata when the same title was observed locally. */
    fun merge(remote: List<RecentGame>, local: List<RecentGame>): List<RecentGame> {
        val all = (remote + local).filter { it.name.isNotBlank() }
        // A discovery title ID is authoritative. Use name/platform only when no ID was
        // advertised, and only if that name identifies at most one known edition.
        val idsByName = all.filter { it.normalizedId.isNotBlank() }
            .groupBy { it.nameKey }.mapValues { (_, games) -> games.map { it.normalizedId }.distinct() }
        val titles = linkedMapOf<String, RecentGame>()
        all.forEach { game ->
            val key = game.normalizedId.ifBlank {
                idsByName[game.nameKey]?.singleOrNull() ?: game.nameKey
            }
            val previous = titles[key]
            if (previous == null) titles[key] = game
            else {
                val newest = if (stamp(game) > stamp(previous)) game else previous
                val metadata = if (previous.locallyDetected && !game.locallyDetected) game else previous
                titles[key] = metadata.copy(
                    image = metadata.image.ifBlank { previous.image }.ifBlank { game.image },
                    titleId = metadata.titleId.ifBlank { previous.titleId }.ifBlank { game.titleId },
                    date = newest.date, locallyDetected = newest.locallyDetected,
                    lastConsole = newest.lastConsole.ifBlank { previous.lastConsole }.ifBlank { game.lastConsole })
            }
        }
        return titles.values.sortedByDescending(::stamp).take(12)
    }

    /**
     * One Home tile per exact title name, including PS4/PS5 editions. Underlying
     * history remains keyed by verified IDs; a display tile is not a title-ID claim.
     * A recorded PS4 variant enables PS4-compatible routes.
     */
    fun displayGames(games: List<RecentGame>): List<RecentGame> =
        collapseConsecutiveDuplicates(
            games.groupBy { it.name.trim().lowercase(Locale.ROOT) }.values.map { editions ->
                val newest = editions.maxByOrNull(::stamp)!!
                newest.copy(ps5 = editions.all { it.ps5 },
                    image = newest.image.ifBlank { editions.firstOrNull { it.image.isNotBlank() }?.image.orEmpty() })
            }.sortedByDescending(::stamp)
        )

    /** Drop a second identical title that landed next to the first after merge or cache reload. */
    fun collapseConsecutiveDuplicates(games: List<RecentGame>): List<RecentGame> {
        val out = ArrayList<RecentGame>(games.size)
        for(game in games) {
            val previous = out.lastOrNull()
            if(previous != null && previous.name.trim().equals(game.name.trim(), ignoreCase = true))
                continue
            out += game
        }
        return out
    }

    // Stable across whichever PS4/PS5 edition was played most recently.
    fun displayPreferenceKey(game: RecentGame): String =
        "display:" + game.name.trim().lowercase(Locale.ROOT)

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

    fun historyNeedsSync(message: String?): Boolean {
        if(message.isNullOrBlank()) return false
        val text = message.lowercase()
        return text.contains("sync psn game history") || text.contains("history needs a sync")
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

    /**
     * One status line for Recently Played. Banner and caption used to render the same
     * "Sign in to PSN to load account history" text twice.
     */
    fun statusLine(
        signedIn: Boolean,
        hasRefreshToken: Boolean,
        historySynced: Boolean,
        message: String?,
        gameCount: Int
    ): String? {
        if(!signedIn) return if(gameCount > 0) null else "Sign in to PSN to load account history"
        if(!hasRefreshToken)
            return "PSN sign-in expired. Re-sign in to refresh Recently Played."
        if(signInExpired(message) && historySynced)
            return "PSN sign-in expired. Re-sign in to refresh Recently Played."
        if(!historySynced) {
            if(gameCount > 0) return "Showing console titles. Sync PSN game history for account covers."
            return "Sync PSN game history to load account titles"
        }
        val caption = caption(signedIn, message, gameCount) ?: return null
        if(signInExpired(caption) && !historySynced) return null
        return caption
    }

    fun relativePlayed(iso: String, now: Instant = Instant.now()): String {
        val then = runCatching { Instant.parse(iso) }.getOrNull() ?: return ""
        val minutes = Duration.between(then, now).toMinutes()
        if(minutes < 1) return "Just now"
        if(minutes < 60) return "${minutes}m ago"
        val hours = minutes / 60
        if(hours < 24) return "${hours}h ago"
        val days = hours / 24
        if(days == 1L) return "Yesterday"
        if(days < 7) return "${days}d ago"
        return then.toString().take(10)
    }
}

internal data class RecentPlayRoute(
    val id: String, val name: String, val local: Boolean, val ps5: Boolean
)

/** Resolves which numbered console a Recently Played tap should launch. */
internal object RecentPlayPolicy {
    fun compatible(gamePs5: Boolean, routes: List<RecentPlayRoute>): List<RecentPlayRoute> =
        routes.filter { !gamePs5 || it.ps5 }

    fun resolve(
        gamePs5: Boolean,
        lastConsole: String,
        preferredId: String?,
        routes: List<RecentPlayRoute>
    ): RecentPlayRoute? {
        val choices = compatible(gamePs5, routes)
        if(choices.isEmpty()) return null
        preferredId?.let { id -> choices.find { it.id == id } }?.let { return it }
        val wanted = lastConsole.trim()
        if(wanted.isNotEmpty()) {
            choices.find { it.local && it.name.equals(wanted, ignoreCase = true) }?.let { return it }
            choices.find { it.name.equals(wanted, ignoreCase = true) }?.let { return it }
        }
        return choices.firstOrNull { it.local } ?: choices.first()
    }
}
