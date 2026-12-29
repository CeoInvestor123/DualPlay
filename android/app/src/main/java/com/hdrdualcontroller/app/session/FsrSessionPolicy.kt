// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/** Once FSR falls back to direct output, keep that path for the rest of the session. */
internal object FsrSessionPolicy {
	fun useFsr(enabled: Boolean, stickyDirect: Boolean, hdr: Boolean, inputW: Int, inputH: Int, outputW: Int, outputH: Int, sharp: Int = 40): Boolean {
		if(!enabled || stickyDirect) return false
		if(hdr || inputW <= 0 || inputH <= 0) return false
		if(outputW < inputW || outputH < inputH) return false
		val upscale = outputW > inputW || outputH > inputH
		return upscale || sharp > 0
	}
}
