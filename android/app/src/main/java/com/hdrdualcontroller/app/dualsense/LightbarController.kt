package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.usb.UsbManager
import android.view.InputDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * NIXANI lightbar: keeps the lightbar state of the current stream session.
 *  - game colour: the last colour the PS5 game set (CHIAKI_EVENT_LED_COLOR, plumbed through JNI);
 *  - override: the colour the user picked, stored per controller model (DualSense / DualSense Edge);
 *  - the override wins: game colours are remembered but not written while it is on.
 * The override is re-applied when a new session starts (reconnect).
 */
object LightbarController
{
	private const val PREFS = "nixani_lightbar"

	data class State(
		val game: Int?,
		val override: Int?,
		val controller: String,
		val shown: Int,
		val sessionActive: Boolean
	)

	private val _state = MutableStateFlow(State(null, null, "dualsense", LightbarLogic.DEFAULT_COLOR, false))
	val state: StateFlow<State> get() = _state

	private var appContext: Context? = null
	private var feedback: ControllerFeedback? = null
	private var log: (String) -> Unit = {}
	private var game: Int? = null
	private var gameEvents = 0

	private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	/** "edge" or "dualsense": the model of the connected controller (Bluetooth name, USB product id, or input device). */
	fun detectController(context: Context): String
	{
		try
		{
			val bm = context.getSystemService(BluetoothManager::class.java)
			val bonded = bm?.adapter?.bondedDevices ?: emptySet()
			val connected = bonded.filter { d ->
				try { d.javaClass.getMethod("isConnected").invoke(d) as? Boolean ?: false } catch (_: Throwable) { false }
			}
			for(d in connected + bonded)
			{
				val name = try { d.name ?: "" } catch (_: SecurityException) { "" }
				if(name.contains("DualSense Edge", true)) return "edge"
			}
			if(connected.any { (try { it.name ?: "" } catch (_: SecurityException) { "" }).contains("DualSense", true) || (try { it.name ?: "" } catch (_: SecurityException) { "" }).contains("Wireless Controller", true) })
				return "dualsense"
		}
		catch(_: Throwable) {}
		try
		{
			val usb = context.getSystemService(UsbManager::class.java)
			val dev = usb?.deviceList?.values?.firstOrNull { it.vendorId == 0x054C && (it.productId == 0x0CE6 || it.productId == 0x0DF2) }
			if(dev != null) return if(dev.productId == 0x0DF2) "edge" else "dualsense"
		}
		catch(_: Throwable) {}
		try
		{
			for(id in InputDevice.getDeviceIds())
			{
				val d = InputDevice.getDevice(id) ?: continue
				if(DualSenseEdge.isEdge(d.vendorId, d.productId, d.name)) return "edge"
			}
		}
		catch(_: Throwable) {}
		return "dualsense"
	}

	private fun loadOverride(controller: String): Int?
	{
		val p = prefs() ?: return null
		if(!p.getBoolean(controller + "_on", false)) return null
		return p.getInt(controller + "_color", LightbarLogic.DEFAULT_COLOR)
	}

	private fun publish(controller: String = _state.value.controller, active: Boolean = _state.value.sessionActive)
	{
		val ov = loadOverride(controller)
		_state.value = State(game, ov, controller, LightbarLogic.effective(ov, game), active)
	}

	/** A session started: detect the controller, load its stored override and write the colour. */
	@Synchronized fun attach(context: Context, fb: ControllerFeedback?, logger: (String) -> Unit)
	{
		appContext = context.applicationContext
		feedback = fb
		log = logger
		val controller = detectController(context)
		publish(controller, true)
		val s = _state.value
		log("Lightbar: session start, controller " + controller + ", override " + (s.override?.let { LightbarLogic.hex(it) } ?: "off (use game colour)") +
			", game colour " + (game?.let { LightbarLogic.hex(it) } ?: "not received yet"))
		if(s.override != null)
			fb?.setLightbar(s.override)
		else if(game != null)
			fb?.setLightbar(game)
	}

	@Synchronized fun detach()
	{
		feedback = null
		publish(active = false)
	}

	/** The game set a colour. */
	@Synchronized fun onGameColor(rgb: Int)
	{
		val c = rgb and 0xFFFFFF
		if(game == c && gameEvents > 0) return
		game = c
		gameEvents++
		val s = _state.value
		if(s.override != null)
			log("Lightbar: game set " + LightbarLogic.hex(c) + ", ignored: override " + LightbarLogic.hex(s.override) + " is active")
		else
		{
			log("Lightbar: game set " + LightbarLogic.hex(c) + ", applied")
			feedback?.setLightbar(c)
		}
		publish()
	}

	/** The user picked an override colour (turns the override on and stores it for this controller model). */
	@Synchronized fun setOverride(rgb: Int)
	{
		val c = rgb and 0xFFFFFF
		val controller = _state.value.controller
		prefs()?.edit()?.putBoolean(controller + "_on", true)?.putInt(controller + "_color", c)?.apply()
		publish()
		log("Lightbar: override " + LightbarLogic.hex(c) + " chosen for " + controller)
		feedback?.setLightbar(c)
	}

	/** "Use game colour": the override is switched off for this controller model and the game's colour is written again. */
	@Synchronized fun useGameColor()
	{
		val controller = _state.value.controller
		prefs()?.edit()?.putBoolean(controller + "_on", false)?.apply()
		publish()
		val c = game ?: LightbarLogic.DEFAULT_COLOR
		log("Lightbar: use game colour (" + (game?.let { LightbarLogic.hex(it) } ?: "none received yet, default " + LightbarLogic.hex(c)) + ") for " + controller)
		feedback?.setLightbar(c)
	}
}
