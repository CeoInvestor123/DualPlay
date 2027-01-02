package com.hdrdualcontroller.app.dualsense

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Stereo energy, normalized to signed full scale; 60-frame Hann windows
 * give 50 Hz bins at 3 kHz. Channel powers are summed, never downmixed. */
internal class HdBandEnergy {
    private val n = 60
    private val left = DoubleArray(n)
    private val right = DoubleArray(n)
    private val window = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / n) }
    private val real = Array(n/2+1) { k -> DoubleArray(n) { i -> window[i] * cos(2*PI*k*i/n) } }
    private val imag = Array(n/2+1) { k -> DoubleArray(n) { i -> window[i] * sin(2*PI*k*i/n) } }
    private val power = DoubleArray(3)
    private var cursor = 0
    private var windows = 0
    fun add(l: Double, r: Double) {
        left[cursor] = l; right[cursor] = r
        if(++cursor != n) return
        cursor = 0; windows++
        for(k in 0..n/2) {
            var lr=0.0; var li=0.0; var rr=0.0; var ri=0.0
            val re=real[k]; val im=imag[k]
            for(i in 0 until n) {
                lr += left[i]*re[i]; li += left[i]*im[i]
                rr += right[i]*re[i]; ri += right[i]*im[i]
            }
            val band = if(k < 2) 0 else if(k <= 8) 1 else 2
            val fold = if(k == 0 || k == n/2) 1.0 else 2.0
            power[band] += fold*(lr*lr+li*li+rr*rr+ri*ri)/(n*n*0.375*2.0)
        }
    }
    fun energies() = DoubleArray(3) { power[it]/maxOf(1,windows) }
    fun summary(): String = "[lt100,100to400,gt400Hz]=" + energies().joinToString("/") + " windows=" + windows
    fun reset() { power.fill(0.0); cursor=0; windows=0 }
}
