package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalProbeEvidenceTest {
    private fun populate(evidence: LocalProbeEvidence, rtt: Double? = 2.0, received: Double? = 18000.0, spike: Boolean = false) {
        for(second in 1..121) {
            val counters = List<Long?>(6) { if(spike && second >= 60 && it == 0) 1L else 0L }
            evidence.sample(second * 1000L, 20000, received, rtt, 0.0, 0.0, counters, true)
        }
    }

    @Test fun sustainedFreshLoadedSamplesQualify() {
        val evidence = LocalProbeEvidence()
        populate(evidence)
        assertTrue(evidence.ready)
    }

    @Test fun missingAckQuietSceneAndFecFailureCannotQualify() {
        val noAck = LocalProbeEvidence(); populate(noAck, rtt = null)
        val quiet = LocalProbeEvidence(); populate(quiet, received = 1000.0)
        val fec = LocalProbeEvidence(); populate(fec, spike = true)
        val highRtt = LocalProbeEvidence(); populate(highRtt, rtt = 8.0)
        for(evidence in listOf(noAck, quiet, fec, highRtt)) assertFalse(evidence.ready)
    }

    @Test fun missingRecoveryCountersAndNewStutterCannotQualify() {
        val missing = LocalProbeEvidence()
        val stutter = LocalProbeEvidence()
        for(second in 1..121) {
            missing.sample(second * 1000L, 20000, 18000.0, 2.0, 0.0, 0.0, List(6) { null }, true)
            stutter.sample(second * 1000L, 20000, 18000.0, 2.0, 0.0, 0.0,
                List<Long?>(6) { if(it == 4 && second >= 60) 1L else 0L }, true)
        }
        assertFalse(missing.ready)
        assertFalse(stutter.ready)
    }
}
