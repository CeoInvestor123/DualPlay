package com.hdrdualcontroller.app.lib

import android.os.Parcelable
import android.util.Log
import android.view.Surface
import kotlinx.parcelize.Parcelize
import java.lang.Exception
import java.net.InetSocketAddress
import kotlin.math.abs

enum class Target(val value: Int)
{
	PS4_UNKNOWN(0),
	PS4_8(800),
	PS4_9(900),
	PS4_10(1000),
	PS5_UNKNOWN(1000000),
	PS5_1(1000100);

	companion object
	{
		@JvmStatic
		fun fromValue(value: Int) = values().firstOrNull { it.value == value } ?: PS4_10
	}

	val isPS5 get() = value >= PS5_UNKNOWN.value
}

enum class VideoResolutionPreset(val value: Int)
{
	RES_360P(1),
	RES_540P(2),
	RES_720P(3),
	RES_1080P(4)
}

enum class VideoFPSPreset(val value: Int)
{
	FPS_30(30),
	FPS_60(60)
}

enum class Codec(val value: Int)
{
	CODEC_H264(0),
	CODEC_H265(1),
	CODEC_H265_HDR(2)
}

@Parcelize
data class ConnectVideoProfile(
	val width: Int,
	val height: Int,
	val maxFPS: Int,
	val bitrate: Int,
	val codec: Codec
): Parcelable
{
	companion object
	{
		fun preset(resolutionPreset: VideoResolutionPreset, fpsPreset: VideoFPSPreset, codec: Codec)
				= ChiakiNative.videoProfilePreset(resolutionPreset.value, fpsPreset.value, codec)
	}
}

@Parcelize
data class ConnectInfo(
	val ps5: Boolean,
	val host: String,
	val registKey: ByteArray,
	val morning: ByteArray,
	val videoProfile: ConnectVideoProfile,
	// DUALPLAY: la PS5 trata al cliente como DualSense y envía efectos de gatillo (ver Preferences.dualsenseFeatures).
	val enableDualSense: Boolean = false,
	// DUALPLAY: háptica HD por Bluetooth (experimental); solo tiene efecto con enableDualSense.
	val enableHdHaptics: Boolean = false,
	// NIXANI: away-from-home play. Hex device uid from the PSN console list; null = LAN (registKey/morning are used).
	val psnDuid: String? = null,
	// NIXANI v40: automatic (PIN-less) registration over PSN: the session registers, reports AutoRegistEvent and quits.
	val autoRegist: Boolean = false,
    val enableTakionV20: Boolean = false
): Parcelable

