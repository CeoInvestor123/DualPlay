package com.hdrdualcontroller.app.input

import org.junit.Assert.*
import org.junit.Test

class StickSensitivityBeta25Test {
    @Test fun responsePreservesNeutralDefaultAndFullTravel() {
        assertEquals(0 to 0, ControllerProfile.applySensitivity(0, 0, 150))
        assertEquals(1200 to -300, ControllerProfile.applySensitivity(1200, -300, 100))
        assertEquals(32767 to 0, ControllerProfile.applySensitivity(32767, 0, 50))
        assertEquals(32767 to 0, ControllerProfile.applySensitivity(32767, 0, 150))
        assertTrue(ControllerProfile.applySensitivity(1200, 0, 150).first > 1200)
        assertTrue(ControllerProfile.applySensitivity(1200, 0, 50).first < 1200)
        assertEquals(0 to 0, ControllerProfile.deadZone(100, 0, 5))
    }
    @Test fun sensitivityRoundTripsAndDefaultsRemainCompatible() {
        val profile = ControllerProfile.parse("@dzl=4;@sl=140;@sr=75")
        assertEquals(4, profile.deadZoneLeft)
        assertEquals(140, profile.sensitivityLeft)
        assertEquals(75, profile.sensitivityRight)
        assertEquals(profile.serialize(), ControllerProfile.parse(profile.serialize()).serialize())
        assertEquals(100, ControllerProfile.parse("@dzl=4").sensitivityLeft)
        assertEquals(150, ControllerProfile.parse("@sl=999").sensitivityLeft)
    }
}
