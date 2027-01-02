package com.hdrdualcontroller.app.common

import org.junit.Assert.assertEquals
import org.junit.Test

class Ps4HardwareModelTest {
    @Test fun onlyExplicitHardwareEvidenceIdentifiesPro() {
        val unknown = Ps4HardwareModel.UNKNOWN
        assertEquals(unknown, Ps4HardwareModel.fromReportedType("PS4"))
        assertEquals(unknown, Ps4HardwareModel.fromReportedType("BLUE-LOCK PS4 Pro"))
        assertEquals(unknown, Ps4HardwareModel.fromReportedType("1080p"))
        assertEquals(unknown, Ps4HardwareModel.fromReportedType("10.01"))
        assertEquals(unknown, Ps4HardwareModel.fromReportedType(null))
        assertEquals(Ps4HardwareModel.PRO, Ps4HardwareModel.fromReportedType("PS4 Pro"))
        assertEquals(Ps4HardwareModel.PRO, Ps4HardwareModel.fromReportedType("CUH-7215B"))
        assertEquals(Ps4HardwareModel.STANDARD, Ps4HardwareModel.fromReportedType("CUH-2215B"))
        assertEquals(Ps4HardwareModel.STANDARD, Ps4HardwareModel.fromReportedType("PS4 Slim"))
    }

    @Test fun explicitConfirmationWinsAndPs5NeverBecomesPs4() {
        val auto = Ps4HardwareModel.UNKNOWN
        val pro = Ps4HardwareModel.PRO
        val standard = Ps4HardwareModel.STANDARD
        assertEquals("PS4", Ps4HardwareModel.label(false, auto, auto, auto))
        assertEquals("PS4 Pro", Ps4HardwareModel.label(false, auto, pro, auto))
        assertEquals("PS4 Pro", Ps4HardwareModel.label(false, auto, auto, pro))
        assertEquals("PS4 / Slim", Ps4HardwareModel.label(false, standard, pro, pro))
        assertEquals("PS5", Ps4HardwareModel.label(true, pro, pro, pro))
    }
}