private class ChiakiNative
{
	data class CreateResult(var errorCode: Int, var ptr: Long)
	companion object
	{
		init
		{
			System.loadLibrary("chiaki-jni")
		}
		@JvmStatic external fun errorCodeToString(value: Int): String
		@JvmStatic external fun quitReasonToString(value: Int): String
		@JvmStatic external fun quitReasonIsError(value: Int): Boolean
		@JvmStatic external fun videoProfilePreset(resolutionPreset: Int, fpsPreset: Int, codec: Codec): ConnectVideoProfile
		@JvmStatic external fun sessionCreate(result: CreateResult, connectInfo: ConnectInfo, logFile: String?, logVerbose: Boolean, javaSession: Session, holepunchPtr: Long, psnAccountId: ByteArray?)
		// NIXANI: away-from-home play over PSN
		@JvmStatic external fun setCaBundle(path: String)
		@JvmStatic external fun holepunchConnect(result: CreateResult, token: String, duid: String, ps5: Boolean, logFile: String?)
		@JvmStatic external fun setDiagLogPath(path: String)
		@JvmStatic external fun setCrashNotePath(path: String) // NIXANI: native crash note, see crash-handler.c
		@JvmStatic external fun holepunchSelfTest()
		@JvmStatic external fun holepunchLastStage(): String
		@JvmStatic external fun holepunchCancel()
		@JvmStatic external fun setFastConnect(enabled: Boolean)
		@JvmStatic external fun setLocalFeedbackInterval(ms: Int)
		@JvmStatic external fun setInputDscp(enabled: Boolean)
		@JvmStatic external fun setBeta49Recovery(enabled: Boolean)
		@JvmStatic external fun setPsnSessionMarker(path: String)
		@JvmStatic external fun closeSavedPsnSession(token: String, sessionId: String): Int
		@JvmStatic external fun setLowLatency(enabled: Boolean)
		@JvmStatic external fun setAudioBufferMs(ms: Int)
		@JvmStatic external fun setSwapStereo(enabled: Boolean)
		@JvmStatic external fun setAudioMuted(muted: Boolean)
		@JvmStatic external fun setAudioVolume(percent: Int)
		@JvmStatic external fun checkAudioOutput(ptr: Long, why: String)
		@JvmStatic external fun syncAudioAfterResume(ptr: Long, why: String)
		@JvmStatic external fun setIdrOnLoss(enabled: Boolean)
		@JvmStatic external fun holepunchPrewarm()
		@JvmStatic external fun setPacketLossMax(maxLoss: Double)
		@JvmStatic external fun setUpnpPolicy(policy: Int)
		@JvmStatic external fun upnpLastResult(): Int
		@JvmStatic external fun upnpProbe()
		@JvmStatic external fun holepunchFree(ptr: Long)
		@JvmStatic external fun sessionFree(ptr: Long)
		@JvmStatic external fun sessionStart(ptr: Long): Int
		@JvmStatic external fun sessionStop(ptr: Long): Int
		@JvmStatic external fun sessionJoin(ptr: Long): Int
		@JvmStatic external fun sessionSetSurface(ptr: Long, surface: Surface?)
		@JvmStatic external fun sessionHasVideoDecoder(ptr: Long): Boolean
		@JvmStatic external fun sessionRequestIdr(ptr: Long) // NIXANI v34
		@JvmStatic external fun sessionSetControllerState(ptr: Long, controllerState: ControllerState, sourceAgeUs: Long)
		@JvmStatic external fun sessionSetLoginPin(ptr: Long, pin: String)
		@JvmStatic external fun sessionRequestConsoleSleep(ptr: Long): Boolean
		@JvmStatic external fun sessionLog(ptr: Long, level: Int, text: String) // NIXANI
		@JvmStatic external fun sessionGetStreamStats(ptr: Long): LongArray? // NIXANI: status overlay
        @JvmStatic external fun sessionUpdateRttWifiSnapshot(ptr: Long, rssi: Int, linkMbps: Int, freqMhz: Int)
		@JvmStatic external fun sessionMicConnect(ptr: Long) // DUALPLAY
		@JvmStatic external fun sessionMicToggle(ptr: Long, muted: Boolean) // DUALPLAY
		@JvmStatic external fun sessionMicFrame(ptr: Long, pcm: ShortArray) // DUALPLAY
		@JvmStatic external fun discoveryServiceCreate(result: CreateResult, options: DiscoveryServiceOptions, javaService: DiscoveryService)
		@JvmStatic external fun discoveryServiceFree(ptr: Long)
		@JvmStatic external fun discoveryServiceWakeup(ptr: Long, host: String, userCredential: Long, ps5: Boolean)
		@JvmStatic external fun registStart(result: CreateResult, registInfo: RegistInfo, javaLog: ChiakiLog, javaRegist: Regist)
		@JvmStatic external fun registStop(ptr: Long)
		@JvmStatic external fun registFree(ptr: Long)
	}
}

class ErrorCode(val value: Int)
{
	override fun toString() = ChiakiNative.errorCodeToString(value)
	var isSuccess = value == 0
}

class ChiakiLog(val levelMask: Int, val callback: (level: Int, text: String) -> Unit)
{
	companion object
	{
		fun formatLog(level: Int, text: String) =
			"[${when(level)
				{
					Level.DEBUG.value -> "D"
					Level.VERBOSE.value -> "V"
					Level.INFO.value -> "I"
					Level.WARNING.value -> "W"
					Level.ERROR.value -> "E"
					else -> "?"
				}
			}] $text"
	}

	enum class Level(val value: Int)
	{
		DEBUG(1 shl 4),
		VERBOSE(1 shl 3),
		INFO(1 shl 2),
		WARNING(1 shl 1),
		ERROR(1 shl 0),
		ALL(0.inv())
	}

	private fun log(level: Int, text: String)
	{
		callback(level, text)
	}

	fun d(text: String) = log(Level.DEBUG.value, text)
	fun v(text: String) = log(Level.VERBOSE.value, text)
	fun i(text: String) = log(Level.INFO.value, text)
	fun w(text: String) = log(Level.WARNING.value, text)
	fun e(text: String) = log(Level.ERROR.value, text)
}

