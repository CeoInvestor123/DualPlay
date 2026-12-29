// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothDevice
import android.util.Log

/** Requests a high-priority Bluetooth link when the platform exposes the hidden HID/GATT hook. */
object BluetoothLinkPriority
{
	fun requestHigh(device: BluetoothDevice?): String
	{
		if(device == null) return "Bluetooth priority: no device"
		return try
		{
			val method = device.javaClass.methods.firstOrNull { it.name == "requestConnectionPriority" && it.parameterTypes.size == 1 }
			if(method == null) "Bluetooth priority: API not available on this Android build"
			else
			{
				val ok = method.invoke(device, 1) as? Boolean ?: true // CONNECTION_PRIORITY_HIGH = 1
				if(ok) "Bluetooth priority: high requested" else "Bluetooth priority: request rejected"
			}
		}
		catch(t: Throwable)
		{
			Log.w("DualPlay", "Bluetooth priority: ${t.javaClass.simpleName}")
			"Bluetooth priority: ${t.javaClass.simpleName}"
		}
	}
}
