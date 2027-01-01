// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

/** Request-only ladder; STREAMINFO/decoder dimensions remain authoritative. */
internal class AwayResolutionLadder(private val ceilingHeight: Int, private val safeKbps: Int) {
    data class Request(val height: Int, val kbps: Int, val reason: String)
    private val heights = listOf(540, 720, 1080).filter { it <= ceilingHeight }
    private var badSince: Long? = null
    private var goodSince: Long? = null
    private var lastAt: Long? = null
    private var upAfter = 0L
    private var lastProbeAt: Long? = null
    private var baselineRtt: Double? = null
    fun clearWindow() { badSince = null; goodSince = null; lastAt = null }
    private fun budget(height: Int) = minOf(safeKbps, when(height) { 540 -> 4000; 720 -> 7000; else -> 10000 })
    fun observe(now: Long, requestedHeight: Int, deliveredKbps: Double?, loss: Double?, rtt: Double?,
        advisoryKbps: Int?, allowed: Boolean): Request? {
        val index = heights.indexOf(requestedHeight)
        val validLoss = loss?.takeIf { it.isFinite() && it in 0.0..100.0 }
        val validRtt = rtt?.takeIf { it.isFinite() && it > 0 }
        val validRate = deliveredKbps?.takeIf { it.isFinite() && it >= 0 }
        if(!allowed || index < 0 || (validLoss == null && validRtt == null) ||
            lastAt?.let { now <= it || now - it > 2000 } == true) {
            clearWindow(); return null
        }
        lastAt = now
        val base = baselineRtt
        val spike = validRtt != null && (validRtt >= 100 || (base != null && validRtt > maxOf(base + 25, base * 1.7)))
        // Low-motion/static pictures alone cannot prove congestion.
        val bad = (validLoss != null && validLoss >= 2.0) || spike
        val goodRtt = validRtt != null && validRtt < 85 && (base == null || validRtt <= maxOf(base + 15, base * 1.35))
        if(!bad && validLoss != null && validLoss < 0.8 && goodRtt && validRtt != null)
            baselineRtt = if(base == null) validRtt else minOf(base * .95 + validRtt * .05, validRtt)
        val canProbe = index < heights.lastIndex && validRate != null &&
            (validRate >= budget(requestedHeight) * .65 ||
                (validRate >= 500 && (advisoryKbps ?: 0) >= budget(heights[index+1])))
        val good = !bad && validLoss != null && validLoss < .8 && goodRtt && canProbe && now >= upAfter
        if(bad) {
            goodSince = null
            if(badSince == null) badSince = now
            if(index > 0 && now - badSince!! >= 2000) {
                val next = heights[index-1]
                if(lastProbeAt?.let { now - it < 30000 } == true) upAfter = now + 15000
                clearWindow()
                return Request(next, budget(next), "sustained loss/RTT")
            }
        } else {
            badSince = null
            if(good) {
                if(goodSince == null) goodSince = now
                if(now - goodSince!! >= 5000) {
                    val next = heights[index+1]
                    lastProbeAt = now
                    clearWindow()
                    return Request(next, budget(next), "stable delivered rate, loss and ACK RTT; upward trial")
                }
            } else goodSince = null
        }
        return null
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