private fun maxAbs(a: Short, b: Short) = if(abs(a.toInt()) > abs(b.toInt())) a else b

private val CONTROLLER_TOUCHES_MAX = 2 // must be the same as CHIAKI_CONTROLLER_TOUCHES_MAX

data class ControllerTouch(
	var x: UShort = 0U,
	var y: UShort = 0U,
	var id: Byte = -1 // -1 = up
)

data class ControllerState constructor(
	var buttons: UInt = 0U,
	var l2State: UByte = 0U,
	var r2State: UByte = 0U,
	var leftX: Short = 0,
	var leftY: Short = 0,
	var rightX: Short = 0,
	var rightY: Short = 0,
	private var touchIdNext: UByte = 0U,
	var touches: Array<ControllerTouch> = arrayOf(ControllerTouch(), ControllerTouch()),
	var gyroX: Float = 0.0f,
	var gyroY: Float = 0.0f,
	var gyroZ: Float = 0.0f,
	var accelX: Float = 0.0f,
	var accelY: Float = 1.0f,
	var accelZ: Float = 0.0f,
	var orientX: Float = 0.0f,
	var orientY: Float = 0.0f,
	var orientZ: Float = 0.0f,
	var orientW: Float = 1.0f
){
	companion object
	{
		val BUTTON_CROSS 		= (1 shl 0).toUInt()
		val BUTTON_MOON 		= (1 shl 1).toUInt()
		val BUTTON_BOX 			= (1 shl 2).toUInt()
		val BUTTON_PYRAMID 		= (1 shl 3).toUInt()
		val BUTTON_DPAD_LEFT 	= (1 shl 4).toUInt()
		val BUTTON_DPAD_RIGHT	= (1 shl 5).toUInt()
		val BUTTON_DPAD_UP 		= (1 shl 6).toUInt()
		val BUTTON_DPAD_DOWN 	= (1 shl 7).toUInt()
		val BUTTON_L1 			= (1 shl 8).toUInt()
		val BUTTON_R1 			= (1 shl 9).toUInt()
		val BUTTON_L3			= (1 shl 10).toUInt()
		val BUTTON_R3			= (1 shl 11).toUInt()
		val BUTTON_OPTIONS		= (1 shl 12).toUInt()
		val BUTTON_SHARE 		= (1 shl 13).toUInt()
		val BUTTON_TOUCHPAD		= (1 shl 14).toUInt()
		val BUTTON_PS			= (1 shl 15).toUInt()
		val TOUCHPAD_WIDTH: UShort = 1920U
		val TOUCHPAD_HEIGHT: UShort = 942U
	}

	infix fun or(o: ControllerState) = ControllerState(
		buttons = buttons or o.buttons,
		l2State = maxOf(l2State, o.l2State),
		r2State = maxOf(r2State, o.r2State),
		leftX = maxAbs(leftX, o.leftX),
		leftY = maxAbs(leftY, o.leftY),
		rightX = maxAbs(rightX, o.rightX),
		rightY = maxAbs(rightY, o.rightY),
		touches = touches.zip(o.touches) { a, b -> if(a.id >= 0) a else b }.toTypedArray(),
		gyroX = gyroX,
		gyroY = gyroY,
		gyroZ = gyroZ,
		accelX = accelX,
		accelY = accelY,
		accelZ = accelZ,
		orientX = orientX,
		orientY = orientY,
		orientZ = orientZ,
		orientW = orientW
	)

	override fun equals(other: Any?): Boolean
	{
		if(this === other) return true
		if(javaClass != other?.javaClass) return false

		other as ControllerState

		if(buttons != other.buttons) return false
		if(l2State != other.l2State) return false
		if(r2State != other.r2State) return false
		if(leftX != other.leftX) return false
		if(leftY != other.leftY) return false
		if(rightX != other.rightX) return false
		if(rightY != other.rightY) return false
		if(touchIdNext != other.touchIdNext) return false
		if(!touches.contentEquals(other.touches)) return false
		if(gyroX != other.gyroX) return false
		if(gyroY != other.gyroY) return false
		if(gyroZ != other.gyroZ) return false
		if(accelX != other.accelX) return false
		if(accelY != other.accelY) return false
		if(accelZ != other.accelZ) return false
		if(orientX != other.orientX) return false
		if(orientY != other.orientY) return false
		if(orientZ != other.orientZ) return false
		if(orientW != other.orientW) return false

		return true
	}

	override fun hashCode(): Int
	{
		var result = buttons.hashCode()
		result = 31 * result + l2State.hashCode()
		result = 31 * result + r2State.hashCode()
		result = 31 * result + leftX
		result = 31 * result + leftY
		result = 31 * result + rightX
		result = 31 * result + rightY
		result = 31 * result + touchIdNext.hashCode()
		result = 31 * result + touches.contentHashCode()
		result = 31 * result + gyroX.hashCode()
		result = 31 * result + gyroY.hashCode()
		result = 31 * result + gyroZ.hashCode()
		result = 31 * result + accelX.hashCode()
		result = 31 * result + accelY.hashCode()
		result = 31 * result + accelZ.hashCode()
		result = 31 * result + orientX.hashCode()
		result = 31 * result + orientY.hashCode()
		result = 31 * result + orientZ.hashCode()
		result = 31 * result + orientW.hashCode()
		return result
	}

	fun startTouch(x: UShort, y: UShort): UByte? =
		touches
			.find { it.id < 0 }
			?.also {
				it.id = touchIdNext.toByte()
				it.x = x
				it.y = y
				touchIdNext = ((touchIdNext + 1U) and 0x7fU).toUByte()
			}?.id?.toUByte()

	fun stopTouch(id: UByte)
	{
		touches.find {
			it.id >= 0 && it.id == id.toByte()
		}?.let {
			it.id = -1
		}
	}

	fun setTouchPos(id: UByte, x: UShort, y: UShort): Boolean
		= touches.find {
			it.id >= 0 && it.id == id.toByte()
		}?.let {
			val r = it.x != x || it.y != y
			it.x = x
			it.y = y
			r
		} ?: false
}

