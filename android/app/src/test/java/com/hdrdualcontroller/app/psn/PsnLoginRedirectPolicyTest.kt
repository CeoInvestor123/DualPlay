package com.hdrdualcontroller.app.psn

import org.junit.Assert.*
import org.junit.Test

class PsnLoginRedirectPolicyTest {
    private val callback = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
    @Test fun acceptsOnlyExactSecureCallback() {
        assertTrue(PsnLoginRedirectPolicy.accepts("$callback?code=example", callback))
        assertTrue(PsnLoginRedirectPolicy.accepts("https://remoteplay.dl.playstation.net:443/remoteplay/redirect?code=example", callback))
        listOf(
            null, "$callback-other?code=example",
            "http://remoteplay.dl.playstation.net/remoteplay/redirect?code=example",
            "https://remoteplay.dl.playstation.net.example.org/remoteplay/redirect?code=example",
            "https://example.org@remoteplay.dl.playstation.net/remoteplay/redirect?code=example",
            "https://remoteplay.dl.playstation.net:444/remoteplay/redirect?code=example",
            "$callback?code=example#other", "not a URL"
        ).forEach { assertFalse(PsnLoginRedirectPolicy.accepts(it, callback)) }
    }
}
