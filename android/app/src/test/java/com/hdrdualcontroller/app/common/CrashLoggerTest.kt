// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.app.ApplicationExitInfo
import org.junit.Assert.*
import org.junit.Test

class CrashLoggerTest
{
	@Test
	fun javaCrashTextHasThreadExceptionCausesAndFrames()
	{
		val e = RuntimeException("outer", IllegalStateException("inner cause"))
		val text = CrashLogger.formatJavaCrash("DualSenseEdgeInput", e, 1_700_000_000_000L, "1.2 (29)")
		assertTrue(text.contains("thread: DualSenseEdgeInput"))
		assertTrue(text.contains("app: 1.2 (29)"))
		assertTrue(text.contains("java.lang.RuntimeException: outer"))
		assertTrue(text.contains("Caused by: java.lang.IllegalStateException: inner cause"))
		assertTrue(text.contains("CrashLoggerTest"))
	}

	@Test
	fun parseLastRoundTrips()
	{
		val r = CrashLogger.parseLast("1700000000000\nUncaught X in thread 'main'\nline1\nline2\n")
		assertNotNull(r)
		assertEquals(1_700_000_000_000L, r!!.timeMs)
		assertEquals("Uncaught X in thread 'main'", r.title)
		assertEquals("line1\nline2\n", r.text)
	}

	@Test
	fun parseLastRejectsGarbage()
	{
		assertNull(CrashLogger.parseLast(""))
		assertNull(CrashLogger.parseLast("notanumber\ntitle\nbody"))
		assertNull(CrashLogger.parseLast("123\ntitle only"))
	}

	@Test
	fun trimHistoryKeepsNewestWholeRecords()
	{
		val text = "==== a\n" + "x".repeat(100) + "\n==== b\n" + "y".repeat(100) + "\n"
		val trimmed = CrashLogger.trimHistory(text, 150)
		assertTrue(trimmed.startsWith("==== b"))
		assertFalse(trimmed.contains("==== a"))
		assertEquals(text, CrashLogger.trimHistory(text, 10_000))
	}

    @Test fun trimHistoryDeduplicatesRepeatedCrashBodyAndEndsCleanly() {
        val text = "==== first\nstack\n==== second\nstack\n==== third\nother\n"
        val trimmed = CrashLogger.trimHistory(text, 1000)
        assertEquals("==== second\nstack\n==== third\nother\n", trimmed)
    }

    @Test fun trimHistoryKeepsOneExitAndDropsPartialLastLine() {
        val text = "==== a\nPrevious process ended: ANR, status 0, 2027-01-02 05:30, importance 100\ntrace A\n" +
            "==== b\nPrevious process ended: ANR, status 0, 2027-01-02 05:30, importance 200\ntrace B\npartial"
        val clean = CrashLogger.trimHistory(text, 1000)
        assertFalse(clean.contains("trace A"))
        assertTrue(clean.endsWith("trace B\n"))
    }

    @Test fun failedBackgroundRefreshIsContainedAndReported() {
        val failure = LinkageError("PSN history unavailable")
        var captured: Throwable? = null
        val result = CrashLogger.guardBackground("PSN history", { task, error ->
            assertEquals("PSN history", task)
            captured = error
        }) { throw failure }
        assertNull(result)
        assertSame(failure, captured)
        assertEquals("ok", CrashLogger.guardBackground("retry", { _, _ -> }) { "ok" })
        try {
            CrashLogger.guardBackground("cancel", { _, _ -> fail("cancel is not a crash") }) {
                throw java.util.concurrent.CancellationException()
            }
            fail("cancellation must propagate")
        } catch (_: java.util.concurrent.CancellationException) {}
    }

	@Test
	fun printableStringsSkipsBinary()
	{
		val bytes = byteArrayOf(0, 1, 2) + "#00 pc 0001234 libchiaki-jni.so".toByteArray() + byteArrayOf(0, 0x7F, 5) + "ab".toByteArray() + byteArrayOf(0)
		val s = CrashLogger.printableStrings(bytes)
		assertEquals("#00 pc 0001234 libchiaki-jni.so", s)
		val tomb = "signal 11 (SIGSEGV), code 2 (SEGV_ACCERR), fault addr 0x0\nAbort message: none\npid: 12, tid: 37, name: Thread-37\n  #00 pc 0001abcd libchiaki-jni.so (chiaki_gkcrypt_get_key_stream+0x40)\n"
		val kept = CrashLogger.nativeExcerpt(tomb.toByteArray())
		assertTrue(kept.contains("fault addr 0x0"))
		assertTrue(kept.contains("tid: 37"))
		assertTrue(kept.contains("chiaki_gkcrypt_get_key_stream+0x40"))
		assertTrue(kept.contains("libchiaki-jni.so"))
	}

	@Test
	fun printableStringsIsCapped()
	{
		val s = CrashLogger.printableStrings(("abcdefgh".repeat(1000) + "\u0000").toByteArray(), maxChars = 100)
		assertTrue(s.length <= 100)
	}

	@Test
	fun exitReasonsClassified()
	{
		assertTrue(CrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH))
		assertTrue(CrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
		assertTrue(CrashLogger.isCrashReason(ApplicationExitInfo.REASON_ANR))
		assertFalse(CrashLogger.isCrashReason(ApplicationExitInfo.REASON_USER_REQUESTED))
		assertFalse(CrashLogger.isCrashReason(ApplicationExitInfo.REASON_LOW_MEMORY))
		assertTrue(CrashLogger.exitReasonName(ApplicationExitInfo.REASON_CRASH_NATIVE).startsWith("CRASH_NATIVE"))
	}

	@Test
	fun previousExitTraceReadsAreBoundedAndRedacted()
	{
		val huge = ("ANR main tid=1\nheld by token=super-secret-token-value\n" + "x".repeat(80_000)).byteInputStream()
		val bytes = CrashLogger.readTraceBytes(huge)
		assertTrue(bytes.size <= CrashLogger.TRACE_READ_MAX_BYTES)
		val excerpt = CrashLogger.excerptTrace(bytes, anr = true)
		assertTrue(excerpt.length <= CrashLogger.TRACE_EXCERPT_CHARS + 64)
		assertFalse(excerpt.contains("super-secret-token-value"))
	}
}
