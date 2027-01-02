package com.hdrdualcontroller.app.dualsense

/** Gameplay extras only; independent of the Android input and HD output workers. */
internal class ExtrasFallbackPolicy {
    private var transport = ""
    private var lastPassiveMs = 0L
    private var nextRequestMs = 0L
    private var source = ""

    fun selectTransport(value: String, now: Long) {
        if (transport == value) return
        transport = value
        lastPassiveMs = now
        nextRequestMs = now + if (value == "Bluetooth") PASSIVE_GRACE_MS else 0L
        source = ""
    }

    fun reset() { transport = ""; source = "" }

    fun notePassive(now: Long) { lastPassiveMs = now }

    fun requestDue(now: Long): Boolean {
        if (transport != "Bluetooth" && transport != "USB") return false
        if (transport == "Bluetooth" && now - lastPassiveMs < PASSIVE_GRACE_MS) return false
        if (now < nextRequestMs) return false
        nextRequestMs = now + REQUEST_INTERVAL_MS
        return true
    }

    fun sourceChanged(value: String): Boolean {
        if (source == value) return false
        source = value
        return true
    }

    companion object {
        const val PASSIVE_GRACE_MS = 1000L
        const val REQUEST_INTERVAL_MS = 200L
        const val REQUEST_TIMEOUT_MS = 150L

        fun headsetOnly(status: DualSenseStatusParser.Status?, previous: DualSenseStatusParser.Status?) =
            status?.copy(
                batteryLevel = previous?.batteryLevel ?: 15,
                batteryPercent = previous?.batteryPercent,
                charge = previous?.charge ?: DualSenseStatusParser.Charge.UNKNOWN,
                rawStatus0 = previous?.rawStatus0 ?: 0
            )

        /** Strictly the extras mask, not a full ControllerState or touchpad snapshot. */
        fun buttons(report: ByteArray?, id: Int): Int? = DualSenseEdge.parse(report, id)
    }
}
