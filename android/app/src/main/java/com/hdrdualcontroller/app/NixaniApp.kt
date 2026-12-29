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
		CrashLogger.install(this)
		CrashLogger.startupTasks(this)
		runCatching { com.hdrdualcontroller.app.psn.PsnCrashCleanup.install(this) }
		Thread({
			runCatching { com.hdrdualcontroller.app.psn.PsnCrashCleanup.closeLeftover(this) }
		}, "PsnCrashCleanup").start()
		runCatching { BitrateAuto.beginRadioObservation(this) }
		com.hdrdualcontroller.app.common.MainThreadWatchdog.start()
	}
}