class QuitReason(val value: Int)
{
	override fun toString() = ChiakiNative.quitReasonToString(value)

	val isError = ChiakiNative.quitReasonIsError(value)
}

sealed class Event
object ConnectedEvent: Event()
data class LoginPinRequestEvent(val pinIncorrect: Boolean): Event()
data class QuitEvent(val reason: QuitReason, val reasonString: String?): Event()
data class RumbleEvent(val left: UByte, val right: UByte): Event()
// DUALPLAY: tipo + 10 bytes por gatillo, tal cual los manda la PS5.
// DUALPLAY: fuerza de rumble (0..65535) derivada de la háptica de la PS5 en modo DualSense.
// DUALPLAY: PCM crudo de háptica de la PS5 (estéreo int16 little-endian a 3000 Hz).
class HapticFrameEvent(val pcm: ByteArray, val receivedNs: Long = System.nanoTime()): Event() {
    internal var routed = false
}
// NIXANI: left = heavy motor, right = light motor (0..65535), derived from the PS5 haptics bands.
class HapticRumbleEvent(val left: Int, val right: Int): Event()
{
	val strength: Int get() = maxOf(left, right)
}
class TriggerEffectsEvent(val typeLeft: Int, val typeRight: Int, val left: ByteArray, val right: ByteArray): Event()
/** NIXANI: the PS5's own Vibration (trigger = false) or Adaptive Trigger (true) Intensity: 0 Off, 1 Strong, 2 Medium, 3 Weak. */
class DualSenseIntensityEvent(val trigger: Boolean, val level: Int): Event()
/** NIXANI lightbar: the lightbar colour the PS5 game set (CHIAKI_EVENT_LED_COLOR), each 0..255. */
class LedColorEvent(val red: Int, val green: Int, val blue: Int): Event()
/** NIXANI v40: automatic registration finished (ConnectInfo.autoRegist); the host holds the registration keys, never log them. */
class AutoRegistEvent(val host: RegistHost): Event()

class CreateError(val errorCode: ErrorCode): Exception("Failed to create a native object: $errorCode")

/**
 * NIXANI: PSN (away-from-home) connection steps, as in chiaki-ng's StreamSession::ConnectPsnConnection.
 * connect() blocks for 10-30 s, so call it off the main thread. The returned handle goes to Session (which then owns it) or free().
 */
object PsnHolepunch
{
	/** NIXANI: file the native crash handler writes its note to (call once at app start; loads the native library). */
	fun setCrashNotePath(path: String) = ChiakiNative.setCrashNotePath(path)

	fun setCaBundle(path: String) = ChiakiNative.setCaBundle(path)

