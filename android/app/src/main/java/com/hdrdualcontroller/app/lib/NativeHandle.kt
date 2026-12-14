// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.lib

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * NIXANI: owner of a native pointer that several threads use while one thread frees it (the session: controller input from the
 * Edge poller, log lines from the haptics executor, the microphone thread, the status overlay, the UI thread).
 *
 * [use] runs a native call only while the pointer is still valid and counts it as in flight. [close] takes the pointer away
 * atomically (later [use] calls do nothing) and [awaitIdle] waits until calls that already started have returned, so the owner
 * can free the memory without a call still running on it. The counter is incremented before the pointer is read and the pointer
 * is cleared before the counter is read, so a call is either counted or sees 0.
 */
class NativeHandle
{
	private val ptr = AtomicLong(0L)
	private val inFlight = AtomicInteger(0)

	val isOpen: Boolean get() = ptr.get() != 0L

	fun set(value: Long) { ptr.set(value) }

	/** [block] gets the live pointer; [default] is returned when the handle is closed (or was never set). */
	inline fun <T> use(default: T, block: (Long) -> T): T
	{
		enter()
		try
		{
			val p = current()
			return if(p != 0L) block(p) else default
		}
		finally { leave() }
	}

	@PublishedApi internal fun enter() { inFlight.incrementAndGet() }
	@PublishedApi internal fun leave() { inFlight.decrementAndGet() }
	@PublishedApi internal fun current(): Long = ptr.get()

	/** Returns the pointer (0 if already closed) and makes every later [use] a no-op. Idempotent: only the first call gets the pointer. */
	fun close(): Long = ptr.getAndSet(0L)

	/** Waits (at most [timeoutMs]) until no [use] call is running. Returns false on timeout. */
	fun awaitIdle(timeoutMs: Long = 2000L): Boolean
	{
		val deadline = System.nanoTime() + timeoutMs * 1_000_000L
		while(inFlight.get() > 0)
		{
			if(System.nanoTime() > deadline)
				return false
			try { Thread.sleep(1) } catch(_: InterruptedException) { return inFlight.get() == 0 }
		}
		return true
	}
}
