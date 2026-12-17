package com.hdrdualcontroller.app.stream

/** Local-only path classification. Network handles are used in memory, never exported. */
internal class HandoverWindow {
    var generation = 0
        private set
    private var transitionMs: Long? = null
    private var clean = 0
    fun changed(nowMs: Long) {
        generation++
        transitionMs = nowMs
        clean = 0
    }
    fun settling(nowMs: Long, samePath: Boolean, loss: Double, lostFps: Double, payload: Double?): Boolean {
        val start = transitionMs ?: return false
        val age = nowMs - start
        if(samePath && loss < 0.5 && lostFps < 0.5 && (payload ?: 0.0) > 0) clean++ else clean = 0
        // Exclude mixed samples and allow a few clean intervals to establish the new path.
        // A sustained impairment must eventually count against the destination path.
        if(samePath && (age >= 10000 || (age >= 3000 && clean >= 2))) {
            transitionMs = null
            return true // the interval ending at this boundary is still excluded
        }
        return true
    }
    companion object {
        fun radioCode(family: String?) = when(family) {
            "wifi" -> 1
            "mobile" -> 2
            "mobile-lte" -> 3
            "mobile-nsa" -> 4
            "mobile-nr" -> 5
            "ethernet" -> 6
            else -> 0
        }
    }
}
