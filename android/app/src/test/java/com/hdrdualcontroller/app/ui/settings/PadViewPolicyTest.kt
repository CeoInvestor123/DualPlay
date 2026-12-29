package com.hdrdualcontroller.app.ui.settings

import com.hdrdualcontroller.app.input.MapSource
import org.junit.Assert.assertEquals
import org.junit.Test

class PadViewPolicyTest
{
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