	fun setDiagLogPath(path: String) = ChiakiNative.setDiagLogPath(path)
	fun selfTest() = ChiakiNative.holepunchSelfTest()
	fun lastStage(): String = ChiakiNative.holepunchLastStage()

	/** Thrown when the PSN connection steps fail; stage says which step. */
	class ConnectError(val stage: String, val errorCode: ErrorCode): Exception("PSN connection failed at '" + stage + "': " + errorCode)

	/** Returns the native holepunch handle; throws ConnectError on failure. logFile (optional) also receives the log lines. */
	fun connect(token: String, duid: String, ps5: Boolean, logFile: String? = null): Long
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.holepunchConnect(result, token, duid, ps5, logFile)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess || result.ptr == 0L)
			throw ConnectError(ChiakiNative.holepunchLastStage(), errorCode)
		return result.ptr
	}

	fun cancel() = ChiakiNative.holepunchCancel()
	/** NIXANI: Settings > Fast connect (native side). */
	fun setFastConnect(enabled: Boolean) = ChiakiNative.setFastConnect(enabled)
	fun setLocalFeedbackInterval(ms: Int) = ChiakiNative.setLocalFeedbackInterval(ms)
	fun setInputDscp(enabled: Boolean) = ChiakiNative.setInputDscp(enabled)
	fun setBeta49Recovery(enabled: Boolean) = ChiakiNative.setBeta49Recovery(enabled)
	fun setPsnSessionMarker(path: String) = ChiakiNative.setPsnSessionMarker(path)
	fun closeSavedPsnSession(token: String, sessionId: String): Int = ChiakiNative.closeSavedPsnSession(token, sessionId)
	/** NIXANI: Settings > Low latency mode (native decoder/audio side). */
	fun setLowLatency(enabled: Boolean) = ChiakiNative.setLowLatency(enabled)
	fun setAudioBufferMs(ms: Int) = ChiakiNative.setAudioBufferMs(ms.coerceIn(10, 80))
	fun setSwapStereo(enabled: Boolean) = ChiakiNative.setSwapStereo(enabled)
	/** NIXANI v37: auto-pause mutes / unmutes the stream audio. */
	fun setAudioMuted(muted: Boolean) = ChiakiNative.setAudioMuted(muted)
	fun setAudioVolume(percent: Int) = ChiakiNative.setAudioVolume(percent.coerceIn(0, 100))
	/** NIXANI v37: ask the console for a keyframe when a frame is lost (applies to the next session). */
	fun setIdrOnLoss(enabled: Boolean) = ChiakiNative.setIdrOnLoss(enabled)
	/** NIXANI: fetch the STUN server lists ahead of a connection (blocking). */
	fun prewarm() = ChiakiNative.holepunchPrewarm()
	/** NIXANI: 0 = unknown network (short UPnP wait), 1 = no UPnP router here (skip), 2 = router known (full wait). */
	fun setUpnpPolicy(policy: Int) = ChiakiNative.setUpnpPolicy(policy)
	/** NIXANI: -1 = no result yet, 0 = no UPnP router, 1 = router found. */
	fun upnpLastResult(): Int = ChiakiNative.upnpLastResult()
	/** NIXANI: blocking UPnP probe (up to ~7 s). */
	fun upnpProbe() = ChiakiNative.upnpProbe()
	/** NIXANI: highest packet loss (0..1) reported to the console, applied to the next session. */
	fun setPacketLossMax(maxLoss: Double) = ChiakiNative.setPacketLossMax(maxLoss)
	fun free(ptr: Long) = ChiakiNative.holepunchFree(ptr)
}

class Session(connectInfo: ConnectInfo, logFile: String?, logVerbose: Boolean, holepunchPtr: Long = 0L, psnAccountId: ByteArray? = null)
{
	interface EventCallback
	{
		fun sessionEvent(event: Event)
	}

	private val handle = NativeHandle() // NIXANI: see NativeHandle (the pointer is shared with other threads)
	@Volatile private var started = false
	var eventCallback: ((event: Event) -> Unit)? = null

