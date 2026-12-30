// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Pure decisions for returning to a stream that stayed alive after Home. */
internal object StreamResumePolicy {
	enum class Picture { WAIT, REATTACH, KEYFRAME }

	fun shouldReturnToStream(retained: Boolean): Boolean = retained

	/**
	 * A resume Intent without ConnectInfo must never drop the retained-session flag.
	 * singleTask + NEW_TASK can spawn an empty StreamActivity while the live one is still running.
	 */
	fun releaseRetainedSessionOnEmptyLaunch(retained: Boolean): Boolean = !retained

	/** Home / launcher return must rebuild the picture unless this window is actually in PiP. */
	fun markPictureStaleOnStop(finishing: Boolean, inPip: Boolean): Boolean = !finishing && !inPip

	fun picture(
		sessionLive: Boolean,
		surfaceValid: Boolean,
		width: Int,
		height: Int,
		surfaceLost: Boolean,
		decoderAttached: Boolean,
		armed: Boolean,
		sameSurface: Boolean
	): Picture {
		if(!sessionLive || !surfaceValid || width <= 0 || height <= 0) return Picture.WAIT
		if(surfaceLost || !decoderAttached || armed || !sameSurface) return Picture.REATTACH
		return Picture.KEYFRAME
	}

	/** Stop scheduled IDR retries only after a new successful surface release. Unknown counters still retry. */
	fun shouldRetryKeyframe(before: Long?, now: Long?): Boolean = before == null || now == null || now <= before

	/** Keep trying while the stream screen is visible and the decoder is still off the surface. */
	fun shouldRetryPicture(
		sessionLive: Boolean,
		resumed: Boolean,
		finishing: Boolean,
		inPip: Boolean,
		surfaceValid: Boolean,
		decoderAttached: Boolean,
		surfaceLost: Boolean
	): Boolean = sessionLive && resumed && !finishing && !inPip &&
		(!surfaceValid || !decoderAttached || surfaceLost)
}

/** Process-wide signal that StreamActivity still owns a running session. */
internal object LiveStream {
	@Volatile private var retained = false
	@Volatile private var host: java.lang.ref.WeakReference<android.app.Activity>? = null

	fun retain(activity: android.app.Activity? = null) {
		retained = true
		if(activity != null) host = java.lang.ref.WeakReference(activity)
	}
	fun release() {
		retained = false
		host = null
	}
	fun shouldReturnToStream(): Boolean = StreamResumePolicy.shouldReturnToStream(retained)

	fun bringToFront(context: android.content.Context) {
		if(!shouldReturnToStream()) return
		val live = host?.get()
		if(live != null && !live.isFinishing && !live.isDestroyed) {
			runCatching {
				val manager = context.getSystemService(android.app.ActivityManager::class.java)
				manager?.moveTaskToFront(live.taskId, 0)
			}
			val reuse = android.content.Intent(live, StreamActivity::class.java)
				.addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
					android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
			runCatching { live.startActivity(reuse) }
				.onFailure { StreamBackground.log("could not resume the stream screen: " + it.javaClass.simpleName) }
			return
		}
		val intent = android.content.Intent(context, StreamActivity::class.java)
			.addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
				android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
				android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
		runCatching { context.startActivity(intent) }
			.onFailure { StreamBackground.log("could not resume the stream screen: " + it.javaClass.simpleName) }
	}
}
