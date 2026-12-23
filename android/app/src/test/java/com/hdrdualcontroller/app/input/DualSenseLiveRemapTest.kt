// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSenseLiveRemapTest
{
	@Test fun edgeRearButtonsPersistAndApply()
	{
		val mapped = ControllerProfile()
			.withTarget(MapSource.EDGE_LEFT_BACK, PsButton.CROSS)
			.withTarget(MapSource.EDGE_RIGHT_BACK, PsButton.MOON)
			.withTarget(MapSource.EDGE_LEFT_FN, PsButton.L1)
			.withTarget(MapSource.EDGE_RIGHT_FN, PsButton.R1)
			.withTarget(MapSource.CROSS, PsButton.BOX)
		val restored = ControllerProfile.parse(mapped.serialize())
		assertEquals(PsButton.CROSS, restored.target(MapSource.EDGE_LEFT_BACK))
		assertEquals(PsButton.MOON, restored.target(MapSource.EDGE_RIGHT_BACK))
		assertEquals(PsButton.L1, restored.target(MapSource.EDGE_LEFT_FN))
		assertEquals(PsButton.R1, restored.target(MapSource.EDGE_RIGHT_FN))
		assertEquals(PsButton.BOX, restored.target(MapSource.CROSS))
		val leftBack = restored.remap(ControllerState(), DualSenseEdge.Button.LEFT_PADDLE.bit)
		assertEquals(ControllerState.BUTTON_CROSS, leftBack.buttons)
		val fn = restored.remap(ControllerState(), DualSenseEdge.Button.LEFT_FN.bit or DualSenseEdge.Button.RIGHT_FN.bit)
		assertEquals(ControllerState.BUTTON_L1 or ControllerState.BUTTON_R1, fn.buttons)
	}

	@Test fun resetToDefaultClearsFrontAndRear()
	{
		val mapped = ControllerProfile()
			.withTarget(MapSource.CROSS, PsButton.MOON)
			.withTarget(MapSource.EDGE_LEFT_BACK, PsButton.CROSS)
		assertTrue(!mapped.isDefault)
		val reset = ControllerProfile()
		assertTrue(reset.isDefault)
		assertEquals(PsButton.CROSS, reset.target(MapSource.CROSS))
		assertNull(reset.target(MapSource.EDGE_LEFT_BACK))
		assertEquals("", reset.serialize())
	}

	@Test fun liveSnapshotUsesRealAnalogPercents()
	{
		val snap = LiveMath.snapshot(ControllerState(l2State = 92U, r2State = 184U, leftX = 8000, leftY = 0), 0)
		assertEquals(92, snap.l2)
		assertEquals(184, snap.r2)
		assertTrue(snap.left > 0.2f)
		assertEquals(0f, snap.right)
	}
}
