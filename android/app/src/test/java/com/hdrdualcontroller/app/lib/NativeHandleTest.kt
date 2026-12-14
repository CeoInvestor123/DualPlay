// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.lib

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NativeHandleTest
{
	@Test
	fun useReturnsDefaultWhenNeverSet()
	{
		val h = NativeHandle()
		assertFalse(h.isOpen)
		assertEquals(-1, h.use(-1) { 5 })
	}

	@Test
	fun useGetsPointerWhileOpen()
	{
		val h = NativeHandle()
		h.set(42L)
		assertTrue(h.isOpen)
		assertEquals(42L, h.use(0L) { it })
	}

	@Test
	fun closeIsIdempotentAndOnlyFirstCallGetsPointer()
	{
		val h = NativeHandle()
		h.set(7L)
		assertEquals(7L, h.close())
		assertEquals(0L, h.close())
		assertFalse(h.isOpen)
		assertEquals("none", h.use("none") { "ran" })
	}

	@Test
	fun useCountsInFlightEvenWhenBlockThrows()
	{
		val h = NativeHandle()
		h.set(1L)
		try { h.use(0) { throw IllegalStateException("boom") } } catch(_: IllegalStateException) {}
		assertTrue(h.awaitIdle(50))
	}

	@Test
	fun awaitIdleWaitsForRunningCall()
	{
		val h = NativeHandle()
		h.set(9L)
		val inside = CountDownLatch(1)
		val release = CountDownLatch(1)
		val finished = AtomicBoolean(false)
		val t = Thread { h.use(0) { inside.countDown(); release.await(); finished.set(true); 0 } }
		t.start()
		inside.await()
		h.close()
		assertFalse("call still running", h.awaitIdle(30))
		release.countDown()
		assertTrue(h.awaitIdle(2000))
		assertTrue(finished.get())
		t.join()
	}

	@Test
	fun noCallRunsAfterCloseAndIdle()
	{
		val h = NativeHandle()
		h.set(3L)
		val afterFree = AtomicInteger(0)
		val freed = AtomicBoolean(false)
		val threads = (1..4).map { Thread { repeat(20000) { h.use(0) { if(freed.get()) afterFree.incrementAndGet(); 0 } } } }
		threads.forEach { it.start() }
		Thread.sleep(5)
		h.close()
		assertTrue(h.awaitIdle(2000))
		freed.set(true) // "native free" happens here
		threads.forEach { it.join() }
		assertEquals("native call reached a freed pointer", 0, afterFree.get())
	}
}
