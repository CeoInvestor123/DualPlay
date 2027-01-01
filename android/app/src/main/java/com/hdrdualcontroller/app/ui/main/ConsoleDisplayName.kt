// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import com.hdrdualcontroller.app.psn.PinlessRegistration

/** Prefer a registered or discovered console nickname over the generic PSN placeholder. */
internal object ConsoleDisplayName
{
	fun prefer(localName: String?, remoteName: String?): String
	{
		val local = localName?.trim().orEmpty()
		val remote = remoteName?.trim().orEmpty()
		if(isReal(local)) return local
		if(isReal(remote)) return remote
		return local.ifBlank { remote }.ifBlank { "Console" }
	}

	fun isReal(name: String?): Boolean
	{
		val value = name?.trim().orEmpty()
		return value.isNotEmpty() &&
			!value.equals(PinlessRegistration.MAIN_PS4_NAME, ignoreCase = true) &&
			!value.equals("Main", ignoreCase = true) &&
			!value.equals("PS4", ignoreCase = true) &&
			!value.equals("PS5", ignoreCase = true) &&
			!value.equals("Console", ignoreCase = true)
	}
}
