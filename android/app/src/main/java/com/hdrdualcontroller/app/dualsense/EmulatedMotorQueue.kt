// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** Ordered changes, including a 10 ms pulse followed immediately by a zero.
 * Holds a bounded backlog rather than replacing an unsent pulse with silence. */
internal class EmulatedMotorQueue(private val capacity: Int = 32) {
    data class Motors(val heavy: Int, val light: Int)
    private val queue = java.util.ArrayDeque<Motors>()
    var overflow = 0L
        private set
    var duplicates = 0L
        private set
    @Synchronized fun offer(heavy: Int, light: Int) {
        val value = Motors(heavy, light)
        if (queue.peekLast() == value) { duplicates++; return }
        if (queue.size == capacity) { queue.removeFirst(); overflow++ }
        queue.addLast(value)
    }
    @Synchronized fun poll(): Motors? = queue.pollFirst()
    @Synchronized fun hasPending(): Boolean = queue.isNotEmpty()
    @Synchronized fun clear(): Int = queue.size.also { queue.clear() }
}
