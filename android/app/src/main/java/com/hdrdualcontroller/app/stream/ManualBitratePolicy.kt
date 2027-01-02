package com.hdrdualcontroller.app.stream

/** Manual requests remain separate from Auto learning and from console-controlled delivered bitrate. */
object ManualBitratePolicy {
    val qualityPresetsKbps = listOf(17000, 29000, 58000, 92000)
    private const val HIGH_KBPS = 50000

    fun requiresWarning(kbps: Int?) = kbps != null && kbps > HIGH_KBPS

    /** Only an explicitly confirmed high selection may expand the saved Home manual maximum. */
    fun confirmedHomeMaximum(current: Int, requested: Int): Int =
        if(requiresWarning(requested)) maxOf(current, requested).coerceAtMost(BitrateAutoLogic.MAX_KBPS) else current

    /** Protect experimental high-rate requests without changing normal manual choices or saved preferences. */
    fun launchLimit(requested: Int, pathMaximum: Int, thermal: ThermalLevel, device: StreamDeviceClass): Int =
        if(requiresWarning(requested)) minOf(pathMaximum, ThermalPolicy.capKbps(thermal, device)) else pathMaximum

    fun mayStart(requested: Int, thermal: ThermalSnapshot): Boolean =
        !ThermalPolicy.stopStream(thermal.current) &&
            (!requiresWarning(requested) || (thermal.monitored && thermal.current == ThermalLevel.NORMAL))

    /** No verified in-session encoder command: stop an experimental high-rate session on severe heat
     * or lost thermal monitoring; standard streams retain the critical-only stop policy. */
    fun mustStop(requested: Int, thermal: ThermalSnapshot): Boolean =
        ThermalPolicy.stopStream(thermal.current) ||
            (requiresWarning(requested) && (!thermal.monitored || thermal.current == ThermalLevel.UNKNOWN ||
                thermal.current.code >= ThermalLevel.SEVERE.code))

    fun warning(kbps: Int, homeMaximum: Int): String {
        val cap = confirmedHomeMaximum(homeMaximum, kbps)
        return "Experimental ${kbps / 1000} Mbps manual request. Actual bitrate is console-controlled. " +
            "High rates can cause heat, stutter or reboots. Use adequate cooling; start with a lower rate. " +
            "Thermal protection lowers a warm or unknown startup request and stops a high-rate stream on severe heat or lost monitoring. " +
            (if(cap > homeMaximum) "Confirming also raises the Home manual maximum to ${cap / 1000} Mbps. " else "") +
            "Away maximum is unchanged. Applies on the next stream."
    }
}
