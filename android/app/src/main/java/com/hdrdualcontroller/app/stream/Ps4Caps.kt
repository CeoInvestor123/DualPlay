// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import com.hdrdualcontroller.app.lib.Codec
import com.hdrdualcontroller.app.lib.ConnectVideoProfile

/**
 * NIXANI v40: limits of a PS4 stream (local or over PSN). The PS4 streams H264 only (lib/src/launchspec.c sends the codec
 * fields to the PS5 only and chiaki-jni.c already opens an H264 decoder for a PS4), at most 1080p (PS4 Pro; a base PS4 sends
 * 720p) and 60 fps; chiaki's 1080p preset uses 15000 kbps, so higher bitrates are capped there.
 */
object Ps4Caps
{
	const val MAX_WIDTH = 1920
	const val MAX_HEIGHT = 1080
	const val MAX_FPS = 60
	const val MAX_BITRATE_KBPS = 15000

	/** Log lines of the last [apply], written to the session log (Connect:) once the session exists. */
	@Volatile var pendingLog: List<String> = emptyList()

	fun apply(profile: ConnectVideoProfile): ConnectVideoProfile
	{
		var p = profile
		val changes = ArrayList<String>()
		if(p.codec != Codec.CODEC_H264)
		{
			changes += "codec " + p.codec + " -> CODEC_H264"
			p = p.copy(codec = Codec.CODEC_H264)
		}
		if(p.height > MAX_HEIGHT || p.width > MAX_WIDTH)
		{
			changes += "resolution " + p.width + "x" + p.height + " -> " + MAX_WIDTH + "x" + MAX_HEIGHT
			p = p.copy(width = MAX_WIDTH, height = MAX_HEIGHT)
		}
		if(p.maxFPS > MAX_FPS)
		{
			changes += "fps " + p.maxFPS + " -> " + MAX_FPS
			p = p.copy(maxFPS = MAX_FPS)
		}
		if(p.bitrate > MAX_BITRATE_KBPS)
		{
			changes += "bitrate " + p.bitrate + " -> " + MAX_BITRATE_KBPS + " kbps"
			p = p.copy(bitrate = MAX_BITRATE_KBPS)
		}
		pendingLog = listOf("Connect: PS4 target: " + (if(changes.isEmpty()) "profile already within PS4 limits" else changes.joinToString(", ")) +
			" (PS4 limits: H264, " + MAX_WIDTH + "x" + MAX_HEIGHT + ", " + MAX_FPS + " fps, " + MAX_BITRATE_KBPS + " kbps)")
		return p
	}
}
