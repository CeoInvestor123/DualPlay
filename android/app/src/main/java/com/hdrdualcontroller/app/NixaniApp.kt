// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app

import android.app.Application
import com.hdrdualcontroller.app.common.CrashLogger
import com.hdrdualcontroller.app.stream.BitrateAuto

/** NIXANI: installs the crash logging before any activity exists. */
class NixaniApp : Application()
{
	override fun onCreate()
	{
		super.onCreate()
		if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
			android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder(android.os.StrictMode.getThreadPolicy())
				.detectDiskReads().detectDiskWrites().detectCustomSlowCalls().penaltyLog().build())
		}
		CrashLogger.install(this)
		CrashLogger.startupTasks(this)
		runCatching { com.hdrdualcontroller.app.psn.PsnCrashCleanup.install(this) }.onFailure { CrashLogger.backgroundFailure(this, "PSN cleanup install", it) }
		Thread({
			runCatching { com.hdrdualcontroller.app.psn.PsnCrashCleanup.closeLeftover(this) }.onFailure { CrashLogger.backgroundFailure(this, "PSN cleanup worker", it) }
		}, "PsnCrashCleanup").start()
		runCatching { BitrateAuto.beginRadioObservation(this) }.onFailure { CrashLogger.backgroundFailure(this, "Radio observation", it) }
		com.hdrdualcontroller.app.common.MainThreadWatchdog.start()
	}
}
