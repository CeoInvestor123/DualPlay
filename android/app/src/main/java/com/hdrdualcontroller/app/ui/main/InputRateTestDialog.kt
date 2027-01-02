// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics
import com.hdrdualcontroller.app.dualsense.ControllerMotionTiming
import com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch
import com.hdrdualcontroller.app.ui.dpadTarget
import kotlinx.coroutines.delay

private class TestSensors {
    private var gyro = 0; private var accel = 0
    private var gyroStamp = 0L; private var accelStamp = 0L
    private var deadline = 0L
    @Synchronized fun reset(now: Long) { gyro = 0; accel = 0; gyroStamp = 0; accelStamp = 0; deadline = now + 10_000 }
    @Synchronized fun observe(event: SensorEvent) {
        if(SystemClock.uptimeMillis() > deadline) return
        when(event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> if(event.timestamp > gyroStamp) { gyroStamp = event.timestamp; gyro++ }
            Sensor.TYPE_ACCELEROMETER -> if(event.timestamp > accelStamp) { accelStamp = event.timestamp; accel++ }
        }
    }
    @Synchronized fun report(durationMs: Long): String {
        fun fmt(count: Int) = if(count == 0 || durationMs <= 0) "unavailable" else String.format(java.util.Locale.US, "%.1f Hz", count * 1000.0 / durationMs)
        return "Controller sensor deliveries: gyro=${fmt(gyro)}, accel=${fmt(accel)}"
    }
}

@Composable
internal fun InputRateTestDialog(transport: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Preferences(context) }
    val sensors = remember { TestSensors() }
    var unbuffered by remember { mutableStateOf(prefs.controllerUnbufferedDispatch) }
    var running by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf(10) }
    var result by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<TextView?>(null) }

    DisposableEffect(Unit) {
        onDispose { AndroidInputRateDiagnostics.cancelTest(); UnbufferedJoystickDispatch.clear(target) }
    }
    DisposableEffect(running) {
        var manager: SensorManager? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { sensors.observe(event) }
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        if(running) {
            val controllers = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
                .filter { it.vendorId == 0x054c && (it.productId == 0x0ce6 || it.productId == 0x0df2) && it.supportsSource(InputDevice.SOURCE_JOYSTICK) }
            manager = controllers.singleOrNull()?.sensorManager
            val selected = manager
            if(selected != null) listOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ACCELEROMETER).forEach { type ->
                selected.getDefaultSensor(type)?.let { runCatching { selected.registerListener(listener, it, SensorManager.SENSOR_DELAY_FASTEST, 0) } }
            }
        }
        onDispose { manager?.unregisterListener(listener) }
    }
    LaunchedEffect(running) {
        if(running) {
            val finishAt = SystemClock.uptimeMillis() + 10_000
            while(SystemClock.uptimeMillis() < finishAt) {
                seconds = ((finishAt - SystemClock.uptimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
                delay(100)
            }
            val measured = AndroidInputRateDiagnostics.endTest()
            result = "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
                "Controller: ${measured.deviceId?.let { InputDevice.getDevice(it)?.name } ?: "unavailable"} · connection: $transport\n" +
                "A/B requested: ${if(unbuffered) "ON" else "OFF"}; grant not exposed by Android\n" +
                measured.format() + "\n" + sensors.report(measured.durationMs) +
                "\nHardware polling: unavailable. Network-send latency: measured only in active gameplay logs."
            android.util.Log.i("FirstSinInputRate", result!!)
            running = false; seconds = 0
        }
    }
    AlertDialog(onDismissRequest = { AndroidInputRateDiagnostics.cancelTest(); onClose() },
        title = { Text("Input rate test") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connect one DualSense or Edge over Bluetooth. Move both sticks continuously for 10 seconds. Keep the controller connected; rotate it gently to measure motion sensors.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false, true).forEach { enabled ->
                        FilterChip(selected = unbuffered == enabled, enabled = !running, onClick = { unbuffered = enabled; prefs.controllerUnbufferedDispatch = enabled },
                            label = { Text(if(enabled) "Unbuffered ON" else "Unbuffered OFF") }, modifier = Modifier.dpadTarget())
                    }
                }
                // Dialogs have their own window. An actual focused Android View records generic
                // motion there, without depending on the parent Activity receiving the event.
                AndroidView(factory = { ctx ->
                    TextView(ctx).apply {
                        isFocusable = true; isFocusableInTouchMode = true
                        setTextColor(android.graphics.Color.WHITE)
                        setBackgroundColor(android.graphics.Color.rgb(38, 48, 62))
                        setPadding(12, 12, 12, 12)
                        setOnGenericMotionListener { _, event ->
                            if(AndroidInputRateDiagnostics.testing() && ControllerMotionTiming.isDualSenseMotion(event)) {
                                AndroidInputRateDiagnostics.record(event, streaming = false); true
                            } else false
                        }
                        target = this
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), update = { view ->
                    view.text = if(running) "Move the sticks · $seconds s" else "Ready"
                    view.isFocusable = running
                    view.isFocusableInTouchMode = running
                    if(running) {
                        view.requestFocus()
                        if(unbuffered) UnbufferedJoystickDispatch.request(view) else UnbufferedJoystickDispatch.clear(view)
                    } else UnbufferedJoystickDispatch.clear(view)
                })
                result?.let { Text(it) }
                Text("Only Android-delivered samples are counted. The Windows DualSense benchmark is a reference, not an Android hardware rate.")
            }
        },
        confirmButton = {
            TextButton(enabled = !running, onClick = {
                result = null; seconds = 10
                sensors.reset(SystemClock.uptimeMillis())
                AndroidInputRateDiagnostics.startTest()
                running = true
            }, modifier = Modifier.dpadTarget()) { Text("Start test") }
            if(result != null && !running) TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("First Sin input rate", result))
            }, modifier = Modifier.dpadTarget()) { Text("Copy result") }
        },
        dismissButton = { TextButton(onClick = { AndroidInputRateDiagnostics.cancelTest(); onClose() }, modifier = Modifier.dpadTarget()) { Text(if(running) "Cancel" else "Close") } })
}
