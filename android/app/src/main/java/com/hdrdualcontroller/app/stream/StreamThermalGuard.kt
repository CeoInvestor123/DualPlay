package com.hdrdualcontroller.app.stream

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.PowerManager

/** One listener per stream; dispatch on the main executor, no per-frame polling. */
class StreamThermalGuard(context: Context, private val changed: (ThermalSnapshot) -> Unit) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(PowerManager::class.java)
    private var generation = 0L
    private var listener: PowerManager.OnThermalStatusChangedListener? = null
    @Volatile var snapshot = ThermalSnapshot()
        private set

    fun start(): ThermalSnapshot {
        stop()
        snapshot = ThermalSnapshot().observed(readLevel(app))
        val power = manager ?: return snapshot
        val token = generation
        val callback = PowerManager.OnThermalStatusChangedListener { status ->
            if(listener != null && token == generation) {
                val next = snapshot.observed(ThermalLevel.fromCode(status))
                if(next != snapshot) {
                    snapshot = next
                    changed(next)
                }
            }
        }
        listener = callback
        if(runCatching { power.addThermalStatusListener(app.mainExecutor, callback) }.isSuccess) {
            snapshot = snapshot.copy(monitored = true).observed(readLevel(app))
        } else {
            listener = null
        }
        return snapshot
    }

    fun stop() {
        generation++
        val old = listener
        listener = null
        if(old != null) runCatching { manager?.removeThermalStatusListener(old) }
    }

    companion object {
        fun readLevel(context: Context): ThermalLevel = runCatching {
            val power = context.getSystemService(PowerManager::class.java) ?: return ThermalLevel.UNKNOWN
            ThermalLevel.fromCode(power.currentThermalStatus)
        }.getOrDefault(ThermalLevel.UNKNOWN)

        fun deviceClass(context: Context): StreamDeviceClass {
            val pm = context.packageManager
            return when {
                pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
                    (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
                    Configuration.UI_MODE_TYPE_TELEVISION -> StreamDeviceClass.TV
                pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) -> StreamDeviceClass.HANDHELD
                else -> StreamDeviceClass.UNKNOWN
            }
        }
    }
}
