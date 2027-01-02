package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState
import kotlin.math.abs

/** Only neutralize confirmed releases, never synthesize presses or erase newer events. */
internal object HidReleaseReconciliation {
    data class Result(val motion: Boolean, val keys: Boolean)
    fun apply(previous: ControllerState?, current: ControllerState, motion: ControllerState,
              keys: ControllerState, motionAt: Long, keysAt: Long, observedAfter: Long): Result {
                var m = false
        var k = false
        fun centred(a: Short, b: Short) = abs(a.toInt()) <= 2500 && abs(b.toInt()) <= 2500
        val motionStale = motionAt > 0 && observedAfter - motionAt >= 100
        val keyStale = keysAt > 0 && observedAfter - keysAt >= 100
        val left = centred(current.leftX, current.leftY) && (previous?.let { !centred(it.leftX, it.leftY) } == true || motionStale)
        val right = centred(current.rightX, current.rightY) && (previous?.let { !centred(it.rightX, it.rightY) } == true || motionStale)
        val l2 = current.l2State.toInt() <= 2 && (previous?.l2State?.toInt() ?: 0) > 8
        val r2 = current.r2State.toInt() <= 2 && (previous?.r2State?.toInt() ?: 0) > 8
        if(motionAt <= observedAfter) {
            if(left && !centred(motion.leftX, motion.leftY)) { motion.leftX = 0; motion.leftY = 0; m = true }
            if(right && !centred(motion.rightX, motion.rightY)) { motion.rightX = 0; motion.rightY = 0; m = true }
            if((l2 || (motionStale && current.l2State.toInt() <= 2)) && motion.l2State != 0.toUByte()) { motion.l2State = 0U; m = true }
            if((r2 || (motionStale && current.r2State.toInt() <= 2)) && motion.r2State != 0.toUByte()) { motion.r2State = 0U; m = true }
        }
        if(keysAt <= observedAfter) {
            if((l2 || (keyStale && current.l2State.toInt() <= 2)) && keys.l2State != 0.toUByte()) { keys.l2State = 0U; k = true }
            if((r2 || (keyStale && current.r2State.toInt() <= 2)) && keys.r2State != 0.toUByte()) { keys.r2State = 0U; k = true }
        }
        return Result(m, k)
    }
}
