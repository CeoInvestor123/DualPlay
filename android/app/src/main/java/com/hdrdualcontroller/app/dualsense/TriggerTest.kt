// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * NIXANI: "Test adaptive triggers" (Settings > Controller). Works without a stream: holds a constant resistance on L2 and R2 for 2.5 s
 * (effect 0x01 force 110, the SDL test effect), then a pulse (0x06, SDL test values) for 2.5 s, then switches both off. The resistance goes
 * through [TriggerTuning] with the strength setting, so it shows what the setting does.
 *
 * v30: everything runs on a background executor. Before, the Bluetooth HID open (getProfileProxy wait up to 5 s, connected devices, hidden-API
 * lookups) ran on the UI thread inside the click handler, which froze the screen and caused the ANR ("DualPlay isn't responding").
 * [run] returns at once; the outcome is reported through [onResult] on the main thread. A tap while a test is running is ignored.
 * Routes: Bluetooth DualSense first; if there is none, a DualSense on USB (existing DualSenseUsbOutput SET_REPORT path, only if Android already
 * granted USB permission and the phone accepts the report).
 */
object TriggerTest
{
    enum class Result { STARTED_BLUETOOTH, STARTED_USB, NO_CONTROLLER, USB_NO_PERMISSION, USB_REFUSED, FAILED }

    private val busy = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "TriggerTest").also { t -> t.isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** Returns false if a test (or its connection attempt) is already running; otherwise queues it and returns true. Never blocks. */
    fun run(context: Context, strengthPercent: Int, onResult: (Result) -> Unit): Boolean
    {
        if (!busy.compareAndSet(false, true)) return false
        val app = context.applicationContext
        executor.execute {
            var outcome = Result.FAILED
            try { outcome = perform(app, strengthPercent) { r -> main.post { onResult(r) } } }
            catch (e: Throwable) { Log.w(TAG, "Trigger test failed: " + e.javaClass.simpleName + ": " + e.message) }
            finally
            {
                if (outcome != Result.STARTED_BLUETOOTH && outcome != Result.STARTED_USB)
                {
                    busy.set(false)
                    val r = outcome
                    main.post { onResult(r) }
                }
            }
        }
        return true
    }

    /** Background thread. Returns STARTED_* when the sequence is running (busy stays set until it ends), otherwise the reason. */
    private fun perform(app: Context, strengthPercent: Int, started: (Result) -> Unit): Result
    {
        val f = strengthPercent.coerceIn(0, 200) / 100f
        val resist = TriggerTuning.scale(TriggerEffect.CONSTANT_RESISTANCE, f)

        // 1. Bluetooth
        val sender = DualSenseBluetoothSender(app)
        val btDevice = try { if (sender.open()) sender.connectedController() else null } catch (_: Throwable) { null }
        if (btDevice != null)
        {
            started(Result.STARTED_BLUETOOTH)
            sequence(
                send = { l, r -> sender.send(btDevice, OutputReportBuilder.outputBluetooth(l, r, null, sender.nextSequence())) },
                resist = resist,
                clear = { sender.send(btDevice, OutputReportBuilder.outputBluetooth(TriggerEffect.CLEAR, TriggerEffect.CLEAR, null, sender.nextSequence())) },
                close = { sender.close() })
            return Result.STARTED_BLUETOOTH
        }
        try { sender.close() } catch (_: Throwable) {}

        // 2. USB
        val usb = DualSenseUsbOutput(app) { Log.i(TAG, it) }
        val dev = usb.findDevice() ?: return Result.NO_CONTROLLER
        if (!usb.hasPermission(dev)) return Result.USB_NO_PERMISSION
        if (!usb.probe(dev)) return Result.USB_REFUSED
        started(Result.STARTED_USB)
        sequence(
            send = { l, r -> usb.send(DualSenseFeedbackReports.usb(l, r, null)) },
            resist = resist,
            clear = { usb.send(DualSenseFeedbackReports.usb(TriggerEffect.CLEAR, TriggerEffect.CLEAR, 0)) },
            close = { usb.close() })
        return Result.STARTED_USB
    }

    /** Runs the ~5 s pattern on its own thread so the executor is free; releases busy at the end. */
    private fun sequence(send: (TriggerEffect, TriggerEffect) -> Boolean, resist: TriggerEffect, clear: () -> Boolean, close: () -> Unit)
    {
        Thread({
            try
            {
                send(resist, resist)
                Thread.sleep(2500)
                send(TriggerEffect.PULSE, TriggerEffect.PULSE)
                Thread.sleep(2500)
            }
            catch (_: InterruptedException) {}
            catch (e: Throwable) { Log.w(TAG, "Trigger test send failed: " + e.message) }
            finally
            {
                try { clear() } catch (_: Throwable) {}
                try { close() } catch (_: Throwable) {}
                busy.set(false)
            }
        }, "TriggerTestSequence").also { it.isDaemon = true; it.start() }
    }

    private const val TAG = "DualPlay"
}
