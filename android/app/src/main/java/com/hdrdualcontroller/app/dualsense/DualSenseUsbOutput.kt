// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * NIXANI: output reports (0x02, 63 bytes) to a DualSense on a USB cable, without claiming its HID interface, so
 * Android keeps delivering the buttons through the kernel driver. Uses HID SET_REPORT on endpoint 0.
 *
 * Linux usbfs only lets an unclaimed interface be addressed when no kernel driver holds it, so the interface-recipient
 * request usually fails with the hid-playstation driver bound; a device-recipient request (same wIndex) is tried too.
 * probe() reports which one, if any, the phone accepts. Never claims or detaches the kernel driver.
 */
class DualSenseUsbOutput(context: Context, private val log: (String) -> Unit)
{
    private val appContext = context.applicationContext
    private val usb = appContext.getSystemService(UsbManager::class.java)
    private var connection: UsbDeviceConnection? = null
    private var intf: UsbInterface? = null
    private var requestType = REQUEST_TYPE_INTERFACE

    fun findDevice(): UsbDevice? =
        try { usb?.deviceList?.values?.firstOrNull { it.vendorId == VENDOR_SONY && it.productId in PRODUCTS } }
        catch (e: Exception) { null }

    fun hasPermission(device: UsbDevice) = try { usb.hasPermission(device) } catch (e: Exception) { false }

    /** Shows Android's USB permission dialog; onResult runs on the main thread. */
    fun requestPermission(device: UsbDevice, onResult: (Boolean) -> Unit)
    {
        val receiver = object : BroadcastReceiver()
        {
            override fun onReceive(context: Context, intent: Intent)
            {
                try { appContext.unregisterReceiver(this) } catch (_: Exception) {}
                onResult(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        appContext.registerReceiver(receiver, IntentFilter(ACTION_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
        val intent = Intent(ACTION_PERMISSION).setPackage(appContext.packageName)
        usb.requestPermission(device, PendingIntent.getBroadcast(appContext, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Opens the device and sends a neutral report (triggers off, motors off). True if a request form worked. */
    fun probe(device: UsbDevice): Boolean
    {
        close()
        val hid = (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }
        if (hid == null) { log("DualSense USB: no HID interface on the device"); return false }
        val conn = usb.openDevice(device)
        if (conn == null) { log("DualSense USB: openDevice returned null (no permission?)"); return false }
        connection = conn
        intf = hid
        val report = DualSenseFeedbackReports.usb(TriggerEffect.CLEAR, TriggerEffect.CLEAR, 0)
        for (type in intArrayOf(REQUEST_TYPE_INTERFACE, REQUEST_TYPE_DEVICE))
        {
            requestType = type
            val r = transfer(report)
            log("DualSense USB: probe SET_REPORT (" + (if (type == REQUEST_TYPE_INTERFACE) "interface" else "device") + " recipient, interface " + hid.id + ") -> " + r + " (expected " + report.size + ")")
            if (r == report.size)
                return true
        }
        close()
        return false
    }

    fun send(report: ByteArray): Boolean = transfer(report) == report.size

    private fun transfer(report: ByteArray): Int
    {
        val conn = connection ?: return -1
        val i = intf ?: return -1
        return try {
            conn.controlTransfer(requestType, REQUEST_SET_REPORT, (REPORT_TYPE_OUTPUT shl 8) or (report[0].toInt() and 0xff), i.id, report, report.size, TIMEOUT_MS)
        } catch (e: Exception) { -1 }
    }

    fun close()
    {
        try { connection?.close() } catch (_: Exception) {}
        connection = null
        intf = null
    }

    companion object
    {
        const val VENDOR_SONY = 0x054C
        val PRODUCTS = setOf(0x0CE6 /* DualSense */, 0x0DF2 /* DualSense Edge */)
        private const val ACTION_PERMISSION = "com.hdrdualcontroller.app.USB_PERMISSION_FEEDBACK"
        private const val TIMEOUT_MS = 200
        private const val REQUEST_TYPE_INTERFACE = 0x21 // host->device | class | interface
        private const val REQUEST_TYPE_DEVICE = 0x20 // host->device | class | device
        private const val REQUEST_SET_REPORT = 0x09
        private const val REPORT_TYPE_OUTPUT = 0x02
    }
}

/** NIXANI: USB output report with triggers and/or "compatible" rumble (same fields as OutputReportBuilder.outputBluetooth). */
object DualSenseFeedbackReports
{
    fun usb(left: TriggerEffect?, right: TriggerEffect?, rumble: Int?, rumbleRight: Int? = null): ByteArray
    {
        val report = OutputReportBuilder.triggerEffects(left, right)
        if (rumble != null)
        {
            val b = OutputReportBuilder
            report[1 + b.OFFSET_ENABLE_BITS_1] = (report[1 + b.OFFSET_ENABLE_BITS_1].toInt() or b.ENABLE_HAPTICS_SELECT).toByte()
            report[1 + b.OFFSET_MOTOR_RIGHT] = (rumbleRight ?: rumble).coerceIn(0, 255).toByte()
            report[1 + b.OFFSET_MOTOR_LEFT] = rumble.coerceIn(0, 255).toByte()
            report[1 + b.OFFSET_ENABLE_BITS_2] = (report[1 + b.OFFSET_ENABLE_BITS_2].toInt() or b.ENABLE_MOTOR_POWER).toByte()
            report[1 + b.OFFSET_ENABLE_BITS_3] = b.ENABLE_COMPATIBLE_VIBRATION_2.toByte()
        }
        return report
    }

    /** NIXANI: same as [usb] plus the lightbar colour when [lightbar] is not null. */
    fun usbWithLightbar(left: TriggerEffect?, right: TriggerEffect?, rumble: Int?, rumbleRight: Int?, lightbar: Int?): ByteArray
    {
        val report = usb(left, right, rumble, rumbleRight)
        if (lightbar != null)
            OutputReportBuilder.putLightbar(report, 1, lightbar)
        return report
    }
}
