// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Display
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.lib.Codec
import com.hdrdualcontroller.app.lib.ConnectVideoProfile

/** HDR10 output is requested from the PS5 only when HDR is selected. Display reports are diagnostic,
 * not a veto: external HDMI/display bridges may omit HDR capabilities. Force is an explicit fallback
 * for hardware HEVC decoders that fail to advertise a Main10 profile. */
internal object HdrDecision {
    fun allowRequestedHdr(main10: Boolean, hardwareHevc: Boolean, force: Boolean): Boolean =
        hardwareHevc && (main10 || force)
}

object HdrSupport {
    private const val TAG = "HdrSupport"
    @Volatile var pendingLog: List<String> = emptyList()
    private data class DecoderEvidence(val name: String, val hardware: Boolean, val accelerated: Boolean, val profiles: List<Int>, val error: String?)
    private fun decoderEvidence(): List<DecoderEvidence> = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
        }.map { info ->
            val caps = runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).profileLevels.map { it.profile }.distinct() }
            DecoderEvidence(info.name, !info.isSoftwareOnly, info.isHardwareAccelerated, caps.getOrDefault(emptyList()), caps.exceptionOrNull()?.javaClass?.simpleName)
        }
    }.getOrElse { listOf(DecoderEvidence("enumeration unavailable", false, false, emptyList(), it.javaClass.simpleName)) }
    private fun main10(profile: Int) = profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
        profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
        profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus

    @Suppress("DEPRECATION")
    private fun activeDisplay(context: Context): Display? = runCatching { context.display }.getOrNull()
        ?: context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    @Suppress("DEPRECATION")
    fun displaySupportsHdr10(context: Context): Boolean = runCatching {
        activeDisplay(context)?.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true
    }.getOrDefault(false)
    fun hasHardwareHevcMain10Decoder(): Boolean = decoderEvidence().any { it.hardware && it.profiles.any(::main10) }
    fun isAvailable(context: Context): Boolean {
        val decoders = decoderEvidence()
        return HdrDecision.allowRequestedHdr(decoders.any { it.hardware && it.profiles.any(::main10) },
            decoders.any { it.hardware }, true)
    }

    @Suppress("DEPRECATION")
    fun adjust(context: Context, profile: ConnectVideoProfile): ConnectVideoProfile {
        if(profile.codec != Codec.CODEC_H265_HDR) {
            pendingLog = listOf("HDR: requested codec=${profile.codec}; HDR10 not requested")
            return profile
        }
        val decoders = decoderEvidence()
        val display = activeDisplay(context)
        val types = runCatching { display?.hdrCapabilities?.supportedHdrTypes?.toList() }.getOrNull()
        val mode = if(Build.VERSION.SDK_INT >= 34) runCatching { display?.mode?.supportedHdrTypes?.toList() }.getOrNull() else null
        val isScreenHdr = runCatching { display?.isHdr }.getOrNull()
        val hardware = decoders.any { it.hardware }
        val hasMain10 = decoders.any { it.hardware && it.profiles.any(::main10) }
        val force = true // Explicit HDR10 codec selection requests HDR10 on hardware HEVC; display reports remain diagnostic.
        val allowed = HdrDecision.allowRequestedHdr(hasMain10, hardware, force)
        val lines = buildList {
            add("HDR: display id=${display?.displayId ?: "unknown"}, Display.getHdrCapabilities types=${types ?: "unavailable"}, Mode.getSupportedHdrTypes=${mode ?: "unavailable"}, isScreenHdr=${isScreenHdr ?: "unknown"}, API=${Build.VERSION.SDK_INT}")
            if(decoders.isEmpty()) add("HDR: no HEVC decoders reported")
            decoders.forEach { add("HDR: decoder=${it.name}, nonSoftware=${it.hardware}, hardwareAccelerated=${it.accelerated}, profiles=${it.profiles}, Main10/HDR10=${it.profiles.any(::main10)}, query error=${it.error ?: "none"}") }
            add("HDR: requested HDR10, hardware HEVC=$hardware, Main10/HDR10=$hasMain10, force=$force, selected=${if(allowed) "HEVC HDR10 (display report advisory, physical output unverified)" else "HEVC SDR (no eligible decoder)"}")
        }
        pendingLog = lines
        lines.forEach { Log.i(TAG, it) }
        return if(allowed) profile else profile.copy(codec = Codec.CODEC_H265)
    }
}
