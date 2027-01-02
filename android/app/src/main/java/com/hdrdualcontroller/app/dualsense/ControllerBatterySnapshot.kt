package com.hdrdualcontroller.app.dualsense

internal object ControllerBatterySnapshot {
    private data class Snapshot(val status: DualSenseStatusParser.Status, val at: Long)
    private val readings = object : LinkedHashMap<String, Snapshot>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Snapshot>?): Boolean = size > 16
    }
    const val TTL_NS = 3_000_000_000L
    @Synchronized fun record(controller: String, transport: String, status: DualSenseStatusParser.Status, now: Long = System.nanoTime()) {
        readings["$controller:$transport"] = Snapshot(status, now)
    }
    @Synchronized fun current(controller: String, transport: String, now: Long = System.nanoTime()): DualSenseStatusParser.Status? =
        readings["$controller:$transport"]?.takeIf { now >= it.at && now - it.at <= TTL_NS }?.status
    @Synchronized fun invalidate(controller: String) {
        readings.keys.removeAll { it.startsWith("$controller:") }
    }
}
