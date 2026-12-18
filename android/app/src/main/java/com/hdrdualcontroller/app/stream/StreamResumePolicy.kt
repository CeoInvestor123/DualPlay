// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Pure decisions for returning to a stream that stayed alive after Home. */
internal object StreamResumePolicy {
	enum class Picture { WAIT, REATTACH, KEYFRAME }

	fun shouldReturnToStream(retained: Boolean): Boolean = retained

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
}

/** Process-wide signal that StreamActivity still owns a running session. */
internal object LiveStream {
	@Volatile private var retained = false

	fun retain() { retained = true }
	fun release() { retained = false }
	fun shouldReturnToStream(): Boolean = StreamResumePolicy.shouldReturnToStream(retained)

	fun bringToFront(context: android.content.Context) {
		if(!shouldReturnToStream()) return
		val intent = android.content.Intent(context, StreamActivity::class.java)
			.addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
				android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
				android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
		runCatching { context.startActivity(intent) }
			.onFailure { StreamBackground.log("could not resume the stream screen: " + it.javaClass.simpleName) }
	}
}
