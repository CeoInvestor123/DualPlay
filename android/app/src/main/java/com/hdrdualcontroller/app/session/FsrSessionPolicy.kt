// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/** Once FSR falls back to direct output, keep that path for the rest of the session. */
internal object FsrSessionPolicy {
    fun timingDue(lastNs: Long, nowNs: Long): Boolean = lastNs == 0L || nowNs - lastNs >= 250_000_000L
	fun useFsr(enabled: Boolean, stickyDirect: Boolean, hdr: Boolean, inputW: Int, inputH: Int, outputW: Int, outputH: Int, sharp: Int = 40): Boolean {
		if(!enabled || stickyDirect) return false
		if(hdr || inputW <= 0 || inputH <= 0) return false
		if(outputW < inputW || outputH < inputH) return false
		val upscale = outputW > inputW || outputH > inputH
		return upscale || sharp > 0
	}
}

/** Requested client render-buffer resolution, never a Remote Play encoder resolution. */
internal enum class UpscaleOutputMode(val value: String, val label: String, val width: Int, val height: Int) {
    DISPLAY("display", "Display size (Auto)", 0, 0),
    QHD("1440p", "2K / 1440p (2560 × 1440)", 2560, 1440),
    UHD("2160p", "4K / 2160p (3840 × 2160)", 3840, 2160);

    companion object {
        fun fromValue(value: String?): UpscaleOutputMode = entries.firstOrNull { it.value == value } ?: DISPLAY
    }

    /** Do not force supersampling on a smaller physical display, on HDR, or without an actual upscale. */
    fun fixedSize(enabled: Boolean, hdr: Boolean, inputW: Int, inputH: Int,
        displayW: Int, displayH: Int): Pair<Int, Int>? {
        if(!enabled || hdr || this == DISPLAY || inputW <= 0 || inputH <= 0) return null
        if(width < inputW || height < inputH || (width == inputW && height == inputH)) return null
        if(maxOf(displayW, displayH) < width || minOf(displayW, displayH) < height) return null
        return width to height
    }
}
