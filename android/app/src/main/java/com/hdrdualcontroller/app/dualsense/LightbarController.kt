package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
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
		val sessionActive: Boolean,
        val randomEnabled: Boolean = false,
        val randomInterval: Int = 3,
        val randomBrightness: Float = 0.75f,
        val randomSmooth: Boolean = true,
        val enabled: Boolean = true
	)

	private val _state = MutableStateFlow(State(null, null, "dualsense", LightbarLogic.DEFAULT_COLOR, false))
	val state: StateFlow<State> get() = _state

	private var appContext: Context? = null
	private var feedback: ControllerFeedback? = null
	private var log: (String) -> Unit = {}
	private var game: Int? = null
	private var gameEvents = 0
    private var sessionEnabled = true
    private fun writeColor(rgb: Int) { feedback?.setLightbar(if(sessionEnabled) rgb else 0) }

    @Synchronized fun setEnabled(enabled: Boolean) {
        if(sessionEnabled == enabled) return
        sessionEnabled = enabled
        publish()
        if(enabled) restartRandom(resetColor = false) else handler.removeCallbacks(randomTick)
        writeColor(_state.value.shown)
        log("Lightbar: live output " + if(enabled) "enabled" else "off")
    }
    private val handler = Handler(Looper.getMainLooper())
    private var randomColor: Int? = null
    private var randomTarget: Int? = null
    private var fadeStart = 0
    private var fadeStep = 0
    private val randomTick = Runnable { advanceRandom() }

    @Synchronized private fun advanceRandom() {
        val s = _state.value
        if(!s.sessionActive || !sessionEnabled || !s.randomEnabled || feedback == null) return
        if(randomTarget == null) {
            fadeStart = randomColor ?: LightbarLogic.effective(s.override, game)
            randomTarget = LightbarLogic.nextRandom(randomColor ?: fadeStart)
            fadeStep = 0
        }
        val target = randomTarget ?: return
        val steps = if(s.randomSmooth) 4 else 1
        fadeStep++
        randomColor = LightbarLogic.interpolate(fadeStart, target, fadeStep.toFloat() / steps)
        publish()
        writeColor(_state.value.shown)
        if(fadeStep >= steps) randomTarget = null
        handler.postDelayed(randomTick, s.randomInterval * 1000L / steps)
    }

    private fun restartRandom(resetColor: Boolean = true) {
        handler.removeCallbacks(randomTick)
        if(resetColor) randomColor = null
        randomTarget = null
        fadeStep = 0
        if(sessionEnabled && _state.value.sessionActive && _state.value.randomEnabled && feedback != null)
            handler.post(randomTick)
    }

    @Synchronized fun setRandomEnabled(enabled: Boolean) {
        prefs()?.edit()?.putBoolean(_state.value.controller + "_random", enabled)?.apply()
        publish()
        restartRandom()
        if(!enabled) {
            publish()
            writeColor(_state.value.shown)
        }
    }

    @Synchronized fun setRandomInterval(seconds: Int) {
        prefs()?.edit()?.putInt(_state.value.controller + "_random_interval", LightbarLogic.interval(seconds))?.apply()
        publish()
        restartRandom(resetColor = false)
    }

    @Synchronized fun setRandomBrightness(brightness: Float) {
        prefs()?.edit()?.putFloat(_state.value.controller + "_random_brightness", brightness.coerceIn(0f, 1f))?.apply()
        publish()
        if(_state.value.randomEnabled) writeColor(_state.value.shown)
    }

    @Synchronized fun setRandomSmooth(smooth: Boolean) {
        prefs()?.edit()?.putBoolean(_state.value.controller + "_random_smooth", smooth)?.apply()
        publish()
        restartRandom(resetColor = false)
    }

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
			for(d in connected)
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
		val p = prefs()
        val random = p?.getBoolean(controller + "_random", false) ?: false
        val interval = LightbarLogic.interval(p?.getInt(controller + "_random_interval", 3) ?: 3)
        val brightness = (p?.getFloat(controller + "_random_brightness", 0.75f) ?: 0.75f).coerceIn(0f, 1f)
        val smooth = p?.getBoolean(controller + "_random_smooth", true) ?: true
        val shown = if(active && random && randomColor != null) LightbarLogic.dim(randomColor!!, brightness)
            else LightbarLogic.effective(ov, game)
        _state.value = State(game, ov, controller, if(sessionEnabled) shown else 0, active, random, interval, brightness, smooth, sessionEnabled)
	}

	/** A session started: detect the controller, load its stored override and write the colour. */
	@Synchronized fun attach(context: Context, fb: ControllerFeedback?, logger: (String) -> Unit)
	{
		handler.removeCallbacks(randomTick)
        randomColor = null
        randomTarget = null
        game = null
        gameEvents = 0
        sessionEnabled = true
        appContext = context.applicationContext
		feedback = fb
		log = logger
		val controller = detectController(context)
		publish(controller, true)
		val s = _state.value
		log("Lightbar: session start, controller " + controller + ", override " + (s.override?.let { LightbarLogic.hex(it) } ?: "off (use game colour)") +
			", game colour " + (game?.let { LightbarLogic.hex(it) } ?: "not received yet"))
		if(s.randomEnabled) restartRandom()
        else if(s.override != null)
			fb?.setLightbar(s.override)
		else if(game != null)
			fb?.setLightbar(game)
	}

	@Synchronized fun detach()
	{
		handler.removeCallbacks(randomTick)
        randomColor = null
        randomTarget = null
        feedback = null
        game = null
        gameEvents = 0
        log = {}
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
		if(s.randomEnabled) { /* remember game colour for restoration */ }
        else if(s.override != null)
			log("Lightbar: game set " + LightbarLogic.hex(c) + ", ignored: override " + LightbarLogic.hex(s.override) + " is active")
		else
		{
			log("Lightbar: game set " + LightbarLogic.hex(c) + ", applied")
			writeColor(c)
		}
		publish()
	}

	/** The user picked an override colour (turns the override on and stores it for this controller model). */
	@Synchronized fun setOverride(rgb: Int)
	{
		handler.removeCallbacks(randomTick)
        randomColor = null
        randomTarget = null
        val c = rgb and 0xFFFFFF
		val controller = _state.value.controller
		prefs()?.edit()?.putBoolean(controller + "_random", false)?.putBoolean(controller + "_on", true)?.putInt(controller + "_color", c)?.apply()
		publish()
		log("Lightbar: override " + LightbarLogic.hex(c) + " chosen for " + controller)
		writeColor(c)
	}

	/** "Use game colour": the override is switched off for this controller model and the game's colour is written again. */
	@Synchronized fun useGameColor()
	{
        handler.removeCallbacks(randomTick)
        randomColor = null
        randomTarget = null
		val controller = _state.value.controller
		prefs()?.edit()?.putBoolean(controller + "_random", false)?.putBoolean(controller + "_on", false)?.apply()
		publish()
		val c = game ?: LightbarLogic.DEFAULT_COLOR
		log("Lightbar: use game colour (" + (game?.let { LightbarLogic.hex(it) } ?: "none received yet, default " + LightbarLogic.hex(c)) + ") for " + controller)
		writeColor(c)
	}
}

