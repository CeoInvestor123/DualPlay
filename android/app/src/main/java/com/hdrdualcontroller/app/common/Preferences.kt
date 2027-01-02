// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.content.Context
import android.content.pm.PackageManager
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.preference.PreferenceManager
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.lib.Codec
import com.hdrdualcontroller.app.lib.ConnectVideoProfile
import com.hdrdualcontroller.app.lib.VideoFPSPreset
import com.hdrdualcontroller.app.lib.VideoResolutionPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

class Preferences(context: Context)
{
	enum class Resolution(val value: String, @StringRes val title: Int, val preset: VideoResolutionPreset)
	{
		RES_360P("360p", R.string.preferences_resolution_title_360p, VideoResolutionPreset.RES_360P),
		RES_540P("540p", R.string.preferences_resolution_title_540p, VideoResolutionPreset.RES_540P),
		RES_720P("720p", R.string.preferences_resolution_title_720p, VideoResolutionPreset.RES_720P),
		RES_1080P("1080p", R.string.preferences_resolution_title_1080p, VideoResolutionPreset.RES_1080P),
	}

	enum class FPS(val value: String, @StringRes val title: Int, val preset: VideoFPSPreset)
	{
		FPS_30("30", R.string.preferences_fps_title_30, VideoFPSPreset.FPS_30),
		FPS_60("60", R.string.preferences_fps_title_60, VideoFPSPreset.FPS_60)
	}

	enum class Codec(val value: String, @StringRes val title: Int, val codec: com.hdrdualcontroller.app.lib.Codec)
	{
		CODEC_H264("h264", R.string.preferences_codec_title_h264, com.hdrdualcontroller.app.lib.Codec.CODEC_H264),
		CODEC_H265("h265", R.string.preferences_codec_title_h265, com.hdrdualcontroller.app.lib.Codec.CODEC_H265),
		// DUALPLAY: HEVC Main10 HDR10; se degrada a CODEC_H265 si el teléfono no lo soporta (stream/HdrSupport.kt).
		CODEC_H265_HDR("h265_hdr", R.string.preferences_codec_title_h265_hdr, com.hdrdualcontroller.app.lib.Codec.CODEC_H265_HDR)
	}

	companion object
	{
		val resolutionDefault = Resolution.RES_720P
		val resolutionAll = Resolution.values()
		val fpsDefault = FPS.FPS_60
		val fpsAll = FPS.values()
		val codecDefault = Codec.CODEC_H265
		val codecAll = Codec.values()
	}

