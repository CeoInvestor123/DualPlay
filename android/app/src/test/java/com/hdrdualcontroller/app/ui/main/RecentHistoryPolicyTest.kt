package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.*
import org.junit.Test

class RecentHistoryPolicyTest {
    @Test fun localObservationFillsEmptyPsnHistoryAndSurvivesDisappearance() {
        val local = RecentGame("Game A", "", true, "2026-12-17T13:30:00Z", locallyDetected = true)
        val saved = RecentHistoryPolicy.merge(emptyList(), listOf(local))
        assertEquals(listOf(local), RecentHistoryPolicy.merge(emptyList(), saved))
    }
    @Test fun mergeRetainsPsnArtAndSortsByLatestActualObservation() {
        val psn = RecentGame("Title", "cover", true, "2026-12-17T12:00:00Z", "PPSA12345")
        val observed = RecentGame("TITLE", "", true, "2026-12-17T14:00:00Z", locallyDetected = true)
        val other = RecentGame("Other", "", true, "2026-12-17T13:00:00Z")
        val games = RecentHistoryPolicy.merge(listOf(psn, other), listOf(observed))
        assertEquals(listOf("Title", "Other"), games.map { it.name })
        assertEquals(psn.image, games[0].image)
        assertEquals(psn.titleId, games[0].titleId)
        assertEquals(observed.date, games[0].date)
        assertTrue(games[0].locallyDetected)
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
}
