package com.hdrdualcontroller.app.stream

import com.hdrdualcontroller.app.common.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamModePresetsTest
{
	@Test fun competitiveSnapshotMatchesAndCustomDoesNot()
	{
		val competitive = StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 2, false, 40, 15, false)
		assertEquals(StreamModePreset.COMPETITIVE, StreamModePresets.matching(competitive))
		assertEquals("Custom", StreamModePresets.label(competitive.copy(fsr = true)))
		assertNull(StreamModePresets.matching(competitive.copy(audioBufferMs = 22)))
	}

	@Test fun barsFollowTheActualSettings()
	{
		val turbo = StreamModePresets.bars(StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, true, 2, false, 40, 12, false))
		val story = StreamModePresets.bars(StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, false, 0, true, 60, 40, true))
		assertEquals(5, turbo.response)
		assertEquals(5, story.picture)
	}

	@Test fun activeHzLabelUsesOnlyARealSample()
	{
		assertEquals(null, ControllerHzLabel.live(null, connected = true))
		assertEquals(null, ControllerHzLabel.live(240.0, connected = false))
		assertEquals("240 Hz Android active-motion, not hardware polling", ControllerHzLabel.live(240.4, connected = true))
		assertEquals(null, ControllerHzLabel.fromDiagnostics("Active-motion sample rate: Unavailable"))
		assertEquals(
			"198.5 Hz Android active-motion, last session, not hardware polling",
			ControllerHzLabel.fromDiagnostics("Android sample rate: 90\nActive-motion sample rate: 198.5\n"))
	}
}
