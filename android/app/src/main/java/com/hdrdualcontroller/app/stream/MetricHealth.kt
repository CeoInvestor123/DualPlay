package com.hdrdualcontroller.app.stream

/** Heuristic UI ratings only, never fed back to networking or input. Unknown and idle are not poor. */
enum class MetricHealth {
    UNKNOWN, GOOD, FAIR, POOR;
    fun label() = when(this) { UNKNOWN -> "Unrated"; GOOD -> "Good"; FAIR -> "Average"; POOR -> "Poor" }

    companion object {
        private fun valid(v: Double?) = v != null && v.isFinite() && v >= 0
        fun lower(v: Double?, good: Double, fair: Double): MetricHealth {
            if(v == null || !valid(v)) return UNKNOWN
            return when { v <= good -> GOOD; v <= fair -> FAIR; else -> POOR }
        }
        fun higher(v: Double?, good: Double, fair: Double): MetricHealth {
            if(v == null || !valid(v)) return UNKNOWN
            return when { v >= good -> GOOD; v >= fair -> FAIR; else -> POOR }
        }
        fun rtt(v: Double?, away: Boolean) = lower(v?.takeIf { it > 0 }, if(away) 35.0 else 8.0, if(away) 75.0 else 25.0)
        fun loss(v: Double?) = lower(v, 0.5, 2.0)
        fun fps(v: Double?, target: Int) = higher(v, target * 0.95, target * 0.75)
        // Android event rates are not physical HID polling rates. Require active sampling.
        fun controllerRate(v: Double?, samples: Int, transport: String, edge: Boolean, activeMotion: Boolean = true): MetricHealth {
            if(!activeMotion || samples < 30 || transport == "Unknown (multiple connections)") return UNKNOWN
            val usb = transport == "USB"
            return higher(v, if(usb && edge) 90.0 else 60.0, if(usb && edge) 45.0 else 30.0)
        }
        fun gap(v: Double?, rate: Double?, samples: Int): MetricHealth =
            if(samples < 30 || rate == null || !valid(rate) || rate <= 0 || !valid(v)) UNKNOWN else lower(v, 3 * 1000 / rate, 8 * 1000 / rate)
        fun jitter(v: Double?, rate: Double?, samples: Int): MetricHealth =
            if(samples < 30 || rate == null || !valid(rate) || rate <= 0 || !valid(v)) UNKNOWN else lower(v, 0.25 * 1000 / rate, 0.75 * 1000 / rate)
        fun battery(percent: Int?): MetricHealth = higher(percent?.toDouble(), 30.0, 15.0)
        fun bitrate(v: Double?, requested: Int, fps: Double?, target: Int, loss: Double?): MetricHealth {
            if(v == null || fps == null || loss == null || !valid(v) || !valid(fps) || !valid(loss) || requested <= 0) return UNKNOWN
            if(loss > 2 || fps < target * 0.75) return POOR
            if(loss > 0.5 || fps < target * 0.95) return FAIR
            return if(v >= requested * 0.7) GOOD else UNKNOWN // low-motion scene is not capacity evidence
        }
    }
}

/** Two consecutive classifications required for a changed rating; unknown stays immediate. */
class MetricHealthWindow {
    private data class Entry(val displayed: MetricHealth, val candidate: MetricHealth, val count: Int)
    private val entries = mutableMapOf<String, Entry>()
    fun clear() = entries.clear()
    fun update(key: String, next: MetricHealth): MetricHealth {
        val old = entries[key]
        val current = when {
            next == MetricHealth.UNKNOWN || old == null || old.displayed == MetricHealth.UNKNOWN -> Entry(next,next,0)
            next == old.displayed -> Entry(next,next,0)
            next == old.candidate && old.count >= 1 -> Entry(next,next,0)
            else -> Entry(old.displayed,next,1)
        }
        entries[key] = current
        return current.displayed
    }
}
