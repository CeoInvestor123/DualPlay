package com.hdrdualcontroller.app.psn

/** Backoff for "Host is down" while the console finishes the previous session or wakes. */
object HostDownRetry
{
	const val MESSAGE = "The console is still closing the last session or is asleep. Retrying..."
	val delaysMs = longArrayOf(3000, 5000, 8000, 12000, 16000)

	fun totalMs() = delaysMs.sum()

	fun isHostDown(stage: String, error: String) =
		stage.contains("5/6") && error.contains("Host is down")
}
