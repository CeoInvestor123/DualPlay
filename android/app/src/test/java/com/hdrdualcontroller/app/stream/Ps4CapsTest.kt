// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import com.hdrdualcontroller.app.lib.Codec
import com.hdrdualcontroller.app.lib.ConnectVideoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Ps4CapsTest
{
	@Test
	fun hdr4kHighBitrateIsCapped()
	{
		val p = Ps4Caps.apply(ConnectVideoProfile(3840, 2160, 120, 25000, Codec.CODEC_H265_HDR))
		assertEquals(ConnectVideoProfile(1920, 1080, 60, 15000, Codec.CODEC_H264), p)
		assertTrue(Ps4Caps.pendingLog.single().startsWith("Connect: PS4 target: codec"))
	}

	@Test
	fun withinLimitsIsUnchanged()
	{
		val p0 = ConnectVideoProfile(1280, 720, 60, 10000, Codec.CODEC_H264)
		assertEquals(p0, Ps4Caps.apply(p0))
		assertTrue(Ps4Caps.pendingLog.single().contains("already within PS4 limits"))
	}

	@Test
	fun hevc1080pOnlyChangesCodec()
	{
		val p = Ps4Caps.apply(ConnectVideoProfile(1920, 1080, 60, 15000, Codec.CODEC_H265))
		assertEquals(ConnectVideoProfile(1920, 1080, 60, 15000, Codec.CODEC_H264), p)
	}
}
