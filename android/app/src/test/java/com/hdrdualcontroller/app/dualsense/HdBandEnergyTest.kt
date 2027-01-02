package com.hdrdualcontroller.app.dualsense
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
class HdBandEnergyTest {
    @Test fun silenceAndSpectralBandClassification() {
        val meter = HdBandEnergy()
        repeat(3000) { meter.add(0.0,0.0) }
        assertTrue(meter.energies().all { it == 0.0 })
        for((hz,band) in listOf(0 to 0,250 to 1,800 to 2)) {
            meter.reset()
            repeat(3000) { val s = if(hz==0) 0.5 else sin(2*PI*hz*it/3000); meter.add(s,-s) }
            val e=meter.energies()
            assertTrue(e[band] > e.filterIndexed { i,_ -> i != band }.sum())
        }
    }
}
