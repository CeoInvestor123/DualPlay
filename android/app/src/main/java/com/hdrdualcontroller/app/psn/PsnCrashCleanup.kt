package com.hdrdualcontroller.app.psn

import android.content.Context
import com.hdrdualcontroller.app.lib.PsnHolepunch
import java.io.File

/** Closes a PSN remote-play session left behind when the process crashed. */
object PsnCrashCleanup
{
	fun marker(context: Context) = File(context.filesDir, "psn-session-marker")

	fun install(context: Context)
	{
		PsnHolepunch.setPsnSessionMarker(marker(context).absolutePath)
	}

	fun closeLeftover(context: Context)
	{
		val file = marker(context)
		if(!file.isFile)
			return
		val sessionId = runCatching { file.readText().trim() }.getOrNull().orEmpty()
		if(sessionId.isEmpty())
		{
			file.delete()
			return
		}
		runCatching {
			PsnRemote.ensureCaBundle(context)
			val token = PsnRemote.validToken(context)
			PsnHolepunch.closeSavedPsnSession(token, sessionId)
		}
		file.delete()
		PsnDiag.log("Closed a PSN session left by the previous crash")
	}
}
