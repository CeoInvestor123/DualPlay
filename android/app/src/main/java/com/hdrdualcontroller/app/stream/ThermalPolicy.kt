package com.hdrdualcontroller.app.stream

/** Android throttling severity, not a measured temperature. Unknown must never qualify a high-rate probe. */
enum class ThermalLevel(val code: Int) {
    UNKNOWN(-1), NORMAL(0), LIGHT(1), MODERATE(2), SEVERE(3), CRITICAL(4), EMERGENCY(5), SHUTDOWN(6);
    companion object {
        fun fromCode(code: Int) = values().firstOrNull { it.code == code } ?: UNKNOWN
    }
}
enum class StreamDeviceClass { TV, HANDHELD, UNKNOWN }

data class ThermalSnapshot(
    val current: ThermalLevel = ThermalLevel.UNKNOWN,
    val peak: ThermalLevel = ThermalLevel.UNKNOWN,
    val monitored: Boolean = false
) {
    fun observed(level: ThermalLevel) = copy(current = level,
        peak = if(level.code > peak.code) level else peak, monitored = monitored && level != ThermalLevel.UNKNOWN)
    val label: String get() = if(monitored) current.name.lowercase() else "unmonitored (${current.name.lowercase()})"
}

object ThermalPolicy {
    fun qualityCeiling(device: StreamDeviceClass): Int = when(device) {
        StreamDeviceClass.TV -> 40000
        StreamDeviceClass.HANDHELD -> 50000
        StreamDeviceClass.UNKNOWN -> 30000
    }

    /** Auto launch/advisory budget and experimental high-manual protection; never modify saved preferences or fabricate congestion feedback. */
    fun capKbps(level: ThermalLevel, device: StreamDeviceClass): Int = when(level) {
        ThermalLevel.UNKNOWN -> 30000
        ThermalLevel.NORMAL -> BitrateAutoLogic.MAX_KBPS
        ThermalLevel.LIGHT -> if(device == StreamDeviceClass.HANDHELD) 30000 else 20000
        ThermalLevel.MODERATE -> if(device == StreamDeviceClass.HANDHELD) 20000 else 15000
        ThermalLevel.SEVERE -> if(device == StreamDeviceClass.HANDHELD) 12000 else 10000
        else -> 8000
    }
    fun bypassFsr(level: ThermalLevel) = level.code >= ThermalLevel.MODERATE.code
    fun stopStream(level: ThermalLevel) = level.code >= ThermalLevel.CRITICAL.code
    fun allowsHighProbe(snapshot: ThermalSnapshot) = snapshot.monitored &&
        snapshot.current == ThermalLevel.NORMAL && snapshot.peak == ThermalLevel.NORMAL
}

/** Sustained simultaneous RTT/decode pressure, not a diagnosis of overheating. */
class StreamProcessingPressure {
    private var consecutive = 0
    var sustained = false
        private set
    fun sample(active: Boolean, rttMs: Double?, decodeMs: Double?, away: Boolean = false): Boolean {
        if(sustained) return false
        val pressure = if(away) decodeMs != null && decodeMs.isFinite() && decodeMs >= 16.0
            else rttMs != null && rttMs.isFinite() && rttMs >= 12.0 &&
                decodeMs != null && decodeMs.isFinite() && decodeMs >= 4.5
        consecutive = if(active && pressure) consecutive + 1 else 0
        if(consecutive < 5) return false
        sustained = true
        return true
    }
}
