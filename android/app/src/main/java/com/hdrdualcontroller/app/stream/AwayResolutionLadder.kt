// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

/** Request-only ladder; STREAMINFO/decoder dimensions remain authoritative. */
internal class AwayResolutionLadder(private val ceilingHeight: Int, private val safeKbps: Int, floorHeight: Int = 540) {
    companion object {
        val supportedHeights = listOf(360, 540, 720, 1080)
        fun effectiveFloor(ceiling: Int, floor: Int): Int =
            minOf(ceiling, floor.takeIf { it in supportedHeights } ?: 540)
    }
    data class Request(val height: Int, val kbps: Int, val reason: String)
    val effectiveFloor = AwayResolutionLadder.effectiveFloor(ceilingHeight, floorHeight)
    private val heights = supportedHeights.filter { it in effectiveFloor..ceilingHeight }
    private var badSince: Long? = null
    private var goodSince: Long? = null
    private var lastAt: Long? = null
    private var upAfter = 0L
    private var lastProbeAt: Long? = null
    private var baselineRtt: Double? = null
    private var baselineRate: Double? = null
    private val bursts = java.util.ArrayDeque<Long>()
    fun clearWindow() { badSince = null; goodSince = null; lastAt = null; bursts.clear() }
    private fun budget(height: Int) = minOf(safeKbps, when(height) { 360 -> 2000; 540 -> 4000; 720 -> 6000; else -> 10000 })
    private fun reducedBudget(height: Int, delivered: Double?, advisory: Int?): Int =
        minOf(budget(height),
            delivered?.takeIf { it.isFinite() && it >= 500 }?.let { (it * 1.2).toInt().coerceAtLeast(2000) } ?: advisory?.takeIf { it > 0 } ?: Int.MAX_VALUE)
            .coerceAtLeast(minOf(2000, safeKbps))
    fun transportFailure(height: Int, kbps: Int, delivered: Double?, advisory: Int?): Request? {
        val index = heights.indexOf(height)
        if(index < 0) return null
        val next = heights[maxOf(0, index - 1)]
        val target = minOf(reducedBudget(next, delivered, advisory), (kbps * .75).toInt().coerceAtLeast(minOf(2000, safeKbps)))
        clearWindow()
        return if(next < height || target < kbps) Request(next, target, "transport recovery") else null
    }
    fun observe(now: Long, requestedHeight: Int, deliveredKbps: Double?, loss: Double?, rtt: Double?,
        advisoryKbps: Int?, allowed: Boolean, currentRequestedKbps: Int = budget(requestedHeight), lostFramesPerSecond: Double? = null): Request? {
        val index = heights.indexOf(requestedHeight)
        val validLoss = loss?.takeIf { it.isFinite() && it in 0.0..100.0 }
        val validRtt = rtt?.takeIf { it.isFinite() && it > 0 }
        val validRate = deliveredKbps?.takeIf { it.isFinite() && it >= 0 }
        if(!allowed || index < 0 || (validLoss == null && validRtt == null && lostFramesPerSecond == null) ||
            lastAt?.let { now <= it || now - it > 2000 } == true) {
            clearWindow(); return null
        }
        lastAt = now
        val base = baselineRtt
        val spike = validRtt != null && (validRtt >= 100 || (base != null && validRtt > maxOf(base + 25, base * 1.7)))
        // Low-motion/static pictures alone cannot prove congestion.
        val collapse = validRate != null && baselineRate?.let { validRate < it * .45 } == true &&
            ((validLoss ?: 0.0) >= .8 || (validRtt != null && base != null && validRtt > base + 8))
        val bad = (validLoss != null && validLoss >= 2.0) || spike || collapse || (lostFramesPerSecond ?: 0.0) >= 1.0
        val goodRtt = validRtt != null && validRtt < 85 && (base == null || validRtt <= maxOf(base + 15, base * 1.35))
        if(!bad && validLoss != null && validLoss < 0.8 && goodRtt && validRtt != null)
            baselineRtt = if(base == null) validRtt else minOf(base * .95 + validRtt * .05, validRtt)
        if(!bad && goodRtt && validLoss != null && validLoss < .8 && validRate != null && validRate >= 500)
            baselineRate = maxOf(validRate, (baselineRate ?: validRate) * .95)
        val nextHeight = heights[minOf(index + 1, heights.lastIndex)]
        val canProbe = (index < heights.lastIndex || currentRequestedKbps < budget(requestedHeight)) && validRate != null &&
            (validRate >= currentRequestedKbps * .65 ||
                (validRate >= 500 && (advisoryKbps ?: 0) >= budget(nextHeight)))
        val good = !bad && validLoss != null && validLoss < .8 && goodRtt && canProbe && now >= upAfter
        if(bad) {
            goodSince = null
            while(bursts.isNotEmpty() && now - bursts.first > 20000) bursts.removeFirst()
            if(badSince == null) {
                badSince = now
                if(bursts.isEmpty() || now - bursts.last >= 2000) bursts.addLast(now)
            }
            val repeated = bursts.size >= 2
            val next = heights[maxOf(0, index-1)]
            val representative = if(repeated) maxOf(validRate ?: 0.0, (baselineRate ?: 0.0) * .9).takeIf { it >= 500 } else validRate
            val target = minOf(reducedBudget(next, representative, advisoryKbps), (currentRequestedKbps * .9).toInt().coerceAtLeast(minOf(2000, safeKbps)))
            if((now - badSince!! >= 2000 || repeated) && (index > 0 || target < currentRequestedKbps)) {
                if(repeated || lastProbeAt?.let { now - it < 30000 } == true) upAfter = now + 15000
                clearWindow()
                return Request(next, minOf(target, currentRequestedKbps), if(repeated) "repeated loss/assembly bursts" else "sustained loss/RTT or corroborated rate collapse")
            }
        } else {
            badSince = null
            if(good) {
                if(goodSince == null) goodSince = now
                if(now - goodSince!! >= 15000) {
                    val next = nextHeight
                    val target = minOf(budget(next), maxOf(currentRequestedKbps + 500, (currentRequestedKbps * 1.2).toInt()))
                    lastProbeAt = now
                    clearWindow()
                    return Request(next, target, "stable delivered rate, loss and ACK RTT; upward trial")
                }
            } else goodSince = null
        }
        return null
    }
}

