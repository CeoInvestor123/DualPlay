package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HapticSendCadenceTest {
    @Test fun healthyCadenceIsUnchangedEvenWhenBinderConsumesMostOfPeriod() {
        assertEquals(100L, HapticSendCadence.nextAt(100, 0, 80, 100))
    }
    @Test fun lateSendsDoNotAddAnotherPeriodOrBurstSimultaneously() {
        assertEquals(157L, HapticSendCadence.nextAt(100, 90, 110, 100))
        assertEquals(200L, HapticSendCadence.nextAt(100, 100, 200, 100))
    }
    @Test fun repeatedCatchupNeverExceedsOneAndAHalfTimesNominal() {
        var start = 200L
        repeat(6) {
            val next = HapticSendCadence.nextAt(100L, start, start + 5L, 100L)
            assertEquals(67L, next - start)
            start = next
        }
    }
}
