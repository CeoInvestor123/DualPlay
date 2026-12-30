// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.lib.ControllerState
import com.hdrdualcontroller.app.touchcontrols.DPadMath
import kotlin.math.sqrt

/**
 * NIXANI v29: what the physical controller is doing right now, for the live highlight on the Button mapping screen (Settings and the
 * in-stream sheet). [pressed] lists the SOURCE buttons that are down (before any mapping), [left]/[right] are the raw stick
 * deflections 0..1 (before dead zone), [l2]/[r2] the trigger values 0..255.
 */
data class LiveSnapshot(
	val pressed: Set<MapSource> = emptySet(),
	val left: Float = 0f,
	val right: Float = 0f,
	val l2: Int = 0,
	val r2: Int = 0,
	val leftX: Float = 0f,
	val leftY: Float = 0f,
	val rightX: Float = 0f,
	val rightY: Float = 0f,
	val touchPoints: List<Pair<Int, Int>> = emptyList())
{
	companion object { val EMPTY = LiveSnapshot() }
}

object LiveMath
{
	/** Same threshold ControllerProfile uses for "an analog trigger counts as a press of a digital button". */
	const val TRIGGER_PRESS = 30
	private const val STICK_MAX = 32767f

	fun magnitude(x: Int, y: Int): Float = (sqrt(x.toFloat() * x + y.toFloat() * y) / STICK_MAX).coerceIn(0f, 1f)

	/** [raw]: the physical state before mapping; [polledBits]: Edge back/Fn and Mute bits read from the HID report. */
	fun snapshot(raw: ControllerState, polledBits: Int): LiveSnapshot
	{
		val pressed = HashSet<MapSource>()
		for(source in MapSource.entries)
		{
			val ps = source.ps
			val down = when
			{
				ps == null -> polledBits and source.polledBit != 0
				ps.analogTrigger == 1 -> raw.l2State.toInt() >= TRIGGER_PRESS
				ps.analogTrigger == 2 -> raw.r2State.toInt() >= TRIGGER_PRESS
				else -> raw.buttons and ps.mask != 0U
			}
			if(down)
				pressed += source
		}
		fun axis(v: Int) = (v / STICK_MAX).coerceIn(-1f, 1f)
		return LiveSnapshot(pressed, magnitude(raw.leftX.toInt(), raw.leftY.toInt()), magnitude(raw.rightX.toInt(), raw.rightY.toInt()),
			raw.l2State.toInt(), raw.r2State.toInt(),
			axis(raw.leftX.toInt()), axis(raw.leftY.toInt()), axis(raw.rightX.toInt()), axis(raw.rightY.toInt()),
			raw.touches.filter { it.id >= 0 }.map { it.x.toInt() to it.y.toInt() })
	}
}

/**
 * Physical controller state built from key and joystick events (the same sources StreamInput reads), for screens that are not a
 * stream. Everything is derived from the events themselves, so a release clears it; [clear] is for when the screen goes away.
 */
class PhysicalInputState(private val keyMap: ButtonMapping)
{
	private var keyButtons = 0U
	private var keyL2 = 0
	private var keyR2 = 0
	private val hats = HashMap<Int, UInt>()
	private var axisL2 = 0
	private var axisR2 = 0
	private var lx = 0; private var ly = 0; private var rx = 0; private var ry = 0
	@Volatile var polledBits = 0

	/** Returns true if the key is a controller button this state handles. */
	fun key(keyCode: Int, down: Boolean): Boolean
	{
		val target = ButtonMapping.DEFAULTS[keyCode] ?: when(keyCode) {
			KeyEvent.KEYCODE_DPAD_UP -> PsButton.DPAD_UP
			KeyEvent.KEYCODE_DPAD_DOWN -> PsButton.DPAD_DOWN
			KeyEvent.KEYCODE_DPAD_LEFT -> PsButton.DPAD_LEFT
			KeyEvent.KEYCODE_DPAD_RIGHT -> PsButton.DPAD_RIGHT
			else -> keyMap.resolve(keyCode)
		} ?: return false
		when(target.analogTrigger)
		{
			1 -> { keyL2 = if(down) 255 else 0; if(!down) axisL2 = 0 }
			2 -> { keyR2 = if(down) 255 else 0; if(!down) axisR2 = 0 }
			else -> keyButtons = if(down) keyButtons or target.mask else keyButtons and target.mask.inv()
		}
		return true
	}

	fun axes(deviceId: Int, hatX: Float, hatY: Float, leftX: Float, leftY: Float, rightX: Float, rightY: Float, l2: Float, r2: Float)
	{
		val hat = DPadMath.hatButtons(hatX, hatY)
		if(hat == 0U) hats.remove(deviceId) else hats[deviceId] = hat
		fun s(f: Float) = (f * 32767f).toInt().coerceIn(-32767, 32767)
		lx = s(leftX); ly = s(leftY); rx = s(rightX); ry = s(rightY)
		axisL2 = (l2 * 255f).toInt().coerceIn(0, 255)
		axisR2 = (r2 * 255f).toInt().coerceIn(0, 255)
	}

	fun clear()
	{
		keyButtons = 0U; keyL2 = 0; keyR2 = 0; hats.clear(); axisL2 = 0; axisR2 = 0; lx = 0; ly = 0; rx = 0; ry = 0; polledBits = 0
	}

	fun snapshot(): LiveSnapshot
	{
		val raw = ControllerState(
			buttons = hats.values.fold(keyButtons) { a, b -> a or b },
			l2State = maxOf(keyL2, axisL2).toUByte(), r2State = maxOf(keyR2, axisR2).toUByte(),
			leftX = lx.toShort(), leftY = ly.toShort(), rightX = rx.toShort(), rightY = ry.toShort())
		return LiveMath.snapshot(raw, polledBits)
	}
}

/**
 * Hook for the Settings activity: while the Button mapping screen is visible it registers its [PhysicalInputState] here and the
 * activity forwards controller key and joystick events. Events are consumed while active so the controller does not also navigate the screen.
 */
object LivePhysicalInput
{
	@Volatile var state: PhysicalInputState? = null

	fun onKey(event: KeyEvent): Boolean
	{
		val s = state ?: return false
		if(!SystemInput.gameController(event.source) && !SystemInput.gameController(event.device?.sources ?: 0) && !KeyEvent.isGamepadButton(event.keyCode))
			return false
		if(event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP)
			return false
		return s.key(event.keyCode, event.action == KeyEvent.ACTION_DOWN)
	}

	fun onMotion(event: MotionEvent): Boolean
	{
		val s = state ?: return false
		if(event.source and InputDevice.SOURCE_CLASS_JOYSTICK != InputDevice.SOURCE_CLASS_JOYSTICK || event.actionMasked != MotionEvent.ACTION_MOVE)
			return false
		s.axes(event.deviceId,
			event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y),
			event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y),
			event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ),
			maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)),
			maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)))
		return true
	}
}
