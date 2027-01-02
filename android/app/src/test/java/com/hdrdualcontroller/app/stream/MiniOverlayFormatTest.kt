package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniOverlayFormatTest {
	@Test fun compactBarKeepsOnlyActualMeasurements() {
		assertEquals("RTT 2.0 ms · BT 6.2 Mbps · Pad 70%", MiniOverlayFormat.compactBar("RTT 2.0 ms | BT 6.2 Mbps | Battery 70% | Network --"))
	}
	@Test fun labelsStayComplete() {
		val lines = MiniOverlayFormat.lines("59.8", "18.40", "32", "0.0", "70%", "Wi-Fi")
		assertEquals(listOf(
			"FPS 59.8", "Received 18.40 Mbps", "RTT 32 ms", "Loss 0.0%", "Battery 70%", "Network Wi-Fi"
		), lines)
		assertTrue(lines.all(MiniOverlayFormat::intact))
		assertFalse(MiniOverlayFormat.intact("Batter"))
		assertFalse(MiniOverlayFormat.intact("Netw"))
		assertFalse(MiniOverlayFormat.intact("Loss 0"))
	}

	@Test fun batteryDoesNotInventOrHoldAReading() {
		assertEquals("79%", MiniOverlayFormat.batteryValue(true, 79, false))
		assertEquals("79% ⚡", MiniOverlayFormat.batteryValue(true, 79, true))
        assertEquals("--", MiniOverlayFormat.batteryValue(true, null, true))
		assertEquals("--", MiniOverlayFormat.batteryValue(false, 79, true))
		assertEquals("--", MiniOverlayFormat.batteryValue(true, null, false))
	}

	@Test fun networkKeepsLastLiveLabel() {
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue("Wi-Fi", null))
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue(null, "Wi-Fi"))
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue("Unknown", "Wi-Fi"))
		assertEquals("--", MiniOverlayFormat.networkValue(null, null))
	}

	@Test fun miniShowsMeasuredDecodeTimeWithoutChangingOtherFields() {
        assertEquals("RTT 2.0 ms | DT 3.76 ms | 59.9 FPS", MiniOverlayFormat.bar(null, "2.0", null, null, "59.9", null, null, "3.76"))
        assertEquals("59.9 FPS", MiniOverlayFormat.bar(null, null, null, null, "59.9", null, null, "--"))
    }
	@Test fun horizontalBarOmitsUnknownFieldsAndNeverWraps() {
		val bar = MiniOverlayFormat.bar(
			pipeline = MiniOverlayFormat.pipelineLabel("1080p", "HEVC-HDR", fsr = true, gles = true),
			rttMs = "2.0",
			bitrateMbps = "3.30",
			lossPercent = "0.00",
			fps = "60.0",
			battery = "90%",
			network = "Wi-Fi")
		assertEquals("1080p (GLES, FSR, HEVC-HDR) | RTT 2.0 ms | BT 3.30 Mbps | Loss 0.00% | 60.0 FPS | Battery 90% | Wi-Fi", bar)
		assertTrue(MiniOverlayFormat.intactBar(bar))
		assertFalse(bar.contains('\n'))
		val partial = MiniOverlayFormat.bar(null, "12", null, null, "59.8", "--", "Unknown")
		assertEquals("RTT 12 ms | 59.8 FPS", partial)
		assertTrue(MiniOverlayFormat.intactBar(partial))
	}
    @Test fun decodeUsesFreshMatchedSamplesAndNeverFallsBackToOldStartupWindow() {
        assertEquals(null, MiniOverlayFormat.liveDecodeMs(114190L, 1L, 60.0))
        assertEquals(null, MiniOverlayFormat.liveDecodeMs(null, 60L, 60.0))
        assertEquals(null, MiniOverlayFormat.liveDecodeMs(4300L, 60L, 0.0))
        assertEquals(4.3, MiniOverlayFormat.liveDecodeMs(4300L, 60L, 60.0)!!, 0.001)
        assertEquals(51.32, MiniOverlayFormat.liveDecodeMs(51320L, 60L, 60.0)!!, 0.001)
    }
    @Test fun hdrLabelRequiresDecoderOutputMetadata() {
        assertEquals("HEVC HDR requested", MiniOverlayFormat.hdrCodecLabel(0L))
        assertEquals("HEVC HDR unconfirmed", MiniOverlayFormat.hdrCodecLabel(1L))
        assertEquals("HEVC+HDR", MiniOverlayFormat.hdrCodecLabel(2L))
    }
}