/** Main-thread, bounded recovery episode. A started attempt can finish after the window. */
internal class AwayRetryWindow {
    private var started: Long? = null
    private var firstAttempt = false
    val active: Boolean get() = started != null
    fun begin(now: Long) { if(started == null) started = now }
    fun canRetry(now: Long): Boolean = started?.let { !firstAttempt || now - it in 0L until 30000L } == true
    fun markAttemptStarted(now: Long) { if(started != null && !firstAttempt) { started = now; firstAttempt = true } }
    fun clear() { started = null; firstAttempt = false }
    companion object {
        // Mirrors the existing native QuitReason enum. Explicit stop/shutdown, version and registration errors never retry.
        fun transientQuit(reason: Int, recovering: Boolean): Boolean =
            reason in 10..11 || (recovering && reason in listOf(2,3,4,5,7,8,9))
    }
}

/** Identical snapshots do not count as fresh measurements. */
internal class AwayTelemetryFreshness {
    private var start: Long? = null
    private var packets: Long? = null
    private var video: Long? = null
    private var decoded: Long? = null
    private var packetAt = 0L; private var videoAt = 0L; private var decodeAt = 0L
    private var ackSequence: Long? = null
    private var previousRtt: Double? = null
    private var rttVariation: Double? = null
    private var pcmCount: Long? = null
    private var pcmAt = 0L
    fun reset() { start = null; packets = null; video = null; decoded = null; ackSequence = null; previousRtt = null; rttVariation = null; pcmCount = null; pcmAt = 0 }
    data class State(val packets: Boolean, val video: Boolean, val decode: Boolean, val rtt: Boolean, val variation: Double?, val expired: Boolean, val pcmFresh: Boolean)
    fun observe(now: Long, packetTotal: Long?, videoBytes: Long?, decodedTotal: Long?, ack: Long?, ageMs: Long?, rttMs: Double?, pcmSamples: Long? = null): State {
        if(start == null || (packets != null && packetTotal != null && packetTotal < packets!!) ||
            (video != null && videoBytes != null && videoBytes < video!!) ||
            (decoded != null && decodedTotal != null && decodedTotal < decoded!!)) {
            reset(); start = now; packetAt = now; videoAt = now; decodeAt = now
        }
        if(packetTotal != null && packetTotal != packets) { packets = packetTotal; packetAt = now }
        if(videoBytes != null && videoBytes != video) { video = videoBytes; videoAt = now }
        if(decodedTotal != null && decodedTotal != decoded) { decoded = decodedTotal; decodeAt = now }
        val rttFresh = ageMs != null && ageMs in 0L until 2000L && rttMs != null && rttMs > 0
        if(rttFresh && ack != null && ack > 0 && ack != ackSequence) {
            rttVariation = previousRtt?.let { kotlin.math.abs(rttMs!! - it) }
            previousRtt = rttMs; ackSequence = ack
        }
        if(pcmSamples != null && pcmSamples > 0 && pcmSamples != pcmCount) { pcmCount = pcmSamples; pcmAt = now }
        return State(packetTotal != null && now - packetAt < 2000,
            videoBytes != null && now - videoAt < 2000, decodedTotal != null && now - decodeAt < 2000,
            rttFresh, rttVariation.takeIf { rttFresh }, now - start!! >= 2000, pcmSamples != null && pcmSamples > 0 && now - pcmAt < 2000)
    }
}
