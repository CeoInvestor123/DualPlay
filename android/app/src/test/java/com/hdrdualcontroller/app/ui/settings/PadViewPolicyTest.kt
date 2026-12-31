package com.hdrdualcontroller.app.ui.settings

import com.hdrdualcontroller.app.input.MapSource
import org.junit.Assert.assertEquals
import org.junit.Test

class PadViewPolicyTest
{
	@Test fun newlyPressedShoulderWinsOverHeldFaceButton() {
		assertEquals(MapSource.L1, PadViewPolicy.newPress(setOf(MapSource.CROSS), setOf(MapSource.CROSS, MapSource.L1), false))
		assertEquals(MapSource.R2, PadViewPolicy.newPress(setOf(MapSource.L1), setOf(MapSource.L1, MapSource.R2), true))
		assertEquals(null, PadViewPolicy.newPress(setOf(MapSource.CROSS), setOf(MapSource.CROSS), true))
		assertEquals(null, PadViewPolicy.newPress(emptySet(), setOf(MapSource.EDGE_LEFT_BACK), false))
	}

    @Test fun mappingPressNeverStealsNavigationOrOpenMenu() {
        val navigation = setOf(MapSource.DPAD_UP, MapSource.DPAD_DOWN, MapSource.DPAD_LEFT,
            MapSource.DPAD_RIGHT, MapSource.CROSS, MapSource.MOON)
        assertEquals(null, PadViewPolicy.directRemapPress(emptySet(), navigation, false))
        assertEquals(MapSource.L1, PadViewPolicy.directRemapPress(emptySet(), navigation + MapSource.L1, false))
        assertEquals(null, PadViewPolicy.directRemapPress(emptySet(), setOf(MapSource.L1), true))
        assertEquals(null, PadViewPolicy.directRemapPress(setOf(MapSource.L1), setOf(MapSource.L1), false))
    }

	@Test fun shouldersAndRearMatchButtons()
	{
		assertEquals(PadView.SHOULDERS, PadViewPolicy.viewFor(MapSource.L1))
		assertEquals(PadView.SHOULDERS, PadViewPolicy.viewFor(MapSource.R2))
		assertEquals(PadView.REAR, PadViewPolicy.viewFor(MapSource.EDGE_LEFT_FN))
		assertEquals(PadView.REAR, PadViewPolicy.viewFor(MapSource.EDGE_RIGHT_BACK))
		assertEquals(PadView.FRONT, PadViewPolicy.viewFor(MapSource.CROSS))
		assertEquals(PadView.REAR, PadViewPolicy.viewForPressed(listOf(MapSource.L1, MapSource.EDGE_LEFT_FN)))
	}
}
