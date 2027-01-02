// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** Main/input-lock-owned edge token. A delayed pulse release cannot affect a later menu or gameplay. */
internal class MenuPulse {
    private var generation = 0L
    private var active = false
    fun begin(): Long? {
        if(active) return null
        active = true
        return ++generation
    }
    fun finish(token: Long): Boolean {
        if(!active || token != generation) return false
        active = false
        return true
    }
    fun cancel(): Boolean {
        val wasActive = active
        active = false
        generation++
        return wasActive
    }
}
