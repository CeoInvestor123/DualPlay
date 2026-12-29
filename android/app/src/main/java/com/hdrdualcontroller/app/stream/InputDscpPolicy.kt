// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Controller input first applies only on Wi-Fi. Ethernet is left unchanged. */
internal object InputDscpPolicy
{
	fun enabled(toggle: Boolean, wifi: Boolean) = toggle && wifi
}
