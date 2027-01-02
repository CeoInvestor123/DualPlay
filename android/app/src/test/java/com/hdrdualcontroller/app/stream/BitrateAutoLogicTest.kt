package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class BitrateAutoLogicTest
{
    @Test fun awayFlatRttLossUsesDeliveredHeadroomAndCleanFiveSeconds() {
        val live = LivePathEstimate(10000, away = true)
        assertEquals(10000, live.update(3.0, 0.0, false, 3400.0, 28.0, null, 0))
        assertEquals(10000, live.update(3.0, 0.0, false, 3400.0, 28.0, null, 1000))
        assertEquals(4080, live.update(3.0, 0.0, false, 3400.0, 28.0, null, 2000))
        for(i in 3L..7L) assertEquals(4080, live.update(0.0, 0.0, false, 4000.0, 28.0, null, i*1000))
        assertEquals(4896, live.update(0.0, 0.0, false, 4000.0, 28.0, null, 8000))
    }

	private fun inputs(
		away: Boolean = false, transport: AutoTransport = AutoTransport.WIFI, link: Int? = 866, rssi: Int? = -50, freq: Int? = 5180,
		h: Int = 1080, fps: Int = 60, history: AutoHistory? = null
	) = AutoInputs(away, transport, link, rssi, freq, h * 16 / 9, h, fps, history)

	private fun hist(level: Int, dur: Int = 300, loss: Double = 0.0, lost: Double = 0.0, peak: Int = level, rtt: Int = 10) =
		AutoHistory(level, dur, loss, lost, peak, rtt)

	@Test fun highMeasuredLanRttLeavesStartupHeadroom() {
		val h = hist(20000, rtt = 55)
		assertEquals(17000, BitrateAutoLogic.decide(inputs(history = h)).kbps)
		assertEquals(17000, BitrateAutoLogic.decide(inputs(history = h).copy(qualityPriority = true)).kbps)
		assertTrue(BitrateAutoLogic.decide(inputs(history = h.copy(rttMs = 0))).kbps >= 20000)
	}
	@Test fun latencyFirstLanUsesFreshSessionEvidenceWithoutEightMegabitTrap() {
		val h = hist(30000, dur = 121, loss = 0.19, lost = 4.0, peak = 24263, rtt = 6)
		val i = inputs(history = h).copy(lanRttTargetMs = 2)
		assertEquals(20000, BitrateAutoLogic.decide(i).kbps)
		assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 2))).kbps)
		assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 0))).kbps)
	}
    @Test fun latencyFirstLanHoldsAtModerateRttAndLeavesBoundedHeadroom() {
        val h = hist(20000, dur = 167, peak = 16595, rtt = 3)
        val i = inputs(history = h).copy(lanRttTargetMs = 2, userCapKbps = 20000)
        assertEquals(20000, BitrateAutoLogic.decide(i).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 4))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 4), qualityPriority = true)).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 4, peakMeasuredKbps = 1000))).kbps)
    }
	@Test fun ceilings()
	{
		assertEquals(30000, BitrateAutoLogic.ceilingKbps(1920, 1080, 60))
		assertEquals(21000, BitrateAutoLogic.ceilingKbps(1920, 1080, 30))
		assertEquals(45000, BitrateAutoLogic.localCeilingKbps(1920, 1080, 60))
		assertEquals(15000, BitrateAutoLogic.ceilingKbps(1280, 720, 60))
	}

	@Test fun localAutoCeilingCapsAStrongLinkAtTwentyMegabits()
	{
		val capped = BitrateAutoLogic.decide(inputs(history = hist(40000, rtt = 2)).copy(userCapKbps = 20000))
		assertTrue(capped.kbps <= 20000)
		val raised = BitrateAutoLogic.decide(inputs(history = hist(40000, rtt = 2)).copy(userCapKbps = 40000))
		assertTrue(raised.kbps <= 40000)
		assertEquals(20000, raised.kbps)
	}

	@Test fun advisoryCutsInsideTenSecondsStayOneStep()
	{
		val live = LivePathEstimate(20000)
		live.update(0.0, 0.0, false, 16000.0, 2.0, null, 0L)
		assertEquals(18000, live.update(8.0, 2.0, false, 12000.0, 40.0, null, 1_000L))
		assertEquals(18000, live.update(8.0, 2.0, false, 12000.0, 40.0, null, 4_000L))
		assertEquals(18000, live.update(8.0, 2.0, false, 12000.0, 40.0, null, 9_000L))
		assertTrue(live.update(8.0, 2.0, false, 12000.0, 40.0, null, 12_000L) < 18000)
	}

	@Test fun localStrongWifiStartsAtTwentyAndDoesNotExceedStandardCeiling()
	{
		val first = BitrateAutoLogic.decide(inputs())
		assertEquals(20000, first.kbps)
		val second = BitrateAutoLogic.decide(inputs(history = hist(first.kbps, rtt = 2)))
		assertEquals(20000, second.kbps)
		val third = BitrateAutoLogic.decide(inputs(history = hist(second.kbps, rtt = 2)))
		assertEquals(20000, third.kbps)
		// A loaded 10 ms RTT is queueing evidence, not the clean low-RTT LAN case.
		assertEquals(17000, BitrateAutoLogic.decide(inputs(history = hist(first.kbps, rtt = 10))).kbps)
		val capped = BitrateAutoLogic.decide(inputs(history = hist(45000, rtt = 2)))
		assertEquals(20000, capped.kbps) // stale high-rate history cannot bypass the standard cap
	}

	@Test fun ethernetRespectsTheStandardCeiling()
	{
		assertEquals(20000, BitrateAutoLogic.decide(inputs(transport = AutoTransport.ETHERNET, link = null, rssi = null, history = hist(28000))).kbps)
	}

	@Test fun weakOrSlowWifiIsLimited()
	{
		assertTrue(BitrateAutoLogic.decide(inputs(link = 150, rssi = -72, history = hist(30000))).kbps <= 15000)
		assertTrue(BitrateAutoLogic.decide(inputs(freq = 2437, link = 144, rssi = -55, history = hist(30000))).kbps <= 12000)
	}

	private fun awayInputs(history: AutoHistory? = null, upload: Double? = null, target: Int = 0, learned: Int? = null) =
		AutoInputs(true, AutoTransport.WIFI, 866, -50, 5180, 1920, 1080, 60, history, upload, target, learned)

	@Test fun flatRttDoesNotOverrideAwayLoss()
	{
		val next = BitrateAutoLogic.learnAway(8388, 6300, 28.0, 32, AutoVerdict.BAD, 300, false, 4.0, 28)
		assertTrue(next.first < 8388)
		assertTrue(next.first <= 10000)
	}

    @Test fun shortBadAwayHistoryOverridesStaleLearnedRate() {
        val bad = AutoHistory(10000, 43, .82, 42.7, 7400, 29, awayBadVerdict = true, awaySafeKbps = 6000)
        assertEquals(AutoVerdict.BAD, BitrateAutoLogic.verdict(bad, true))
        assertEquals(AutoVerdict.TOO_SHORT, BitrateAutoLogic.verdict(bad, false))
        assertEquals(6000, BitrateAutoLogic.decide(awayInputs(history = bad, learned = 20000)).kbps)
        assertTrue(BitrateAutoLogic.shouldStoreAwayHistory(hist(20400), bad))
        assertFalse(BitrateAutoLogic.shouldStoreAwayHistory(bad, hist(6000, dur = 20)))
        assertTrue(BitrateAutoLogic.shouldStoreAwayHistory(bad, hist(6000, dur = 90)))
    }

	@Test fun awayFirstSessionUsesPathBudget()
	{
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs()).kbps)
        val quality = awayInputs().copy(qualityPriority = true)
        assertEquals(10000, BitrateAutoLogic.decide(quality).kbps)
        assertTrue(BitrateAutoLogic.decide(quality.copy(linkMbps = 20, rssi = -78)).kbps < 5000)
	}

    @Test fun catDenAway153sLossCannotProveHeadroom() {
        val h = AutoHistory(20400, 153, 1.38, 46.3, 8233, 29)
        val i = awayInputs(history = h, learned = 20400).copy(qualityPriority = true)
        assertEquals(10000, BitrateAutoLogic.decide(i).kbps)
        assertEquals(0, BitrateAutoLogic.awayVerifiedRate(h, 6200, 90, 39.62, 52))
        assertEquals(10000, BitrateAutoLogic.learnAway(20400, 6200, 46.3, 52, AutoVerdict.BAD, 153, false, 39.62, 29).first)
        assertTrue(BitrateAutoLogic.learnAway(10000, 6200, 46.3, 52, AutoVerdict.BAD, 153, false, 39.62, 29).first < 10000)
    }

    @Test fun aboveTenMbpsNeedsFreshSustainedCleanSamePathEvidence() {
        val h = AutoHistory(10000, 120, 0.0, 0.0, 9900, 29)
        assertEquals(0, BitrateAutoLogic.awayVerifiedRate(h, 1000, 90, 0.0, 0))
        assertEquals(0, BitrateAutoLogic.awayVerifiedRate(h, 9000, 59, 0.0, 0))
        assertEquals(0, BitrateAutoLogic.awayVerifiedRate(h, 9000, 90, 2.2, 0))
        assertEquals(10000, BitrateAutoLogic.awayVerifiedRate(h, 9000, 90, 0.0, 0))
        val proved = h.copy(awayVerifiedKbps = 10000)
        assertEquals(11000, BitrateAutoLogic.decide(awayInputs(history = proved, learned = 12500)).kbps)
        assertEquals(10000, BitrateAutoLogic.decide(awayInputs(history = proved.copy(avgLossPercent = 1.0), learned = 12500)).kbps)
    }

	@Test fun awayUsesTheLearnedEstimate()
	{
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(learned = 12000)).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(learned = 1000)).kbps)
	}

	@Test fun beta30ShortLowDemandHistoryDoesNotTrapLocalAutoAtFloor()
	{
		val h = hist(2000, dur = 41, loss = 0.0, lost = 0.0, peak = 832, rtt = 0)
		val d = BitrateAutoLogic.decide(inputs(link = 864, rssi = -41, freq = 5560, history = h))
		assertEquals(20000, d.kbps)
		assertTrue(d.reason.contains("uninformative"))
		assertTrue(d.reason.contains("requested 2000 kbps"))
		assertTrue(d.reason.contains("received peak 832 kbps"))
	}

	@Test fun beta30CleanAwayWifiDoesNotKeepStale2000LearnedEstimate()
	{
		val h = hist(2000, dur = 41, peak = 832, rtt = 0)
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(history = h, learned = 2000)).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(history = hist(2000, loss = 8.0), learned = 2000)).kbps)
	}

	@Test fun beta30LossyShortHistoryStillDoesNotJumpUp()
	{
		val h = hist(8000, dur = 20, loss = 6.0, lost = 40.0, peak = 2000, rtt = 10)
		assertTrue(BitrateAutoLogic.decide(inputs(history = h)).kbps <= 8000)
	}

	@Test fun homeUploadCapsAwayStartAndMaximum()
	{
		assertEquals(9440, BitrateAutoLogic.decide(awayInputs(upload = 11.8)).kbps)
		assertEquals(9440, BitrateAutoLogic.decide(awayInputs(upload = 11.8, learned = 15000)).kbps)
	}

	@Test fun priorConsoleTargetIsNotAnEndToEndBandwidthLimit()
	{
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(history = hist(10000), target = 6354, learned = 10000)).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(awayInputs(history = hist(10000), target = 12000, learned = 10000)).kbps)
	}

	@Test fun learnAwayCleanStepsUpByAtMost2Point5Mbps()
	{
		assertEquals(10500, BitrateAutoLogic.learnAway(8000, 10000, 1.0, 0, AutoVerdict.GOOD, 300).first) // clean, demonstrated demand
		assertEquals(10500, BitrateAutoLogic.learnAway(8000, 20000, 1.0, 0, AutoVerdict.GOOD, 300).first) // limited to +2500
	}

	@Test fun learnAwayBadSessionUses80PercentOfRequested()
	{
		assertEquals(8000, BitrateAutoLogic.learnAway(10000, 9000, 25.0, 0, AutoVerdict.NEUTRAL, 300).first)
		assertEquals(8000, BitrateAutoLogic.learnAway(10000, 9000, 1.0, 9, AutoVerdict.NEUTRAL, 300).first)
		assertEquals(2400, BitrateAutoLogic.learnAway(3000, 9000, 25.0, 0, AutoVerdict.NEUTRAL, 300).first)
	}

	@Test fun learnAwayNeutralDoesNotConfuseSceneDemandWithBandwidth()
	{
		assertEquals(10000, BitrateAutoLogic.learnAway(10000, 12000, 8.0, 0, AutoVerdict.NEUTRAL, 300).first)
		assertEquals(10000, BitrateAutoLogic.learnAway(10000, 6000, 8.0, 0, AutoVerdict.NEUTRAL, 300).first)
		assertEquals(10000, BitrateAutoLogic.learnAway(10000, 20000, 0.0, 0, AutoVerdict.GOOD, 20).first) // too short
	}

	@Test fun lossGoesDownAndFecFailuresToo()
	{
		assertEquals(8000, BitrateAutoLogic.decide(inputs(away = true, history = hist(10000, loss = 3.0))).kbps)
		assertEquals(15000, BitrateAutoLogic.decide(inputs(history = hist(20000, lost = 40.0))).kbps)
	}

	@Test fun neverBelowFloorOrAboveAbsoluteMax()
	{
		val low = BitrateAutoLogic.decide(inputs(away = true, history = hist(3000, loss = 10.0)))
		assertEquals(2000, low.kbps)
		assertTrue(BitrateAutoLogic.decide(inputs(transport = AutoTransport.ETHERNET, history = hist(49000))).kbps <= BitrateAutoLogic.MAX_KBPS)
	}

	@Test fun cellularBandwidthHintCapsInitialAndLearnedRequests()
	{
		val slow = awayInputs(learned = 20000).copy(transport = AutoTransport.CELLULAR, linkMbps = 5)
		assertEquals(3000, BitrateAutoLogic.decide(slow).kbps)
		assertEquals(2000, BitrateAutoLogic.decide(slow.copy(linkMbps = 1)).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(slow.copy(linkMbps = 100, learnedKbps = 28000)).kbps)
		assertEquals(8000, BitrateAutoLogic.decide(slow.copy(linkMbps = 100, homeUploadMbps = 10.0)).kbps)
	}

	@Test fun identifiedStrong5gColdStartIsBoundedAndRespectsHistory() {
		val nr = awayInputs().copy(transport = AutoTransport.CELLULAR, linkMbps = 60, radioFamily = "mobile-nr")
		assertEquals(10000, BitrateAutoLogic.decide(nr).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(nr.copy(radioFamily = "mobile-nsa")).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(nr.copy(radioFamily = "mobile-lte")).kbps)
		assertEquals(10000, BitrateAutoLogic.decide(nr.copy(radioFamily = "mobile")).kbps)
		assertEquals(7500, BitrateAutoLogic.decide(nr.copy(linkMbps = 20)).kbps)
		assertEquals(6000, BitrateAutoLogic.decide(nr.copy(learnedKbps = 6000)).kbps)
		assertEquals(8000, BitrateAutoLogic.decide(nr.copy(homeUploadMbps = 10.0)).kbps)
	}

	@Test fun shortSeverelyCongestedSessionReducesNextRequestButNeverRaisesIt()
	{
		assertEquals(6000, BitrateAutoLogic.learnAway(10000, 5000, 100.0, 20, AutoVerdict.TOO_SHORT, 15).first)
		assertEquals(10000, BitrateAutoLogic.learnAway(10000, 15000, 0.0, 0, AutoVerdict.GOOD, 15).first)
	}

	@Test fun liveEstimateRecoversAfterSustainedStability() {
		val live = LivePathEstimate(8000)
		assertEquals(7200, live.update(12.0, 0.0, false, 6000.0))
		repeat(5) { live.update(0.0, 0.0, false, 5000.0) }
		assertTrue(live.estimateKbps > 7200)
		repeat(20) { live.update(0.0, 0.0, false, 100.0) }
		assertEquals(8000, live.estimateKbps)
		live.reset()
		assertEquals(8000, live.estimateKbps)
	}

	@Test fun v53IsolatedFecBurstDoesNotCollapseHealthyPath() {
		val live = LivePathEstimate(30000)
		assertEquals(28500, live.update(0.02, 0.0, true, 25000.0))
		repeat(5) { live.update(0.0, 0.0, false, 25000.0) }
		assertEquals(30000, live.estimateKbps)
		assertEquals(27000, live.update(5.0, 6.0, false, 18000.0))
	}

	@Test fun v53HomeWifiHistoryWithSeparatedRecoverySkips() {
		val h = hist(30000, dur = 124, loss = 0.02, lost = 6.0 * 60 / 124, peak = 25352, rtt = 3)
		assertEquals(AutoVerdict.GOOD, BitrateAutoLogic.verdict(h, false))
		assertEquals(20000, BitrateAutoLogic.decide(inputs(history = h)).kbps)
	}

	@Test fun cellularLogRecoveryWithLowMotion() {
		val live = LivePathEstimate(2880)
		assertEquals(2304, live.update(37.12, 37.8, false, 391.0))
		repeat(20) { live.update(0.0, 0.0, false, 270.0) }
		assertEquals(2880, live.estimateKbps)
	}

	@Test fun v52ReplaysLowBitrateSessionAndRespectsPathAndUpload() {
		val nr = awayInputs(history = hist(2000, dur = 97, peak = 881, rtt = 36), learned = 2500)
			.copy(transport = AutoTransport.CELLULAR, radioFamily = "mobile-nr", linkMbps = 8)
		assertEquals(4500, BitrateAutoLogic.decide(nr).kbps)
		assertEquals(6000, BitrateAutoLogic.decide(nr.copy(learnedKbps = 12000)).kbps)
		assertEquals(6500, BitrateAutoLogic.decide(nr.copy(learnedKbps = 12000, qualityPriority = true)).kbps)
		assertEquals(5000, BitrateAutoLogic.decide(nr.copy(learnedKbps = 12000, radioFamily = "mobile-lte")).kbps)
		assertEquals(4000, BitrateAutoLogic.decide(nr.copy(homeUploadMbps = 5.0)).kbps)
        // A 3% loss verdict at 6000 kbps caps the next launch at 4800 (80%).
        // The pre-673 5000 floor would violate that measured-congestion cap.
        val lossy = nr.copy(history = hist(6000, loss = 3.0))
        assertEquals(AutoVerdict.BAD, BitrateAutoLogic.verdict(lossy.history!!, true))
        assertEquals(4800, BitrateAutoLogic.awayEvidenceCap(lossy))
        assertEquals(2500, BitrateAutoLogic.decide(lossy).kbps) // retain lower learned estimate until clean evidence
        assertEquals(4800, BitrateAutoLogic.decide(lossy.copy(learnedKbps = 12000)).kbps) // stale high estimate cannot override loss
		assertEquals(3500, BitrateAutoLogic.decide(nr.copy(history = null)).kbps)
		assertEquals(4000, BitrateAutoLogic.learnCellularSegment(2000, 2000, nr.history!!, 804, 0))
		assertEquals(2000, BitrateAutoLogic.learnCellularSegment(2000, 2000, nr.history!!, 804, 0, 5.0))
		assertEquals(4000, BitrateAutoLogic.learnAway(2000, 804, 0.0, 0, AutoVerdict.NEUTRAL, 97, true).first)
	}

	@Test fun qualityPriorityColdStartAndHandoverAreBounded() {
		val nr = awayInputs().copy(transport = AutoTransport.CELLULAR, radioFamily = "mobile-nr", linkMbps = 60, qualityPriority = true)
		assertEquals(10000, BitrateAutoLogic.decide(nr).kbps)
		assertEquals(8000, BitrateAutoLogic.decide(nr.copy(homeUploadMbps = 10.0)).kbps)
		val live = LivePathEstimate(12000)
		live.handover(10000, 5000)
		assertEquals(5000, live.estimateKbps)
		repeat(30) { live.update(0.0, 0.0, false, 5000.0) }
		assertEquals(5000, live.estimateKbps)
	}

	@Test fun handoverUsesDestinationHistoryAndDoesNotResetUnknownPath() {
		val live = LivePathEstimate(8000)
		live.handover(4800)
		assertEquals(4800, live.estimateKbps)
		assertEquals(5000, live.update(5.0, 0.0, false, 4000.0))
		live.handover(null)
		assertEquals(5000, live.estimateKbps)
		live.handover(6400)
		assertEquals(6400, live.estimateKbps)
		live.handover(12000)
		assertEquals(8000, live.estimateKbps)
	}

	@Test fun cellularSegmentLearningIsConservative() {
		assertEquals(null, BitrateAutoLogic.learnCellularSegment(8000, 8000, hist(8000, dur = 5, loss = 20.0), 0, 20))
		assertEquals(4800, BitrateAutoLogic.learnCellularSegment(8000, 8000, hist(8000, loss = 15.0), 1000, 0))
		assertEquals(8000, BitrateAutoLogic.learnCellularSegment(8000, 2000, hist(2000, peak = 500), 500, 0))
		assertEquals(10500, BitrateAutoLogic.learnCellularSegment(8000, 8000, hist(8000), 8000, 0))
		assertEquals(4000, BitrateAutoLogic.learnCellularSegment(2000, 2000, hist(2000, dur = 65, peak = 800), 800, 0))
		assertEquals(2000, BitrateAutoLogic.learnCellularSegment(2000, 2000, hist(2000, dur = 65, peak = 0), 0, 0))
	}

	@Test fun endOfSessionAckSpikeCannotPoisonHistory() {
		val a = SessionQualityAccumulator(20000, 0)
		repeat(10) { a.add((it + 1) * 5000L, 0.0, 18000.0, 0, 3.0) }
		a.add(55000L, 0.0, 18000.0, 0, 80.0)
		a.add(60000L, 0.0, 18000.0, 0, null)
		assertEquals(3, a.toHistory().rttMs)
	}
	@Test fun latencyHistoryUsesLongerWindowAndDoesNotTruncateFractionalRtt() {
        val a = SessionQualityAccumulator(20000, 0)
        repeat(80) { a.add((it + 1) * 1000L, 0.0, 16000.0, 0, 2.7) }
        repeat(12) { a.add((it + 81) * 1000L, 0.0, 16000.0, 0, 9.0) }
        assertEquals(3, a.toHistory().rttMs)
    }
    @Test fun accumulatorSummarises()
	{
		val a = SessionQualityAccumulator(10000, 0)
		a.add(5000, 0.2, 9000.0, 0, 12.0)
		a.add(10000, 0.6, 12000.0, 3, 14.0)
		a.add(65000, 0.4, 8000.0, 4, 14.0)
		assertEquals(65, a.durationSec)
		assertEquals(0.4, a.avgLoss, 0.001)
		assertEquals(12000, a.peakKbps)
		assertEquals(4L, a.lostFrames)
		assertEquals(14, a.rttMs)
		assertEquals(AutoVerdict.GOOD, BitrateAutoLogic.verdict(a.toHistory(), false))
	}
	@Test fun v54SustainedAckDelayGatesRecoveryWithoutInventingLoss() {
		val live = LivePathEstimate(10000)
		assertEquals(10000, live.update(5.0, 0.0, false, 8000.0, 2.0))
		repeat(8) { assertEquals(10000, live.update(0.0, 0.0, false, 8000.0, 20.0)) }
		repeat(8) { live.update(0.0, 0.0, false, 8000.0, 2.0) }
		assertTrue(live.estimateKbps >= 10000)
	}
	@Test fun v55MissingAckDoesNotClearSpikeOrInventCongestion() {
		val live = LivePathEstimate(10000)
		assertEquals(10000, live.update(5.0, 0.0, false, 8000.0, 2.0))
		assertEquals(10000, live.update(0.0, 0.0, false, 8000.0, 73.65))
		repeat(5) { assertEquals(10000, live.update(0.0, 0.0, false, 8000.0, null)) }
		repeat(8) { live.update(0.0, 0.0, false, 8000.0, 2.0) }
		assertTrue(live.estimateKbps >= 10000)
	}
	@Test fun flatRttBurstLossDoesNotCutAndRisingRttDoes() {
		val live = LivePathEstimate(9000)
		assertEquals(9000, live.update(12.0, 4.0, false, 6000.0, 26.0))
		assertEquals(8100, live.update(12.0, 4.0, false, 6000.0, 48.0))
		assertTrue(live.estimateKbps >= 5000)
	}
	@Test fun v57ConsoleLimitedQuietVideoRecoversCautiously() {
		val live = LivePathEstimate(10000)
		assertEquals(9000, live.update(5.0, 0.0, false, 8000.0))
		repeat(12) { live.update(0.0, 0.0, false, 2500.0, null, 3000) }
		assertTrue(live.estimateKbps > 9000)
	}

	@Test fun v57UncorroboratedCellularFloorProbesWithinCaps() {
		val i = awayInputs(learned = 2000).copy(transport = AutoTransport.CELLULAR, radioFamily = "mobile-nsa", linkMbps = 4, qualityPriority = true)
		assertEquals(3000, BitrateAutoLogic.decide(i).kbps)
		assertEquals(2000, BitrateAutoLogic.decide(i.copy(history = hist(2000, loss = 8.0))).kbps)
		assertEquals(2000, BitrateAutoLogic.decide(i.copy(homeUploadMbps = 2.0)).kbps)
		assertEquals(2000, BitrateAutoLogic.decide(i.copy(linkMbps = 1)).kbps)
	}
	@Test fun v57NewIdentifiedRadioDoesNotInheritPriorAdvisoryPenalty() {
		val live = LivePathEstimate(8000)
		live.update(20.0, 12.0, true, 1000.0)
		live.handover(null, 6000, true)
		assertEquals(6000, live.estimateKbps)
		live.handover(3000, 6000, true)
		assertEquals(3000, live.estimateKbps)
	}
	@Test fun consoleLimitedBurstDoesNotTriggerFastAdvisoryRecovery() {
		val live = LivePathEstimate(10000)
		assertEquals(9000, live.update(5.0, 0.0, false, 8000.0))
		repeat(12) { live.update(0.0, 0.0, false, 5000.0, 3.0, 4500) }
		assertTrue(live.estimateKbps > 9000)
	}
    @Test fun singleAckSpikeDoesNotFreezeAdvisoryForever() {
        val live = LivePathEstimate(20000)
        live.update(0.0, 0.0, false, 16000.0, 2.0)
        assertEquals(18000, live.update(2.0, 0.0, false, 16000.0, 30.0))
        repeat(5) { assertEquals(18000, live.update(0.0, 0.0, false, 16000.0)) }
        repeat(12) { live.update(0.0, 0.0, false, 16000.0) }
        assertTrue(live.estimateKbps > 18000)
        repeat(8) { live.update(0.0, 0.0, false, 16000.0, 2.0) }
        assertTrue(live.estimateKbps > 18000)
    }
    @Test fun beta12ConsoleHistoryUsesIndependentKeys() {
        val a = BitrateAuto.consoleScope("test-console-a")
        val b = BitrateAuto.consoleScope("test-console-b")
        assertTrue(a != b)
        assertTrue(!a.contains("test-console-a"))
        assertEquals(a, BitrateAuto.scopeFromClassKey(BitrateAuto.awayHistoryKey("wifi", a)))
        assertTrue(BitrateAuto.awayHistoryKey("wifi", a) != BitrateAuto.awayHistoryKey("wifi", b))
    }
    @Test fun beta12LowRateProbeNeedsCleanEvidence() {
        assertEquals(4000, BitrateAutoLogic.learnAway(2000, 800, 0.0, 0, AutoVerdict.TOO_SHORT, 32, true, 0.0).first)
        assertEquals(2000, BitrateAutoLogic.learnAway(2000, 800, 0.0, 0, AutoVerdict.TOO_SHORT, 32, true, 5.0).first)
        assertEquals(2000, BitrateAutoLogic.learnAway(2000, 800, 25.0, 6, AutoVerdict.BAD, 32, true, 5.0).first)
        assertEquals(4000, BitrateAutoLogic.learnCellularSegment(2000, 2000, hist(2000, dur = 32, peak = 800), 800, 0))
    }

    @Test fun beta14SevereAwaySessionAndVerifiedRecovery() {
        assertEquals(4000, BitrateAutoLogic.learnAway(8000, 4459, 526.7, 39, AutoVerdict.BAD, 243, false, 41.45).first)
        val live = LivePathEstimate(8000)
        assertEquals(8000, live.update(12.0, 0.0, false, 6000.0, 24.0))
        repeat(12) { live.update(0.0, 0.0, false, 600.0, 24.0, 6000) }
        assertTrue(live.estimateKbps >= 8000)
    }

    @Test fun beta16MissingPreviouslyHealthyAckHoldsAdvisoryProbe() {
        val live = LivePathEstimate(8000)
        assertEquals(8000, live.update(5.0, 0.0, false, 5000.0, 30.0))
        repeat(12) { live.update(0.0, 0.0, false, 31.0, null, 3128) }
        assertTrue("missing ACK must not pin advisory recovery", live.estimateKbps >= 8000)
        repeat(8) { live.update(0.0, 0.0, false, 5000.0, 30.0, 6000) }
        assertTrue(live.estimateKbps > 7200)
    }
    @Test fun depressedAdvisoryRecoversWithFreshCleanEvidence() {
        val live = LivePathEstimate(4000)
        repeat(4) { live.update(10.0, 5.0, true, 1000.0, 25.0, 3000) }
        assertTrue(live.estimateKbps >= 2000)
        repeat(8) { live.update(0.0, 0.0, false, 300.0, 25.0, 3000) }
        assertTrue(live.estimateKbps > 2000)
    }

    @Test fun beta36TransientLossDoesNotTrapAdvisoryAtOneMegabit() {
        val live = LivePathEstimate(14280)
        assertEquals(14280, live.update(12.5, 0.0, false, 9000.0, 28.0, 13864))
        live.update(0.0, 0.0, false, 8000.0, 26.0, 12000)
        assertEquals(14280, live.update(6.818, 0.0, false, 7000.0, 27.0, 9782))
        repeat(40) { live.update(0.0, 0.0, false, 400.0, 26.0, 1500) }
        assertTrue("clean 26 ms path must recover well above the 1000 kbps trap", live.estimateKbps >= 8000)
        assertTrue(live.estimateKbps <= 14280)
    }

    @Test fun beta36StaticSceneReceivedBitrateDoesNotPoisonNextAutoRequest() {
        val quiet = hist(15000, dur = 180, loss = 0.0, lost = 0.0, peak = 480, rtt = 28)
        assertTrue(BitrateAutoLogic.uninformativeCleanHistory(quiet))
        val local = BitrateAutoLogic.decide(inputs(history = quiet))
        assertEquals(13000, local.kbps) // sustained 28 ms ACK median, not low payload
        val away = BitrateAutoLogic.decide(awayInputs(history = quiet, learned = 2000))
        assertEquals(10000, away.kbps)
        assertTrue(away.kbps >= 8000)
    }

    @Test fun beta36CleanAwayStartStaysInHealthyRemoteRange() {
        val first = BitrateAutoLogic.decide(awayInputs())
        assertTrue(first.kbps in 8000..15000 || first.kbps >= 15000)
        assertTrue(first.kbps >= 8000)
    }

    @Test fun beta43BerylPocketTvBogusWifiPhyDoesNotCapAutoAtTwoMegabit() {
        // Beryl First Sin log: away PS5, wifi, linkSpeed=6 Mbps, rssi=-44 dBm, freq=5540 MHz, no history.
        val away = AutoInputs(true, AutoTransport.WIFI, 6, -44, 5540, 1920, 1080, 60, null)
        val decision = BitrateAutoLogic.decide(away)
        assertEquals(10000, decision.kbps)
        assertTrue(decision.reason.contains("implausible") || decision.kbps >= 10000)
        val local = BitrateAutoLogic.decide(away.copy(away = false))
        assertEquals(20000, local.kbps)
        assertEquals(null, BitrateAutoLogic.credibleWifiLinkMbps(6, -44, 5540))
        assertEquals(866, BitrateAutoLogic.credibleWifiLinkMbps(866, -50, 5180))
        assertEquals(20, BitrateAutoLogic.credibleWifiLinkMbps(20, -78, 5180))
    }

    @Test fun beta43CollapsedTwoMegabitHistoryDoesNotPinNextAwayLaunch() {
        // Replay of Beryl CSV/log session summary: 55 s, requested 2000, peak 1004, avg loss 9.34%, 398 lost frames/min.
        val history = AutoHistory(2000, 55, 9.34, 398.2, 1004, 0)
        val next = BitrateAutoLogic.decide(AutoInputs(true, AutoTransport.WIFI, 6, -44, 5540, 1920, 1080, 60, history, learnedKbps = 2000))
        assertTrue("next launch must leave the 2000 kbps floor", next.kbps >= 10000)
        assertEquals(10000, next.kbps)
    }

    @Test fun beta43LiveAdvisoryOnCollapsedLaunchCannotExceedRequest() {
        val live = LivePathEstimate(2000)
        repeat(20) { live.update(0.0, 0.0, false, 700.0, 24.0, 1941) }
        assertEquals(2000, live.estimateKbps)
        val recovered = LivePathEstimate(18000)
        repeat(8) { recovered.update(0.0, 0.0, false, 11000.0, 24.0, 17000) }
        assertTrue(recovered.estimateKbps >= 18000)
    }

    @Test fun loadedRttTailHoldsAutoWithoutTreatingIdleOrMissingAckAsCongestion() {
        val h = AutoHistory(18000, 100, 0.0, 0.0, 15500, 2, 60, 2)
        val result = BitrateAutoLogic.decide(inputs(history = h).copy(lanRttTargetMs = 2))
        assertEquals(20000, result.kbps) // 2/60 is not a sustained loaded tail
        assertTrue(result.reason.contains("no significant congestion evidence"))
        val acc = SessionQualityAccumulator(18000, 0)
        acc.add(1000, 0.0, 15000.0, 0, 57.0)
        acc.add(2000, 0.0, 1000.0, 0, 57.0)
        acc.add(3000, 0.0, 15000.0, 0, null)
        acc.add(4000, 0.0, 15000.0, 0, 2.0)
        assertEquals(2, acc.toHistory().loadedAckSamples)
        assertEquals(1, acc.toHistory().loadedHighRttSamples)
    }
    @Test fun beta4912QualityOptInRequiresFreshLoadedEvidenceAndRespectsLimits() {
        val i = inputs(transport = AutoTransport.ETHERNET).copy(qualityPriority = true)
        assertEquals(20000, BitrateAutoLogic.decide(i).kbps)
        val clean = hist(20000, rtt = 2).copy(localProbeReady = true, loadedAckSamples = 60)
        assertEquals(22000, BitrateAutoLogic.decide(i.copy(history = clean)).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean, qualityPriority = false)).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean.copy(localProbeReady = false))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean.copy(loadedAckSamples = 0))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean.copy(loadedHighRttSamples = 1))).kbps)
        assertTrue(BitrateAutoLogic.decide(i.copy(history = clean.copy(rttMs = 12))).kbps < 20000)
        assertTrue(BitrateAutoLogic.decide(i.copy(history = clean.copy(avgLossPercent = 3.0))).kbps < 20000)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean.copy(durationSec = 20))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = clean.copy(peakMeasuredKbps = 1000))).kbps)
        assertEquals(20550, BitrateAutoLogic.decide(i.copy(history = clean, userCapKbps = 20550)).kbps)
        assertTrue(BitrateAutoLogic.decide(i.copy(transport = AutoTransport.WIFI, history = clean, linkMbps = 150, rssi = -72)).kbps <= 15000)
        assertTrue(BitrateAutoLogic.decide(inputs(h = 720)).kbps <= 15000)
    }

    @Test fun beta4912InvalidHistoryAndLegitimateLowerLearnedRates() {
        assertEquals(20000, BitrateAutoLogic.decide(inputs(history = hist(-1))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(inputs(history = hist(40000, loss = Double.NaN))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(inputs(history = hist(10000, peak = 1200, rtt = 2))).kbps)
        // Revision 4 deliberately supersedes the former clean 5 GHz lower-rate hold.
        assertEquals(20000, BitrateAutoLogic.decide(inputs(history = hist(3500, rtt = 2))).kbps)
        assertEquals(3500, BitrateAutoLogic.decide(inputs(freq = 2437, history = hist(3500, rtt = 2))).kbps)
        assertEquals(3500, BitrateAutoLogic.decide(inputs(history = hist(3500, rtt = 2)).copy(userCapKbps = 3500)).kbps)
        assertEquals(100000, BitrateAutoLogic.manualRequestKbps(100000, 100000))
        assertEquals(35000, BitrateAutoLogic.manualRequestKbps(45000, 35000))
    }

    @Test fun beta4912HigherQualityEvidenceCannotCrossNetworks() {
        val clean = hist(20000, rtt = 2).copy(localProbeReady = true, loadedAckSamples = 70, probeNetworkHandle = 123L)
        val i = inputs(transport = AutoTransport.ETHERNET).copy(qualityPriority = true)
        assertEquals(22000, BitrateAutoLogic.decide(i.copy(history =
            BitrateAutoLogic.localHistoryForNetwork(clean, 123L, true))).kbps)
        for(h in listOf(BitrateAutoLogic.localHistoryForNetwork(clean, 456L, true),
            BitrateAutoLogic.localHistoryForNetwork(clean, null, true),
            BitrateAutoLogic.localHistoryForNetwork(clean, 123L, false))) {
            assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h)).kbps)
        }
    }


    @org.junit.Test fun uniqueAckCounterAndLegacyFallback() {
        val gate = AckSampleGate()
        org.junit.Assert.assertTrue(gate.observe(2600, 10, 100))
        org.junit.Assert.assertFalse(gate.observe(2600, 10, 101))
        org.junit.Assert.assertTrue(gate.observe(2700, 13, 101))
        org.junit.Assert.assertFalse(gate.observe(0, 14, 102))
        org.junit.Assert.assertFalse(gate.observe(2700, 14, 102))
        org.junit.Assert.assertFalse(gate.observe(0, 0, 0))
        org.junit.Assert.assertTrue(gate.observe(2000, 1, 103))
        val legacy = AckSampleGate()
        org.junit.Assert.assertTrue(legacy.observe(2000, null, 100))
        org.junit.Assert.assertFalse(legacy.observe(2000, null, 100))
    }

    @org.junit.Test fun unavailableAndSampledAckSummary() {
        val a = SessionQualityAccumulator(20000, 0)
        a.add(1000, 0.0, 15000.0, 0, null)
        org.junit.Assert.assertNull(a.recentAckMedianMs)
        a.add(2000, 0.0, 15000.0, 0, 2.47)
        a.add(3000, 0.0, 15000.0, 0, 3.53)
        org.junit.Assert.assertEquals(2, a.freshAckCount)
        org.junit.Assert.assertEquals(3.0, a.recentAckMedianMs!!, 0.001)
        org.junit.Assert.assertEquals(3.53, a.sampledAckPeakMs!!, 0.001)
    }
    @Test fun explicitManualBeatsPendingAutoTuneAndPreservesManualCap() {
        assertEquals(null, BitrateAutoLogic.pendingAutoTune(15000, 10000))
        assertEquals(10000, BitrateAutoLogic.pendingAutoTune(null, 10000))
        assertEquals(15000, BitrateAutoLogic.manualRequestKbps(15000, 50000))
        assertEquals(10000, BitrateAutoLogic.manualRequestKbps(15000, 10000))
    }

    @Test fun cleanLocal5GhzCannotGetStuckAtTwoMegabits() {
        val i = inputs(history = hist(2000, rtt = 3))
        assertEquals(20000, BitrateAutoLogic.decide(i).kbps)
        assertEquals(10000, BitrateAutoLogic.localAutoRequest(i, 2000))
        assertEquals(15000, BitrateAutoLogic.localAutoRequest(i, 15000))
        assertEquals(20000, BitrateAutoLogic.localAutoRequest(i, 40000))
        assertEquals(10000, BitrateAutoLogic.localAutoRequest(i.copy(linkMbps = 20, rssi = -78), 2000))
        assertEquals(10000, BitrateAutoLogic.localAutoRequest(i.copy(history = null), 2000))
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = hist(20000, rtt = 3))).kbps)
    }

    @Test fun cleanLocalFloorRespectsLossBandAndExplicitCeiling() {
        val i = inputs(history = hist(2000, rtt = 3))
        assertEquals(5000, BitrateAutoLogic.localAutoRequest(i.copy(userCapKbps = 5000), 2000))
        assertEquals(2000, BitrateAutoLogic.localAutoRequest(i.copy(history = hist(2000, loss = 3.0)), 2000))
        assertEquals(2000, BitrateAutoLogic.localAutoRequest(i.copy(history = hist(2000, lost = 35.0)), 2000))
        assertEquals(2000, BitrateAutoLogic.localAutoRequest(i.copy(freqMhz = 2437), 2000))
        assertEquals(2000, BitrateAutoLogic.localAutoRequest(i.copy(freqMhz = null), 2000))
        assertEquals(0, BitrateAutoLogic.cleanLocalWifiFloor(i.copy(away = true)))
        assertEquals(2000, BitrateAutoLogic.manualRequestKbps(2000, 20000))
    }

    @Test fun beta4922PocketTvVbrCannotHoldAutoAtTenMegabits() {
        val h = hist(10000, dur = 128, peak = 7415, rtt = 2)
        val i = inputs(link = 960, rssi = -41, freq = 5320, history = h)
        assertEquals(20000, BitrateAutoLogic.decide(i).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(peakMeasuredKbps = 800))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(level = 20000, peakMeasuredKbps = 3800))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(i.copy(qualityPriority = true)).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(i.copy(freqMhz = 6115, qualityPriority = true)).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = null)).kbps)
        assertEquals(15000, BitrateAutoLogic.decide(i.copy(userCapKbps = 15000)).kbps)
        assertEquals(25000, BitrateAutoLogic.decide(i.copy(qualityPriority = true, userCapKbps = 25000)).kbps)
        assertEquals(15000, BitrateAutoLogic.manualRequestKbps(15000, 30000))
    }

    @Test fun beta4922HighBandBackoffNeedsRealImpairmentNotPayloadOrSingleSpike() {
        val h = hist(20000, dur = 128, peak = 1000, rtt = 2)
        val i = inputs(history = h)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(loadedAckSamples = 60, loadedHighRttSamples = 1))).kbps)
        assertEquals(17000, BitrateAutoLogic.decide(i.copy(history = h.copy(loadedAckSamples = 60, loadedHighRttSamples = 6))).kbps)
        assertEquals(17000, BitrateAutoLogic.decide(i.copy(history = h.copy(rttMs = 12))).kbps)
        assertEquals(15000, BitrateAutoLogic.decide(i.copy(history = h.copy(avgLossPercent = 1.0))).kbps)
        assertEquals(15000, BitrateAutoLogic.decide(i.copy(history = h.copy(lostFramesPerMin = 10.0))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(i.copy(history = h.copy(level = 15000))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(i.copy(qualityPriority = true, history = h.copy(level = 10000))).kbps)
        assertTrue(BitrateAutoLogic.decide(i.copy(qualityPriority = true, linkMbps = 150, rssi = -72)).kbps <= 15000)
    }
}
