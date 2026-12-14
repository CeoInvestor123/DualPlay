// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import android.util.Log
import com.hdrdualcontroller.app.common.LogManager
import com.hdrdualcontroller.app.common.MacAddress
import com.hdrdualcontroller.app.common.RegisteredHost
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.lib.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NIXANI v40: automatic (PIN-less) registration of a discovered console, as chiaki-ng 1.9.4 QmlBackend::autoRegister.
 * Opens a PSN connection to the console (same holepunch steps and waits as Play over Internet), creates a session with
 * ConnectInfo.autoRegist: the lib registers over RUDP with the PSN account id, sends the registered host (AutoRegistEvent) and
 * quits. The host is saved to Room only when its MAC is the console the user tapped. Blocking: call from a background thread.
 * Logs use the "Register:" prefix; tokens, account ids and registration keys are never logged.
 */
object PsnAutoRegister
{
	private const val TAG = "NixaniRegister"
	private const val REGIST_WAIT_SEC = 60L

	sealed class Result
	{
		data class Saved(val nickname: String): Result()
		data class NotMainPs4(val nickname: String): Result()
		object WrongConsole: Result()
		object NotSignedIn: Result()
		data class Failed(val reason: String): Result()
	}

	@Volatile private var cancelled = false

	fun cancel()
	{
		cancelled = true
		PsnHolepunch.cancel()
	}

	fun run(context: Context, console: PsnRemoteConsole, discoveredName: String?, discoveredHostId: String?, discoveredIsPS5: Boolean): Result
	{
		val app = context.applicationContext
		cancelled = false
		val logFile = LogManager(app).createNewFile()
		fun log(text: String)
		{
			Log.i(TAG, text)
			PsnDiag.log(text)
			runCatching { logFile.file.appendText("[I] " + text + "\n") }
		}
		val t0 = android.os.SystemClock.elapsedRealtime()
		log("Register: automatic registration (no PIN) of '" + (discoveredName ?: "?") + "' (" + (if(discoveredIsPS5) "PS5" else "PS4") +
			") through PSN console '" + console.name + "'" + (if(console.synthetic) " (primary PS4)" else ""))
		var hp = 0L
		var session: Session? = null
		try
		{
			PsnDiag.init(app)
			PsnRemote.ensureCaBundle(app)
			val token = try { PsnRemote.validToken(app) } catch(e: PsnRemote.NotSignedInException) { log("Register: not signed in to PSN"); return Result.NotSignedIn }
			val accountId = PsnRemote.accountIdBytes(app)
			PsnHolepunch.setFastConnect(com.hdrdualcontroller.app.common.Preferences(app).fastConnect)
			hp = PsnHolepunch.connect(token, console.duid, console.isPS5, logFile.file.absolutePath)
			log("Register: PSN connection ready after " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms, registering over RUDP")
			if(cancelled)
				return Result.Failed("canceled")
			var registered: RegistHost? = null
			var quit: QuitEvent? = null
			val done = CountDownLatch(1)
			// A small H264 profile: the session never streams (it quits right after the registration).
			val profile = ConnectVideoProfile(1280, 720, 30, 5000, Codec.CODEC_H264)
			val info = ConnectInfo(console.isPS5, "PSN", ByteArray(0x10), ByteArray(0x10), profile, false, false, psnDuid = console.duid, autoRegist = true)
			val s = Session(info, logFile.file.absolutePath, false, hp, accountId)
			hp = 0L // the session owns the holepunch handle now
			session = s
			s.eventCallback = { event ->
				when(event)
				{
					is AutoRegistEvent -> { registered = event.host; done.countDown() }
					is QuitEvent -> { quit = event; done.countDown() }
					else -> {}
				}
			}
			val startCode = s.start()
			if(!startCode.isSuccess)
				return Result.Failed("session start: " + startCode)
			if(!done.await(REGIST_WAIT_SEC, TimeUnit.SECONDS))
			{
				log("Register: no answer from the console after " + REGIST_WAIT_SEC + " s")
				return Result.Failed("timeout")
			}
			val host = registered
			if(host == null)
			{
				val q = quit
				log("Register: automatic registration failed: " + (q?.reason?.toString() ?: "?") + (q?.reasonString?.let { " ($it)" } ?: ""))
				return Result.Failed(q?.reasonString ?: q?.reason?.toString() ?: "failed")
			}
			val outcome = PinlessRegistration.decide(discoveredHostId, discoveredIsPS5, host.serverMac)
			log("Register: console answered as '" + host.serverNickname + "' (" + (if(host.target.isPS5) "PS5" else "PS4") + "), MAC " +
				(if(outcome == PinlessRegistration.Outcome.SAVED) "matches" else "does not match") + " the console on this network")
			when(outcome)
			{
				PinlessRegistration.Outcome.NOT_MAIN_PS4 -> return Result.NotMainPs4(host.serverNickname)
				PinlessRegistration.Outcome.WRONG_CONSOLE -> return Result.WrongConsole
				PinlessRegistration.Outcome.SAVED -> {}
			}
			val db = getDatabase(app)
			val dao = db.registeredHostDao()
			val registeredHost = RegisteredHost(host)
			kotlinx.coroutines.runBlocking {
				dao.deleteByMac(MacAddress(host.serverMac))
				dao.insert(registeredHost)
			}
			log("Register: saved '" + host.serverNickname + "'; local play now works without a PIN (total " +
				(android.os.SystemClock.elapsedRealtime() - t0) + " ms)")
			return Result.Saved(host.serverNickname)
		}
		catch(e: PsnHolepunch.ConnectError)
		{
			log("Register: PSN connection failed at '" + e.stage + "': " + e.errorCode)
			return Result.Failed(e.stage + ": " + e.errorCode)
		}
		catch(e: Exception)
		{
			Log.e(TAG, "Register: automatic registration failed", e)
			log("Register: automatic registration failed: " + (e.message ?: e.javaClass.simpleName))
			return Result.Failed(e.message ?: e.javaClass.simpleName)
		}
		finally
		{
			if(hp != 0L)
				runCatching { PsnHolepunch.free(hp) }
			session?.let { s -> runCatching { s.stop() }; runCatching { s.dispose() } }
			PsnDiag.publishAsync(app)
		}
	}
}
