// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.content.Context
import com.hdrdualcontroller.app.common.Preferences

/** Named stream modes. Each one only writes settings the app already has. */
internal enum class StreamModePreset(
	val id: String,
	val title: String,
	val explanation: String,
	val bestFor: String
) {
	TURBO("turbo", "Turbo", "720p with the lowest buffering and immediate frame release.", "Fast reactions on a weak link"),
	COMPETITIVE("competitive", "Competitive", "1080p, minimum buffering, ultra-low-latency decoder, FSR off.", "Online matches"),
	BALANCED("balanced", "Balanced", "1080p with steady frame pacing. Sharpening stays optional.", "Everyday play"),
	STORY("story", "Story", "1080p with FSR and RCAS sharpening, and a little more buffering.", "Single-player picture quality"),
	LOW_POWER("low_power", "Low power", "720p with light processing and a moderate audio buffer.", "Battery sessions");

	companion object {
		fun fromId(id: String?) = entries.firstOrNull { it.id == id }
	}
}

internal data class StreamModeSnapshot(
	val resolution: Preferences.Resolution,
	val fps: Preferences.FPS,
	val lowLatency: Boolean,
	val pacing: Int,
	val fsr: Boolean,
	val sharp: Int,
	val audioBufferMs: Int,
	val qualityPriority: Boolean,
    val outputMode: String = "display"
)

internal data class StreamModeBars(val response: Int, val picture: Int, val motion: Int)

internal object StreamModePresets
{
	fun read(context: Context): StreamModeSnapshot
	{
		val prefs = Preferences(context)
		val fsr = context.getSharedPreferences("fsr1", 0)
		return StreamModeSnapshot(
			resolution = prefs.resolution,
			fps = prefs.fps,
			lowLatency = prefs.lowLatency,
			pacing = context.getSharedPreferences("streamTools", 0).getInt("pacing", 0).let { LatencyProfile.fromId(it).id },
			fsr = fsr.getBoolean("enabled", false),
			sharp = fsr.getInt("sharp", 40).coerceIn(0, 100),
			audioBufferMs = context.getSharedPreferences("first_sin_audio", Context.MODE_PRIVATE).getInt("buffer_ms", 20),
			qualityPriority = prefs.bitrateQualityPriority,
            outputMode = if(fsr.getBoolean("enabled", false)) com.hdrdualcontroller.app.session.UpscaleOutputMode.fromValue(fsr.getString("outputMode", null)).value else "display")
	}

	fun apply(context: Context, preset: StreamModePreset)
	{
		val prefs = Preferences(context)
		val fsr = context.getSharedPreferences("fsr1", 0).edit()
		val pacing = context.getSharedPreferences("streamTools", 0).edit()
		val audio = context.getSharedPreferences("first_sin_audio", Context.MODE_PRIVATE).edit()
		when(preset)
		{
			StreamModePreset.TURBO -> {
				prefs.resolution = Preferences.Resolution.RES_720P
				prefs.fps = Preferences.FPS.FPS_60
				prefs.lowLatency = true
				prefs.bitrateQualityPriority = false
				pacing.putInt("pacing", 2)
				fsr.putBoolean("enabled", false)
				audio.putInt("buffer_ms", 12)
			}
			StreamModePreset.COMPETITIVE -> {
				prefs.resolution = Preferences.Resolution.RES_1080P
				prefs.fps = Preferences.FPS.FPS_60
				prefs.lowLatency = true
				prefs.bitrateQualityPriority = false
				pacing.putInt("pacing", 2)
				fsr.putBoolean("enabled", false)
				audio.putInt("buffer_ms", 15)
			}
			StreamModePreset.BALANCED -> {
				prefs.resolution = Preferences.Resolution.RES_1080P
				prefs.fps = Preferences.FPS.FPS_60
				prefs.lowLatency = true
				prefs.bitrateQualityPriority = false
				pacing.putInt("pacing", 0)
				fsr.putBoolean("enabled", false)
				fsr.putInt("sharp", 20)
				audio.putInt("buffer_ms", 20)
			}
			StreamModePreset.STORY -> {
				prefs.resolution = Preferences.Resolution.RES_1080P
				prefs.fps = Preferences.FPS.FPS_60
				prefs.lowLatency = false
				prefs.bitrateQualityPriority = true
				pacing.putInt("pacing", 0)
				fsr.putBoolean("enabled", true)
                fsr.putString("outputMode", "display")
				fsr.putInt("sharp", 60)
				audio.putInt("buffer_ms", 40)
			}
			StreamModePreset.LOW_POWER -> {
				prefs.resolution = Preferences.Resolution.RES_720P
				prefs.fps = Preferences.FPS.FPS_60
				prefs.lowLatency = false
				prefs.bitrateQualityPriority = false
				pacing.putInt("pacing", 0)
				fsr.putBoolean("enabled", false)
				audio.putInt("buffer_ms", 30)
			}
		}
		pacing.apply(); fsr.apply(); audio.apply()
	}

	fun matching(snapshot: StreamModeSnapshot): StreamModePreset? =
		StreamModePreset.entries.firstOrNull { expected(it) == snapshot.copy(sharp = expected(it).sharp) &&
			(it != StreamModePreset.BALANCED && it != StreamModePreset.STORY || snapshot.sharp == expected(it).sharp) }

	fun label(snapshot: StreamModeSnapshot) = matching(snapshot)?.title ?: "Custom"

	fun bars(snapshot: StreamModeSnapshot): StreamModeBars
	{
		var response = 1
		if(snapshot.lowLatency) response++
		if(snapshot.pacing == 1 || snapshot.pacing == 2) response++
		if(snapshot.pacing == 2) response++
		if(snapshot.audioBufferMs <= 20) response++
		if(snapshot.resolution == Preferences.Resolution.RES_720P) response++
		var picture = 1
		if(snapshot.resolution == Preferences.Resolution.RES_1080P) picture += 2
		if(snapshot.fsr) picture++
		if(snapshot.fsr && snapshot.sharp >= 40) picture++
		if(snapshot.qualityPriority) picture++
		var motion = 2
		if(snapshot.fps == Preferences.FPS.FPS_60) motion++
		if(snapshot.pacing != 2) motion++
		if(!snapshot.lowLatency) motion++
		return StreamModeBars(response.coerceIn(1, 5), picture.coerceIn(1, 5), motion.coerceIn(1, 5))
	}

	fun modeLine(snapshot: StreamModeSnapshot, bitrateLabel: String, codec: String): String
	{
		val pace = LatencyProfile.fromId(snapshot.pacing).title + " pacing"
		val fsr = if(snapshot.fsr) "FSR ${snapshot.sharp}% · ${com.hdrdualcontroller.app.session.UpscaleOutputMode.fromValue(snapshot.outputMode).label}" else "FSR off"
		return "${label(snapshot)} · ${snapshot.resolution.value} · ${snapshot.fps.value} fps · $bitrateLabel · $codec · $pace · $fsr"
	}

	private fun expected(preset: StreamModePreset) = when(preset)
	{
		StreamModePreset.TURBO -> StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, true, 2, false, 40, 12, false)
		StreamModePreset.COMPETITIVE -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 2, false, 40, 15, false)
		StreamModePreset.BALANCED -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 0, false, 20, 20, false)
		StreamModePreset.STORY -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, false, 0, true, 60, 40, true)
		StreamModePreset.LOW_POWER -> StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, false, 0, false, 40, 30, false)
	}
}
