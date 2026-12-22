package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RecentHistoryPolicyTest {
    @Test fun localObservationFillsEmptyPsnHistoryAndSurvivesDisappearance() {
        val local = RecentGame("Game A", "", true, "2026-12-17T13:30:00Z", locallyDetected = true)
        val saved = RecentHistoryPolicy.merge(emptyList(), listOf(local))
        assertEquals(listOf(local), RecentHistoryPolicy.merge(emptyList(), saved))
    }
    @Test fun mergeRetainsPsnArtAndSortsByLatestActualObservation() {
        val psn = RecentGame("Title", "cover", true, "2026-12-17T12:00:00Z", "PPSA12345")
        val observed = RecentGame("TITLE", "", true, "2026-12-17T14:00:00Z", locallyDetected = true, lastConsole = "Bat-Cave")
        val other = RecentGame("Other", "", true, "2026-12-17T13:00:00Z")
        val games = RecentHistoryPolicy.merge(listOf(psn, other), listOf(observed))
        assertEquals(listOf("Title", "Other"), games.map { it.name })
        assertEquals(psn.image, games[0].image)
        assertEquals(psn.titleId, games[0].titleId)
        assertEquals(observed.date, games[0].date)
        assertTrue(games[0].locallyDetected)
        assertEquals("Bat-Cave", games[0].lastConsole)
    }
    @Test fun identicalTitleIdMergesDifferentDisplayNames() {
        val remote = RecentGame("Nightreign", "cover", true, "2026-12-17T12:00:00Z", "PPSA12345")
        val local = RecentGame("ELDEN RING NIGHTREIGN", "", true, "2026-12-17T14:00:00Z", "ppsa12345", true, "Bat-Cave")
        val merged = RecentHistoryPolicy.merge(listOf(remote), listOf(local)).single()
        assertEquals(remote.name, merged.name)
        assertEquals("cover", merged.image)
        assertEquals("Bat-Cave", merged.lastConsole)
        assertEquals(local.date, merged.date)
    }
    @Test fun distinctVerifiedEditionsAreNotMergedByName() {
        val first = RecentGame("Game", "", true, "2026-12-17T12:00:00Z", "PPSA11111")
        val second = first.copy(titleId = "PPSA22222")
        assertEquals(2, RecentHistoryPolicy.merge(listOf(first, second), emptyList()).size)
        assertEquals(3, RecentHistoryPolicy.merge(listOf(first, second), listOf(first.copy(titleId = "", locallyDetected = true))).size)
    }
    @Test fun displayPreferenceStaysStableAcrossEditionChanges() {
        val ps5 = RecentGame("Nightreign", "", true, "", "PPSA12345")
        val ps4 = ps5.copy(name = "NIGHTREIGN", ps5 = false, titleId = "CUSA12345")
        assertEquals(RecentHistoryPolicy.displayPreferenceKey(ps5), RecentHistoryPolicy.displayPreferenceKey(ps4))
        assertFalse(RecentHistoryPolicy.displayPreferenceKey(ps5) == RecentHistoryPolicy.displayPreferenceKey(ps4.copy(name = "Other")))
    }
    @Test fun displayGroupsCrossGenerationButPreservesUnderlyingHistory() {
        val a = RecentGame("Nightreign", "cover", true, "2026-12-17T12:00:00Z", "PPSA12345")
        val b = a.copy(ps5 = false, titleId = "CUSA56789", date = "2026-12-17T14:00:00Z")
        val history = RecentHistoryPolicy.merge(listOf(a, b), emptyList())
        assertEquals(2, history.size)
        val display = RecentHistoryPolicy.displayGames(history).single()
        assertFalse(display.ps5)
        assertEquals(b.date, display.date)
        assertEquals("cover", display.image)
    }
    @Test fun keepPlatformVariantsAndBoundHistory() {
        val games = (1..20).map { RecentGame("Game $it", "", false, "2026-12-17T12:${it}:00Z") }
        assertEquals(12, RecentHistoryPolicy.merge(games, emptyList()).size)
        assertEquals(2, RecentHistoryPolicy.merge(listOf(games[0]), listOf(games[0].copy(ps5 = true))).size)
    }
    @Test fun localTitlesStayVisibleWithoutAPsnAccount() {
        assertEquals(null, RecentHistoryPolicy.caption(false, "Sign in to PSN to load account history", 2))
        assertEquals("Sign in to PSN to load account history", RecentHistoryPolicy.caption(false, "Sign in to PSN to load account history", 0))
        assertEquals("PSN returned no recent games", RecentHistoryPolicy.caption(true, "PSN returned no recent games", 1))
    }
    @Test fun expiredPsnHistoryOffersResignWithoutMatchingUnrelatedErrors() {
        assertTrue(RecentHistoryPolicy.signInExpired("PSN history unavailable (PSN sign-in expired)"))
        assertTrue(RecentHistoryPolicy.signInExpired("Saved PSN history · refresh unavailable (PSN sign-in expired)"))
        assertTrue(RecentHistoryPolicy.signInExpired("PSN auth expired"))
        assertFalse(RecentHistoryPolicy.signInExpired("PSN history unavailable (PSN history host unreachable)"))
        assertFalse(RecentHistoryPolicy.signInExpired("PSN history unavailable (PSN history permission denied)"))
        assertFalse(RecentHistoryPolicy.signInExpired("Sign in to PSN to load account history"))
        assertFalse(RecentHistoryPolicy.signInExpired(null))
        assertTrue(RecentHistoryPolicy.permissionDenied("PSN history unavailable (PSN history permission denied)"))
        assertEquals("Sign in to PSN to load account history", RecentHistoryPolicy.expiredBanner(false, false, null))
        assertEquals("PSN sign-in expired. Re-sign in to refresh Recently Played.",
            RecentHistoryPolicy.expiredBanner(true, true, "PSN history unavailable (PSN sign-in expired)"))
        assertEquals(null, RecentHistoryPolicy.expiredBanner(true, true, "PSN history unavailable (PSN history permission denied)"))
    }
    @Test fun refreshWithoutAValidTokenGuidesResignIn() {
        assertTrue(RecentHistoryPolicy.refreshNeedsSignIn(false, false, null))
        assertTrue(RecentHistoryPolicy.refreshNeedsSignIn(true, false, null))
        assertTrue(RecentHistoryPolicy.refreshNeedsSignIn(true, true, "PSN history unavailable (PSN sign-in expired)"))
        assertFalse(RecentHistoryPolicy.refreshNeedsSignIn(true, true, "PSN history host unreachable"))
    }
    @Test fun recentlyPlayedRendersOnlyOneSignInStatusLine() {
        val unsigned = RecentHistoryPolicy.statusLine(false, false, false, "Sign in to PSN to load account history", 0)
        assertEquals("Sign in to PSN to load account history", unsigned)
        assertEquals(1, listOfNotNull(unsigned).size)
        assertEquals(null, RecentHistoryPolicy.statusLine(false, false, false, "Sign in to PSN to load account history", 2))
        assertEquals("Sync PSN game history to load account titles",
            RecentHistoryPolicy.statusLine(true, true, false, "PSN sign-in expired", 0))
        assertFalse(RecentHistoryPolicy.statusLine(true, true, false, "PSN history unavailable (PSN sign-in expired)", 1)!!
            .contains("expired", ignoreCase = true))
    }
    @Test fun consecutiveDuplicateTitlesCollapseToOneHomeEntry() {
        val first = RecentGame("Metal: Hellsinger", "cover", true, "2026-12-17T14:00:00Z", "PPSA11111")
        val duplicate = first.copy(date = "2026-12-17T13:00:00Z", titleId = "PPSA11111")
        val other = RecentGame("Returnal", "", true, "2026-12-17T12:00:00Z", "PPSA22222")
        val collapsed = RecentHistoryPolicy.collapseConsecutiveDuplicates(listOf(first, duplicate, other, other.copy(name = "RETURNAL")))
        assertEquals(listOf("Metal: Hellsinger", "Returnal"), collapsed.map { it.name })
        val displayed = RecentHistoryPolicy.displayGames(listOf(first, duplicate.copy(titleId = ""), other))
        assertEquals(1, displayed.count { it.name.equals("Metal: Hellsinger", true) })
    }
    @Test fun relativeLastPlayedUsesCompactCaptions() {
        val now = Instant.parse("2026-12-19T12:00:00Z")
        assertEquals("9m ago", RecentHistoryPolicy.relativePlayed("2026-12-19T11:51:00Z", now))
        assertEquals("Yesterday", RecentHistoryPolicy.relativePlayed("2026-12-18T12:00:00Z", now))
        assertEquals("3d ago", RecentHistoryPolicy.relativePlayed("2026-12-16T12:00:00Z", now))
    }
}