	init
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.sessionCreate(result, connectInfo, logFile, logVerbose, this, holepunchPtr, psnAccountId)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess)
			throw CreateError(errorCode)
		handle.set(result.ptr)
	}

	/** NIXANI: false once [stop]/[dispose] ran. */
	val isAlive: Boolean get() = handle.isOpen

	fun start(): ErrorCode
	{
		val code = handle.use(ErrorCode(1)) { ErrorCode(ChiakiNative.sessionStart(it)) }
		if(code.isSuccess)
			started = true
		return code
	}

	/** NIXANI: status overlay counters, see chiaki-jni.c sessionGetStreamStats. */
	fun getStreamStats(): LongArray?
	{
		return handle.use(null) { ChiakiNative.sessionGetStreamStats(it) }
	}

	/** NIXANI: a line in this session's log (Settings > Session Logs). level: 0 info, 1 warning, 2 error. */
	fun log(level: Int, text: String)
	{
		handle.use(Unit) { ChiakiNative.sessionLog(it, level, text) }
	}

	/** Asks the session to stop. Safe to call again and after [dispose]. */
	fun stop() = handle.use(ErrorCode(0)) { ErrorCode(ChiakiNative.sessionStop(it)) }

	/**
	 * Joins the session thread and frees the native session. Idempotent. The pointer is taken away from every other thread first
	 * (their calls become no-ops), the join runs on the caller's thread (it can take seconds: use a background thread), and the
	 * memory is only freed after calls already inside native code have returned.
	 */
	fun dispose()
	{
		val ptr = handle.close()
		if(ptr == 0L)
			return
		if(started)
			ChiakiNative.sessionJoin(ptr) // a session whose start() failed has no thread to join
		handle.awaitIdle()
		ChiakiNative.sessionFree(ptr)
	}

	private fun event(event: Event)
	{
		// NIXANI: runs on native threads; an exception here would otherwise be left pending in JNI and take the whole app down
		try { eventCallback?.let { it(event) } }
		catch(e: Throwable) { android.util.Log.e("DualPlay", "Session event " + event.javaClass.simpleName + " failed", e) }
	}

	private fun eventConnected()
	{
		event(ConnectedEvent)
	}

	private fun eventLoginPinRequest(pinIncorrect: Boolean)
	{
		event(LoginPinRequestEvent(pinIncorrect))
	}

	private fun eventQuit(reasonValue: Int, reasonString: String?)
	{
		event(QuitEvent(QuitReason(reasonValue), reasonString))
	}

	private fun eventRumble(left: Int, right: Int)
	{
		event(RumbleEvent(left.toUByte(), right.toUByte()))
	}

	private fun eventHapticFrame(pcm: ByteArray, receivedNs: Long): Boolean
    {
        val callback = eventCallback ?: return false
        return try { val frame = HapticFrameEvent(pcm, receivedNs); callback(frame); frame.routed }
        catch(e: Throwable) { android.util.Log.e("DualPlay", "Haptic frame event failed", e); false }
    }

	private fun eventHapticRumble(left: Int, right: Int)
	{
		event(HapticRumbleEvent(left, right))
	}

	private fun eventTriggerEffects(typeLeft: Int, typeRight: Int, left: ByteArray, right: ByteArray)
	{
		event(TriggerEffectsEvent(typeLeft, typeRight, left, right))
	}

	private fun eventRegist(host: RegistHost)
	{
		event(AutoRegistEvent(host))
	}

	private fun eventDualSenseIntensity(kind: Int, level: Int)
	{
		event(DualSenseIntensityEvent(kind == 1, level))
	}

	private fun eventLedColor(red: Int, green: Int, blue: Int)
	{
		event(LedColorEvent(red, green, blue))
	}

	fun setSurface(surface: Surface?)
	{
		handle.use(Unit) { ChiakiNative.sessionSetSurface(it, surface) }
	}

	fun hasVideoDecoder(): Boolean =
		handle.use(false) { ChiakiNative.sessionHasVideoDecoder(it) }

	/** NIXANI v34: asks the console for a keyframe (after the decoder restarted). */
	/** NIXANI v38: reopens the audio output if a call or route change killed it. */
	fun checkAudioOutput(why: String)
	{
		handle.use(Unit) { ChiakiNative.checkAudioOutput(it, why) }
	}

	fun syncAudioAfterResume(why: String)
	{
		handle.use(Unit) { ChiakiNative.syncAudioAfterResume(it, why) }
	}

	fun updateRttWifiSnapshot(rssi: Int?, linkMbps: Int?, freqMhz: Int?) {
        handle.use(Unit) { ChiakiNative.sessionUpdateRttWifiSnapshot(it, rssi ?: -32768, linkMbps ?: -1, freqMhz ?: -1) }
    }

    fun requestIdr()
	{
		handle.use(Unit) { ChiakiNative.sessionRequestIdr(it) }
	}

	fun setControllerState(controllerState: ControllerState, sourceAgeUs: Long = -1)
	{
		handle.use(Unit) { ChiakiNative.sessionSetControllerState(it, controllerState, sourceAgeUs) }
	}

	fun requestConsoleSleep(): Boolean = handle.use(false) { ChiakiNative.sessionRequestConsoleSleep(it) }

	fun setLoginPin(pin: String)
	{
		handle.use(Unit) { ChiakiNative.sessionSetLoginPin(it, pin) }
	}

	// DUALPLAY: micrófono. `muted` de micToggle es el estado ACTUAL antes de conmutar (como el escritorio).
	fun micConnect()
	{
		handle.use(Unit) { ChiakiNative.sessionMicConnect(it) }
	}

	fun micToggle(muted: Boolean)
	{
		handle.use(Unit) { ChiakiNative.sessionMicToggle(it, muted) }
	}

	/** 960 `short`: 480 muestras estéreo intercaladas a 48 kHz. */
	fun micFrame(pcm: ShortArray)
	{
		handle.use(Unit) { ChiakiNative.sessionMicFrame(it, pcm) }
	}
}

