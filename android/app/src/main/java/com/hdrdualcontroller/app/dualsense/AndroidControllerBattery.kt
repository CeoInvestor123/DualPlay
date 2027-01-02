package com.hdrdualcontroller.app.dualsense

import android.hardware.BatteryState
import android.view.InputDevice
import kotlin.math.roundToInt

internal object AndroidControllerBattery {
    data class Reading(val percent: Int, val charging: Boolean)
    fun from(device: InputDevice?): Reading? = runCatching {
        val state = device?.batteryState ?: return null
        val capacity = state.capacity
        if (!state.isPresent || !capacity.isFinite() || capacity !in 0f..1f) return null
        Reading((capacity * 100f).roundToInt(),
            state.status == BatteryState.STATUS_CHARGING || state.status == BatteryState.STATUS_FULL)
    }.getOrNull()
}
