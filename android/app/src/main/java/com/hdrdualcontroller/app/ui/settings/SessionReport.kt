// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.ClipData
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.hdrdualcontroller.app.common.LogFile
import com.hdrdualcontroller.app.common.LogRedactor
import com.hdrdualcontroller.app.common.fileProviderAuthority
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.dualsense.liveControllerTiming
import com.hdrdualcontroller.app.dualsense.liveHidResponseTiming
import com.hdrdualcontroller.app.stream.PerformanceCsv
import java.io.File
import java.io.IOException

/** Builds a redacted session report: log + performance CSV + controller diagnostics. */
internal object SessionReport
{
	fun build(context: Context, logs: List<LogFile>, controller: DualSenseCardMonitor.State = DualSenseCardMonitor.State()): List<File>
	{
		val dir = File(context.cacheDir, "export_settings").also { it.mkdirs() }
		val files = ArrayList<File>()
		logs.forEach { log ->
			files += LogRedactor.redactFile(log.file, File(dir, "redacted_${log.filename}"))
			val rows = try { log.file.useLines { PerformanceCsv.extract(it).toList() } } catch(_: IOException) { emptyList() }
			if(rows.isNotEmpty())
			{
				val csv = File(dir, "performance_${log.filename.removeSuffix(".log")}.csv")
				csv.bufferedWriter().use { out ->
					out.appendLine(PerformanceCsv.header)
					rows.forEach { out.appendLine(it) }
				}
				files += csv
			}
		}
		val diag = File(dir, "controller-diagnostics.txt")
		diag.writeText(LogRedactor.redact(diagnosticsText(controller)))
		files += diag
		return files
	}

	fun diagnosticsText(controller: DualSenseCardMonitor.State): String
	{
		val now = android.os.SystemClock.uptimeMillis() * 1_000_000L
		val timing = liveControllerTiming.snapshot(now)
		val hid = liveHidResponseTiming.snapshot(android.os.SystemClock.elapsedRealtimeNanos())
		return buildString {
			appendLine("First Sin controller diagnostics (redacted)")
			appendLine("Connected: ${controller.connected}")
			appendLine("Transport: ${if(controller.connected) controller.transport else "Not connected"}")
			if(!controller.connected)
				appendLine("Controller state: disconnected or idle after the session. Rates below are not a live gameplay measurement.")
			appendLine("Hardware HID polling rate: Unavailable")
			appendLine("HID GET_REPORT response rate: ${if(controller.connected) hid.rateHz ?: "Unavailable" else "not live (controller disconnected or idle)"}")
			appendLine("Android sample rate: ${if(controller.connected) timing.rateHz ?: "Unavailable" else "not live (controller disconnected or idle)"}")
			appendLine("Active-motion sample rate: ${if(controller.connected) timing.activeRateHz ?: "Unavailable" else "not live (controller disconnected or idle)"}")
			appendLine("Sample timing health: ${com.hdrdualcontroller.app.dualsense.ControllerTimingHealth.label(controller.connected, timing, now, timing.lastSampleNs)}")
			appendLine("Analog processing ceiling is a software limit, not hardware polling.")
		}
	}

	/** Same complete redacted bundle for QR download and a local text export. */
	fun combinedText(files: List<File>): String = files.joinToString("\n\n") { "== ${it.name} ==\n" + it.readText() }

	fun saveToDownloads(context: Context, files: List<File>): String
	{
		require(files.isNotEmpty())
		val name = "First-Sin-session-${System.currentTimeMillis()}.txt"
		val resolver = context.contentResolver
		val values = ContentValues().apply {
			put(MediaStore.Downloads.DISPLAY_NAME, name)
			put(MediaStore.Downloads.MIME_TYPE, "text/plain")
			put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/First Sin")
			put(MediaStore.Downloads.IS_PENDING, 1)
		}
		val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
			?: throw IOException("Could not create Downloads file")
		try {
			val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open Downloads file")
			output.bufferedWriter(Charsets.UTF_8).use { it.write(combinedText(files)) }
			val published = resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
			if(published != 1) throw IOException("Could not publish Downloads file")
			return name
		} catch(t: Exception) {
			runCatching { resolver.delete(uri, null, null) }
			throw t
		}
	}

	fun share(context: Context, files: List<File>, title: String)
	{
		if(files.isEmpty()) return
		val uris = ArrayList(files.map { FileProvider.getUriForFile(context, fileProviderAuthority(context), it) })
		val send = Intent(if(uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
			type = "text/*"
			addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
			if(uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
			else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
			clipData = ClipData.newRawUri("", uris.first()).also { clip ->
				uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
			}
		}
		context.startActivity(Intent.createChooser(send, title))
	}

	fun copy(context: Context, files: List<File>)
	{
		val text = files.joinToString("\n\n") { file ->
			"== ${file.name} ==\n" + file.readText().take(20_000)
		}
		val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
		clipboard.setPrimaryClip(ClipData.newPlainText("First Sin report", LogRedactor.redact(text)))
		Toast.makeText(context, "Redacted report copied", Toast.LENGTH_SHORT).show()
	}
}