data class DiscoveryHost(
	val state: State,
	val hostRequestPort: UShort,
	val hostAddr: String?,
	val systemVersion: String?,
	val deviceDiscoveryProtocolVersion: String?,
	val hostName: String?,
	val hostType: String?,
	val hostId: String?,
	val runningAppTitleid: String?,
	val runningAppName: String?)
{
	enum class State
	{
		UNKNOWN,
		READY,
		STANDBY
	}
	
	val isPS5 get() = deviceDiscoveryProtocolVersion == "00030010"
}


data class DiscoveryServiceOptions(
	val hostsMax: ULong,
	val hostDropPings: ULong,
	val pingMs: ULong,
	val sendAddr: InetSocketAddress
)

class DiscoveryService(
	options: DiscoveryServiceOptions,
	val callback: ((hosts: List<DiscoveryHost>) -> Unit)?)
{
	companion object
	{
		fun wakeup(service: DiscoveryService?, host: String, userCredential: ULong, ps5: Boolean) =
			ChiakiNative.discoveryServiceWakeup(service?.nativePtr ?: 0, host, userCredential.toLong(), ps5)
	}

	private var nativePtr: Long

	init
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.discoveryServiceCreate(result, options, this)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess)
			throw CreateError(errorCode)
		nativePtr = result.ptr
	}

	fun dispose()
	{
		if(nativePtr == 0L)
			return
		ChiakiNative.discoveryServiceFree(nativePtr)
		nativePtr = 0L
	}

	private fun hostsUpdated(hosts: Array<DiscoveryHost>)
	{
		val hostsList = hosts.toList()
		Log.i("Chiaki", "got hosts from native: $hostsList")
		callback?.let { it(hostsList) }
	}

}

@Parcelize
data class RegistInfo(
	val target: Target,
	val host: String,
	val broadcast: Boolean,
	val psnOnlineId: String?,
	val psnAccountId: ByteArray?,
	val pin: Int
): Parcelable
{
	companion object
	{
		const val ACCOUNT_ID_SIZE = 8
	}
}

data class RegistHost(
	val target: Target,
	val apSsid: String,
	val apBssid: String,
	val apKey: String,
	val apName: String,
	val serverMac: ByteArray,
	val serverNickname: String,
	val rpRegistKey: ByteArray,
	val rpKeyType: UInt,
	val rpKey: ByteArray
)

sealed class RegistEvent
object RegistEventCanceled: RegistEvent()
object RegistEventFailed: RegistEvent()
class RegistEventSuccess(val host: RegistHost): RegistEvent()

class Regist(
	info: RegistInfo,
	log: ChiakiLog,
	val callback: (RegistEvent) -> Unit
)
{
	private var nativePtr: Long

	init
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.registStart(result, info, log, this)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess)
			throw CreateError(errorCode)
		nativePtr = result.ptr
	}

	fun stop()
	{
		ChiakiNative.registStop(nativePtr)
	}

	fun dispose()
	{
		if(nativePtr == 0L)
			return
		ChiakiNative.registFree(nativePtr)
		nativePtr = 0L
	}

	private fun event(event: RegistEvent)
	{
		callback(event)
	}
}
