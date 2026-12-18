package com.hdrdualcontroller.app.psn

import java.net.URI

/** Validate the browser callback before handing it to the existing PSN login engine. */
internal object PsnLoginRedirectPolicy {
    fun accepts(url: String?, expectedRedirect: String): Boolean = try {
        if (url == null) false else {
            val actual = URI(url)
            val expected = URI(expectedRedirect)
            actual.scheme.equals("https", ignoreCase = true) &&
                actual.host.equals(expected.host, ignoreCase = true) &&
                actual.rawUserInfo == null &&
                (actual.port == -1 || actual.port == 443) &&
                actual.rawPath == expected.rawPath &&
                actual.rawFragment == null
        }
    } catch (_: Exception) { false }
}