	private val defaultTouchControls = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
	private val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
	private val sharedPreferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		when(key)
		{
			resolutionKey, fpsKey, codecKey -> _bitrateAutoFlow.value = bitrateAuto
		}
	}.also { sharedPreferences.registerOnSharedPreferenceChangeListener(it) }

	private val resources = context.resources

	// Analog processing ceiling, not Bluetooth/USB hardware polling rate. 0 = Auto.
    var controllerUnbufferedDispatch: Boolean
        get() = sharedPreferences.getBoolean("controller_unbuffered_dispatch", true)
        set(value) { sharedPreferences.edit().putBoolean("controller_unbuffered_dispatch", value).apply() }

	var controllerProcessingHz: Int
		get() = sharedPreferences.getInt("controller_processing_hz", 0).takeIf { it in listOf(0, 125, 250, 500, 1000) } ?: 0
		set(value) { if(value in listOf(0, 125, 250, 500, 1000)) sharedPreferences.edit().putInt("controller_processing_hz", value).apply() }

	val discoveryEnabledKey get() = resources.getString(R.string.preferences_discovery_enabled_key)
	var discoveryEnabled
		get() = sharedPreferences.getBoolean(discoveryEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(discoveryEnabledKey, value).apply() }

	val onScreenControlsEnabledKey get() = resources.getString(R.string.preferences_on_screen_controls_enabled_key)
	var onScreenControlsEnabled
		get() = sharedPreferences.getBoolean(onScreenControlsEnabledKey, defaultTouchControls)
		set(value) { sharedPreferences.edit().putBoolean(onScreenControlsEnabledKey, value).apply() }

	val touchpadOnlyEnabledKey get() = resources.getString(R.string.preferences_touchpad_only_enabled_key)
	var touchpadOnlyEnabled
		get() = sharedPreferences.getBoolean(touchpadOnlyEnabledKey, false)
		set(value) { sharedPreferences.edit().putBoolean(touchpadOnlyEnabledKey, value).apply() }

	// DUALPLAY: opacidad de los controles táctiles en % (se aplica a la vista; 100 = como están dibujados).
	val touchControlsOpacityKey get() = resources.getString(R.string.preferences_touch_controls_opacity_key)
	var touchControlsOpacity
		get() = sharedPreferences.getInt(touchControlsOpacityKey, 100).coerceIn(20, 100)
		set(value) { sharedPreferences.edit().putInt(touchControlsOpacityKey, value.coerceIn(20, 100)).apply() }

	// DUALPLAY: la guía de primer arranque se muestra una sola vez.
	var onboardingDone
		get() = sharedPreferences.getBoolean("onboarding_done", false)
		set(value) { sharedPreferences.edit().putBoolean("onboarding_done", value).apply() }

	val rumbleEnabledKey get() = resources.getString(R.string.preferences_rumble_enabled_key)
	var rumbleEnabled
		get() = sharedPreferences.getBoolean(rumbleEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(rumbleEnabledKey, value).apply() }

	val motionEnabledKey get() = resources.getString(R.string.preferences_motion_enabled_key)
	var motionEnabled
		get() = sharedPreferences.getBoolean(motionEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(motionEnabledKey, value).apply() }

	// NIXANI: status overlay during a stream (STATUS button in the stream panel).
	var statusOverlayEnabled
		get() = sharedPreferences.getBoolean("stream_status_overlay", true)
		set(value) { sharedPreferences.edit().putBoolean("stream_status_overlay", value).apply() }

	/** Compact mid-stream readout: FPS, bitrate, RTT, loss, controller battery and network type. Default on. */
	var statusOverlayMini
		get() = sharedPreferences.getBoolean("stream_status_mini", true)
		set(value) { sharedPreferences.edit().putBoolean("stream_status_mini", value).apply() }

    // Rev 10 restores the classic strip for existing Rev 9 installs as well as fresh installs.
    // Only this presentation preference is reset; an explicit new choice persists thereafter.
    var statusOverlayCategorized: Boolean
        get() = sharedPreferences.getBoolean("status_overlay_categorized_rev10", false)
        set(value) { sharedPreferences.edit().putBoolean("status_overlay_categorized_rev10", value).apply() }

    /** 0=left, 1=center, 2=right; migrate the existing side choice. */
    var streamQuickLayout: Int
        get() = sharedPreferences.getInt("stream_quick_layout", if(streamPanelOnLeft) 0 else 2).coerceIn(0, 2)
        set(value) { sharedPreferences.edit().putInt("stream_quick_layout", value.coerceIn(0, 2)).apply() }

	/** In-stream options panel side. false = right (default), true = left. */
	var streamPanelOnLeft
		get() = sharedPreferences.getBoolean("stream_panel_left", false)
		set(value) { sharedPreferences.edit().putBoolean("stream_panel_left", value).apply() }

	// NIXANI v37: auto-pause (phone call, controller disconnected) and whether it taps OPTIONS so the game pauses too; both default on
	var autoPause
		get() = sharedPreferences.getBoolean("auto_pause", true)
		set(value) { sharedPreferences.edit().putBoolean("auto_pause", value).apply() }
	var pauseWithOptions
		get() = sharedPreferences.getBoolean("auto_pause_options", true)
		set(value) { sharedPreferences.edit().putBoolean("auto_pause_options", value).apply() }
	/** The Phone permission (call state) was asked for once from a stream; it is not asked again on every stream. */
	var autoPausePermissionAsked
		get() = sharedPreferences.getBoolean("auto_pause_perm_asked", false)
		set(value) { sharedPreferences.edit().putBoolean("auto_pause_perm_asked", value).apply() }

	/** App-local sensor rotation for phones. Default on, matching previous First Sin behaviour. */
	var autoScreenRotation
		get() = sharedPreferences.getBoolean("auto_screen_rotation", true)
		set(value) { sharedPreferences.edit().putBoolean("auto_screen_rotation", value).apply() }

	/** Gameplay stream volume, 0-100. Independent of Android media volume keys. */
	var gameplayVolumePercent
		get() = sharedPreferences.getInt("gameplay_volume_percent", 100).coerceIn(0, 100)
		set(value) { sharedPreferences.edit().putInt("gameplay_volume_percent", value.coerceIn(0, 100)).apply() }

	// NIXANI v36: performance stats in the status overlay (default on)
	var statusPerformanceEnabled
		get() = sharedPreferences.getBoolean("status_overlay_performance", true)
		set(value) { sharedPreferences.edit().putBoolean("status_overlay_performance", value).apply() }

	// NIXANI v26: size of the status overlay (0 small, 1 medium, 2 large) and its corner (0 top-left, 1 top-right, 2 bottom-right, 3 bottom-left).
	var statusOverlaySize
		get() = sharedPreferences.getInt("stream_status_size", 1).coerceIn(0, 2)
		set(value) { sharedPreferences.edit().putInt("stream_status_size", value.coerceIn(0, 2)).apply() }
	var statusOverlayCorner
		get() = sharedPreferences.getInt("stream_status_corner", com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.DEFAULT_STATUS_CORNER).coerceIn(0, 3)
		set(value) { sharedPreferences.edit().putInt("stream_status_corner", value.coerceIn(0, 3)).apply() }
	var gearButtonCorner
		get() = sharedPreferences.getInt("gear_button_corner", 0).coerceIn(0, 3)
		set(value) { sharedPreferences.edit().putInt("gear_button_corner", value.coerceIn(0, 3)).apply() }
	var gearButtonX
		get() = sharedPreferences.getFloat("gear_button_x", Float.NaN)
		set(value) { sharedPreferences.edit().putFloat("gear_button_x", value).apply() }
	var gearButtonY
		get() = sharedPreferences.getFloat("gear_button_y", Float.NaN)
		set(value) { sharedPreferences.edit().putFloat("gear_button_y", value).apply() }

	val buttonHapticEnabledKey get() = resources.getString(R.string.preferences_button_haptic_enabled_key)
	var buttonHapticEnabled
		get() = sharedPreferences.getBoolean(buttonHapticEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(buttonHapticEnabledKey, value).apply() }

	// DUALPLAY: efectos de gatillo adaptativo del DualSense (la PS5 trata al cliente como DualSense).
	val dualsenseFeaturesKey get() = resources.getString(R.string.preferences_dualsense_features_key)
	var dualsenseFeatures
		get() = sharedPreferences.getBoolean(dualsenseFeaturesKey, false)
		set(value) { sharedPreferences.edit().putBoolean(dualsenseFeaturesKey, value).apply() }

	// DUALPLAY: háptica HD por Bluetooth (experimental). Sin esto, el rumble se emula con la fuerza media de la háptica.
	// NIXANI: when Bluetooth output reports can't reach the DualSense, try USB and then vibration motors.
	// NIXANI: "rumble from haptics": optional low-frequency enhancement (off by default).
	// NIXANI (v29): now a 0..100 % amount, default 20 % (v27/v28 had an on/off switch that defaulted on and felt like constant rumbling).
	val dualsenseHapticsBoostPercentKey get() = resources.getString(R.string.preferences_dualsense_haptics_boost_percent_key)
	var dualsenseHapticsBoostPercent
		get() = sharedPreferences.getInt(dualsenseHapticsBoostPercentKey, 0).coerceIn(0, 100)
		set(value) { sharedPreferences.edit().putInt(dualsenseHapticsBoostPercentKey, value.coerceIn(0, 100)).apply() }

	// NIXANI: adaptive trigger strength (0..200 %, L2 and R2) and "follow the PS5's Vibration / Trigger Intensity" (see TriggerTuning).
	val triggerStrengthKey get() = resources.getString(R.string.preferences_trigger_strength_key)
	var triggerStrengthPercent
		get() = sharedPreferences.getInt(triggerStrengthKey, 100).coerceIn(0, 200)
		set(value) { sharedPreferences.edit().putInt(triggerStrengthKey, value.coerceIn(0, 200)).apply() }

	val triggerFollowPs5Key get() = resources.getString(R.string.preferences_trigger_follow_ps5_key)
	var triggerFollowPs5
		get() = sharedPreferences.getBoolean(triggerFollowPs5Key, true)
		set(value) { sharedPreferences.edit().putBoolean(triggerFollowPs5Key, value).apply() }

	val dualsenseFallbackKey get() = resources.getString(R.string.preferences_dualsense_fallback_key)
	var dualsenseFallback
		get() = sharedPreferences.getBoolean(dualsenseFallbackKey, true)
		set(value) { sharedPreferences.edit().putBoolean(dualsenseFallbackKey, value).apply() }

	// NIXANI: Fast connect (on by default): overlapped/cached PSN steps, prewarm when the app opens, shorter RTT probe.
	val fastConnectKey get() = resources.getString(R.string.preferences_fast_connect_key)
	var fastConnect
		get() = sharedPreferences.getBoolean(fastConnectKey, true)
		set(value) { sharedPreferences.edit().putBoolean(fastConnectKey, value).apply() }
	// NIXANI: Low latency mode (on by default): decoder vendor keys, late-frame dropping, audio trimming, display refresh multiple.
	// NIXANI v34: keep the stream running in the background / picture-in-picture
	val keepBackgroundKey get() = resources.getString(R.string.preferences_keep_background_key)
	var keepBackground
		get() = sharedPreferences.getBoolean(keepBackgroundKey, true)
		set(value) { sharedPreferences.edit().putBoolean(keepBackgroundKey, value).apply() }
	val pictureInPictureKey get() = resources.getString(R.string.preferences_pip_key)
	var pictureInPicture
		get() = sharedPreferences.getBoolean(pictureInPictureKey, true)
		set(value) { sharedPreferences.edit().putBoolean(pictureInPictureKey, value).apply() }
	val dimPhoneScreenKey get() = resources.getString(R.string.preferences_dim_phone_key)
	var dimPhoneScreen
		get() = sharedPreferences.getBoolean(dimPhoneScreenKey, false)
		set(value) { sharedPreferences.edit().putBoolean(dimPhoneScreenKey, value).apply() }

	var xrGlassesMode
		get() = sharedPreferences.getBoolean("xr_glasses_mode", false)
		set(value) { sharedPreferences.edit().putBoolean("xr_glasses_mode", value).apply() }

    var xrAutoDetect
        get() = sharedPreferences.getBoolean("xr_auto_detect_named_display", true)
        set(value) { sharedPreferences.edit().putBoolean("xr_auto_detect_named_display", value).apply() }

    var xrAutoExternal
        get() = sharedPreferences.getBoolean("xr_auto_external_display", true)
        set(value) { sharedPreferences.edit().putBoolean("xr_auto_external_display", value).apply() }

    var xrRefreshPreference
        get() = sharedPreferences.getInt("xr_refresh_preference", 0).let { if(it == 60 || it == 120) it else 0 }
        set(value) { sharedPreferences.edit().putInt("xr_refresh_preference", if(value == 60 || value == 120) value else 0).apply() }

	var xrScreenScalePercent
		get() = sharedPreferences.getInt("xr_screen_scale_percent", 96).coerceIn(90, 100)
		set(value) { sharedPreferences.edit().putInt("xr_screen_scale_percent", value.coerceIn(90, 100)).apply() }

	var xrPocketBlackout
		get() = sharedPreferences.getBoolean("xr_pocket_blackout", false)
		set(value) { sharedPreferences.edit().putBoolean("xr_pocket_blackout", value).apply() }
	var notificationPermissionAsked
		get() = sharedPreferences.getBoolean("notification_permission_asked", false)
		set(value) { sharedPreferences.edit().putBoolean("notification_permission_asked", value).apply() }

	// NIXANI v37: keyframe request when a frame is lost (clears blocky artifacts faster)
    var experimentalTakionV20
        get() = sharedPreferences.getBoolean("experimental_takion_v20", false)
        set(value) { sharedPreferences.edit().putBoolean("experimental_takion_v20", value).apply() }
	var beta49Recovery
		get() = sharedPreferences.getBoolean("beta49_recovery", false)
		set(value) { sharedPreferences.edit().putBoolean("beta49_recovery", value).apply() }
	val keyframeOnLossKey get() = resources.getString(R.string.preferences_keyframe_loss_key)
	var keyframeOnLoss
		get() = sharedPreferences.getBoolean(keyframeOnLossKey, true)
		set(value) { sharedPreferences.edit().putBoolean(keyframeOnLossKey, value).apply() }
	val lowLatencyKey get() = resources.getString(R.string.preferences_low_latency_key)
	var lowLatency
		get() = sharedPreferences.getBoolean(lowLatencyKey, true)
		set(value) { sharedPreferences.edit().putBoolean(lowLatencyKey, value).apply() }
	// Natural is the new default. Legacy High/Max cannot be distinguished from the old default; opt in again.
	val dualsenseIntensityKey get() = resources.getString(R.string.preferences_dualsense_intensity_key)
	var dualsenseIntensity
		get() = if(sharedPreferences.getBoolean("dualsense_natural_intensity_selected", false)) sharedPreferences.getInt(dualsenseIntensityKey, 1).coerceIn(0, 2) else if(sharedPreferences.getInt(dualsenseIntensityKey, 1) == 0) 0 else 1
		set(value) { sharedPreferences.edit().putInt(dualsenseIntensityKey, value.coerceIn(0, 2)).putBoolean("dualsense_natural_intensity_selected", true).apply() }

	val hdHapticsKey get() = resources.getString(R.string.preferences_hd_haptics_key)
	var hdHaptics
		get() = sharedPreferences.getBoolean(hdHapticsKey, false)
		set(value) { sharedPreferences.edit().putBoolean(hdHapticsKey, value).apply() }

	// DUALPLAY: fuerza de la háptica HD en % (100 = señal tal cual de la PS5).
	val hdHapticsGainKey get() = resources.getString(R.string.preferences_hd_haptics_gain_key)
	var hdHapticsGainPercent
		get() = sharedPreferences.getInt(hdHapticsGainKey, 100).takeIf { it in listOf(100, 200, 400) } ?: 100
		set(value) { sharedPreferences.edit().putInt(hdHapticsGainKey, (value.takeIf { it in listOf(100, 200, 400) } ?: 100)).apply() }

	// DUALPLAY: búfer interno de háptica del control (16..127). Menos = menos retraso, más riesgo de cortes.
	val hdHapticsBufferKey get() = resources.getString(R.string.preferences_hd_haptics_buffer_key)
	var hdHapticsBuffer
		get() = sharedPreferences.getInt(hdHapticsBufferKey, 16).coerceIn(16, 127)
		set(value) { sharedPreferences.edit().putInt(hdHapticsBufferKey, value.coerceIn(16, 127)).apply() }

	// DUALPLAY: háptica HD con reportes 0x32 (1 bloque cada ~10,7 ms) en lugar de 0x39 (2 bloques cada ~21,3 ms).
	val hdHapticsSingleBlockKey get() = resources.getString(R.string.preferences_hd_haptics_single_key)
	var hdHapticsSingleBlock
		get() = sharedPreferences.getBoolean(hdHapticsSingleBlockKey, true)
		set(value) { sharedPreferences.edit().putBoolean(hdHapticsSingleBlockKey, value).apply() }

	// DUALPLAY: remapeo de botones del usuario (`codigo=BOTON;...`, ver input/ButtonMapping.kt).
	val buttonRemapKey get() = resources.getString(R.string.preferences_button_remap_key)
	var buttonRemap: String
		get() = sharedPreferences.getString(buttonRemapKey, "") ?: ""
		set(value) { sharedPreferences.edit().putString(buttonRemapKey, value).apply() }

	// NIXANI v28: button mapping per controller layout (PLAYSTATION, XBOX, SWITCH, OTHER); see input/ControllerProfile.kt.
	/** Layout chosen in Settings for when no controller is connected ("" = none chosen). */
	var controllerLayout: String
		get() = sharedPreferences.getString("controller_layout", "") ?: ""
		set(value) { sharedPreferences.edit().putString("controller_layout", value).apply() }

	fun controllerProfile(layout: com.hdrdualcontroller.app.input.ControllerLayout): String =
		sharedPreferences.getString("controller_profile_" + layout.name.lowercase(), "") ?: ""

	fun setControllerProfile(layout: com.hdrdualcontroller.app.input.ControllerLayout, value: String) =
		sharedPreferences.edit().putString("controller_profile_" + layout.name.lowercase(), value).apply()

	// DUALPLAY: ganancia digital del micrófono del teléfono en % (100 = sin cambios).
	val micGainKey get() = resources.getString(R.string.preferences_mic_gain_key)
	var micGainPercent
		get() = sharedPreferences.getInt(micGainKey, 300).coerceIn(50, 800)
		set(value) { sharedPreferences.edit().putInt(micGainKey, value.coerceIn(50, 800)).apply() }

	val logVerboseKey get() = resources.getString(R.string.preferences_log_verbose_key)
	var logVerbose
		get() = sharedPreferences.getBoolean(logVerboseKey, false)
		set(value) { sharedPreferences.edit().putBoolean(logVerboseKey, value).apply() }

	val swapCrossMoonKey get() = resources.getString(R.string.preferences_swap_cross_moon_key)
	var swapCrossMoon
		get() = sharedPreferences.getBoolean(swapCrossMoonKey, false)
		set(value) { sharedPreferences.edit().putBoolean(swapCrossMoonKey, value).apply() }

	val resolutionKey get() = resources.getString(R.string.preferences_resolution_key)
	var resolution
		get() = sharedPreferences.getString(resolutionKey, resolutionDefault.value)?.let { value ->
			Resolution.values().firstOrNull { it.value == value }
		} ?: resolutionDefault
		set(value) { sharedPreferences.edit().putString(resolutionKey, value.value).apply() }

	val fpsKey get() = resources.getString(R.string.preferences_fps_key)
	var fps
		get() = sharedPreferences.getString(fpsKey, fpsDefault.value)?.let { value ->
			FPS.values().firstOrNull { it.value == value }
		}  ?: fpsDefault
		set(value) { sharedPreferences.edit().putString(fpsKey, value.value).apply() }

	fun validateBitrate(bitrate: Int) = max(2000, min(100000, bitrate))
	val bitrateKey get() = resources.getString(R.string.preferences_bitrate_key)
	var bitrate
		get() = sharedPreferences.getInt(bitrateKey, 0).let { if(it == 0) null else validateBitrate(it) }
		set(value) { sharedPreferences.edit().putInt(bitrateKey, if(value != null) validateBitrate(value) else 0).remove("auto_tune_next_kbps").apply() }
    // Minimum *requested* resolution for PS5 Away Adaptive, not a guarantee about console output.
    var adaptiveAwayResolutionFloor: Int
        get() = sharedPreferences.getInt("adaptive_away_resolution_floor", 540).takeIf { it in listOf(360, 540, 720, 1080) } ?: 540
        set(value) {
            if(value in listOf(360, 540, 720, 1080))
                sharedPreferences.edit().putInt("adaptive_away_resolution_floor", value).apply()
        }
    var bitrateAdaptive: Boolean
        get() = sharedPreferences.getBoolean("bitrate_adaptive", false) && bitrate != null
        set(value) { sharedPreferences.edit().putBoolean("bitrate_adaptive", value).apply() }
	var bitrateQualityPriority: Boolean
		get() = sharedPreferences.getBoolean("bitrate_quality_priority", true)
		set(value) { sharedPreferences.edit().putBoolean("bitrate_quality_priority", value).apply() }
	var minimumBitrateKbps: Int
		get() = sharedPreferences.getInt("nixani_minimum_bitrate", 2000).coerceIn(2000, 50000)
		set(value) { sharedPreferences.edit().putInt("nixani_minimum_bitrate", value.coerceIn(2000, 50000)).apply() }
	var minimumBitrateEnabled: Boolean
		get() = sharedPreferences.getBoolean("nixani_minimum_bitrate_enabled", false)
		set(value) { sharedPreferences.edit().putBoolean("nixani_minimum_bitrate_enabled", value).apply() }
	var holdBitrate: Boolean
		get() = sharedPreferences.getBoolean("nixani_hold_bitrate", false)
		set(value) { sharedPreferences.edit().putBoolean("nixani_hold_bitrate", value).apply() }
	/** Legacy caps and hold/floor only affect Auto after an explicit developer opt-in. */
	var expertBitrateControls: Boolean
		get() = sharedPreferences.getBoolean("expert_bitrate_controls_opt_in", false)
		set(value) { sharedPreferences.edit().putBoolean("expert_bitrate_controls_opt_in", value).apply() }
	var bitrateHomeCapKbps: Int
		get() = sharedPreferences.getInt("bitrate_home_cap_kbps", 50000).coerceIn(2000, 100000)
		set(value) { sharedPreferences.edit().putInt("bitrate_home_cap_kbps", value.coerceIn(2000, 100000)).apply() }
	/** Local Auto ceiling. Default 20 Mbps. 30 and 40 Mbps are explicit opt-in. */
	var localAutoCeilingKbps: Int
		get() = when(sharedPreferences.getInt("local_auto_ceiling_kbps", 20000)) {
			30000 -> 30000
			40000 -> 40000
			else -> 20000
		}
		set(value) {
			val chosen = when(value) { 30000 -> 30000; 40000 -> 40000; else -> 20000 }
			sharedPreferences.edit().putInt("local_auto_ceiling_kbps", chosen).apply()
		}
	var bitrateAwayCapKbps: Int
		get() = sharedPreferences.getInt("bitrate_away_cap_kbps", 15000).coerceIn(2000, 50000)
		set(value) { sharedPreferences.edit().putInt("bitrate_away_cap_kbps", value.coerceIn(2000, 50000)).apply() }
	var tryHomeFirst: Boolean
		get() = sharedPreferences.getBoolean("try_home_first", true)
		set(value) { sharedPreferences.edit().putBoolean("try_home_first", value).apply() }
	var autoTuneNextKbps: Int
		get() = sharedPreferences.getInt("auto_tune_next_kbps", 0)
		set(value) { sharedPreferences.edit().putInt("auto_tune_next_kbps", value.coerceAtLeast(0)).apply() }
	var localFeedbackIntervalMs: Int
		get() = if(sharedPreferences.getInt("local_feedback_interval_ms", 1) == 4) 4 else 1
		set(value) { sharedPreferences.edit().putInt("local_feedback_interval_ms", if(value == 4) 4 else 1).apply() }

	var controllerInputFirst: Boolean
		get() = sharedPreferences.getBoolean("nixani_controller_input_first", true)
		set(value) { sharedPreferences.edit().putBoolean("nixani_controller_input_first", value).apply() }
	val bitrateAuto get() = videoProfileDefaultBitrate.bitrate
	// NIXANI: the bitrate Auto chose for the last session (shown in Settings)
	/** NIXANI v39: Settings "Home upload speed (Mbps)", empty = not set. */
	var homeUploadMbps: Double?
		get() = sharedPreferences.getString("home_upload_mbps", "")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0.0 }
		set(value) { sharedPreferences.edit().putString("home_upload_mbps", if(value != null && value > 0.0) String.format(java.util.Locale.US, "%.1f", value).removeSuffix(".0") else "").apply() }
	var homeUploadText: String
		get() = sharedPreferences.getString("home_upload_mbps", "") ?: ""
		set(value) { sharedPreferences.edit().putString("home_upload_mbps", value.trim()).apply() }

	val bitrateAutoLastKey = "nixani_bitrate_auto_last"
	var bitrateAutoLast: Int
		get() = sharedPreferences.getInt(bitrateAutoLastKey, 0)
		set(value) { sharedPreferences.edit().putInt(bitrateAutoLastKey, value).apply() }
	private val _bitrateAutoFlow by lazy { MutableStateFlow(bitrateAuto) }
	val bitrateAutoFlow: StateFlow<Int> get() = _bitrateAutoFlow.asStateFlow()

	var forceHdr: Boolean
        get() = sharedPreferences.getBoolean("force_hdr10", false)
        set(value) { sharedPreferences.edit().putBoolean("force_hdr10", value).apply() }
	val codecKey get() = resources.getString(R.string.preferences_codec_key)
	var codec
		get() = sharedPreferences.getString(codecKey, codecDefault.value)?.let { value ->
			Codec.values().firstOrNull { it.value == value }
		}  ?: codecDefault
		set(value) { sharedPreferences.edit().putString(codecKey, value.value).apply() }

	private val videoProfileDefaultBitrate get() = ConnectVideoProfile.preset(resolution.preset, fps.preset, codec.codec)
	val videoProfile get() = videoProfileDefaultBitrate.let {
		val bitrate = bitrate
		if(bitrate == null)
			it
		else
			it.copy(bitrate = bitrate)
	}
}
