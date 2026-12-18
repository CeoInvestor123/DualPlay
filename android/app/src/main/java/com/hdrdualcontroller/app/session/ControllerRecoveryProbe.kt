package com.hdrdualcontroller.app.session

/** Focus alone is never proof. An idle controller is not a failure, either.
 * The short isolation window allows Android input without HID control traffic.
 */
internal class ControllerRecoveryProbe {
    @Volatile private var started = -1L
    private var route: Route? = null
    private var androidConfirmedAt = -1L
    enum class Route { ANDROID, HID }
    val conservative: Boolean get() = started >= 0L

    @Synchronized fun begin(now: Long) { started = now; route = null; androidConfirmedAt = -1L }
    fun isolating(now: Long): Boolean = started.let { it >= 0L && now - it < 2500L }
    @Synchronized fun canBridge(now: Long): Boolean = conservative && !isolating(now) && route != Route.ANDROID
    // Keep recovery routing intact, but allow faster event delivery after real Android input settles.
    @Synchronized fun analogConservative(now: Long): Boolean =
        conservative && (androidConfirmedAt < 0L || now - androidConfirmedAt < 2500L)
    /** Only a meaningful input transition, not a cached/neutral sample, is evidence. */
    @Synchronized fun observe(source: Route, meaningful: Boolean, now: Long): Boolean {
        if (!conservative || !meaningful || (source == Route.HID && isolating(now))) return false
        if (route == source || (route == Route.ANDROID && source == Route.HID)) return false
        route = source
        if (source == Route.ANDROID) androidConfirmedAt = now
        return true
    }
}
