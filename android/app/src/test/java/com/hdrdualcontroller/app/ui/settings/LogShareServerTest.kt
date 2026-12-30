package com.hdrdualcontroller.app.ui.settings

import org.junit.Assert.*
import org.junit.Test

class LogShareServerTest {
    @Test fun attachmentHeadersIncludeNameAndByteLength() {
        val headers = LogShareServer.downloadHeaders("test é".toByteArray(Charsets.UTF_8).size)
        assertTrue(headers.contains("Content-Disposition: attachment; filename=\"first_sin_session_log.txt\""))
        assertTrue(headers.contains("Content-Length: 7\r\n"))
        assertTrue(headers.endsWith("\r\n\r\n"))
    }
    @Test fun onlyMatchingTokenAllowsDownloadOrHead() {
        val path = "/session-log/sample-token"
        assertEquals("GET", LogShareServer.downloadMethod("GET $path HTTP/1.1", path))
        assertEquals("HEAD", LogShareServer.downloadMethod("HEAD $path HTTP/1.0", path))
        assertNull(LogShareServer.downloadMethod("GET /session-log/wrong HTTP/1.1", path))
        assertNull(LogShareServer.downloadMethod("POST $path HTTP/1.1", path))
    }
}
