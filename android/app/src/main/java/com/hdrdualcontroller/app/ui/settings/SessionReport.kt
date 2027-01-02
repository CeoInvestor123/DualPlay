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
import com.hdrdualcontroller.app.common.CrashLogger
import com.hdrdualcontroller.app.common.LogFile
import com.hdrdualcontroller.app.common.LogManager
import com.hdrdualcontroller.app.common.LogRedactor
import com.hdrdualcontroller.app.common.fileProviderAuthority
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.dualsense.liveControllerTiming
import com.hdrdualcontroller.app.dualsense.liveHidResponseTiming
import com.hdrdualcontroller.app.stream.PerformanceCsv
import com.hdrdualcontroller.app.psn.PsnDiag
import com.hdrdualcontroller.app.sync.SessionLogSync
import java.io.File
import java.io.IOException

/** Builds a redacted session report: log + performance CSV + controller diagnostics. */
internal object SessionReport
{
	fun build(context: Context, logs: List<LogFile>, controller: DualSenseCardMonitor.State = DualSenseCardMonitor.State(),
        dir: File = File(context.cacheDir, "export_settings").also { it.mkdirs() }): List<File>
	{
		val files = ArrayList<File>()
		logs.forEach { log ->
            val redacted = LogRedactor.redactFile(log.file, File(dir, "redacted_${log.filename}"))
            files += redacted
            val trace = File(log.file.parentFile, "hdpcm_" + log.filename)
            if(!log.isSynced && trace.isFile) files += LogRedactor.redactFile(trace, File(dir, "redacted_" + trace.name))
            // Incoming bundles already have separately labelled CSVs and source diagnostics.
            // Never treat the combined text of multiple sessions as a single timeline.
            if(log.isSyncedBundle) return@forEach
			val rows = redacted.useLines { PerformanceCsv.extract(it).toList() }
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
        if(logs.isEmpty() || logs.any { !it.isSyncedBundle }) {
            val diag = File(dir, "controller-diagnostics.txt")
            diag.writeText(LogRedactor.redact(diagnosticsText(controller)))
            files += diag
            val psn = File(dir, "redacted_${PsnDiag.FILE_NAME}")
            if(PsnDiag.export(context, psn)) files += psn
            for(source in crashLogs(context)) {
                files += LogRedactor.redactFile(source, File(dir, "redacted_${source.name}"))
            }
        }
		return files
	}

    private fun crashLogs(context: Context): List<File> {
        val history = File(CrashLogger.dir(context), "crash-history.txt")
        val last = File(CrashLogger.dir(context), "last-crash.txt")
        return listOf(if(history.isFile && history.length() > 0) history else last).filter { it.isFile && it.length() > 0 }
    }

    /** Explicit paired transfer uses the same combined collector and text as QR Download
     * for every retained local session. Never echo a previously received peer report.
     * Imported bundles remain exportable from Session Logs on the receiving device. */
    fun syncBundle(context: Context): String {
        val logs = LogManager(context).files.filterNot { it.isSynced }
        val sources = logs.map { it.file } + crashLogs(context) + PsnDiag.sourceFiles(context)
        check(sources.isNotEmpty()) { "No local diagnostics to send" }
        check(sources.all { it.length() <= SessionLogSync.MAX_BUNDLE_BYTES } &&
            sources.sumOf { it.length() } <= SessionLogSync.MAX_BUNDLE_BYTES) {
            "Complete diagnostic bundle exceeds 32 MB; use QR download or Save to Downloads."
        }
        val parent = File(context.cacheDir, "export_settings").also { it.mkdirs() }
        val temp = java.nio.file.Files.createTempDirectory(parent.toPath(), "sync-").toFile()
        try {
            val files = build(context, logs, dir = temp).toMutableList()
            if(logs.isEmpty()) {
                // Preserve the established pre-session diagnostics transfer, but never
                // imply that it contains a gameplay session when no local log exists.
                val manifest = File(temp, "sync-manifest.txt")
                manifest.writeText("Local session logs: 0\nSupplemental diagnostics only. Start and end a stream before syncing gameplay evidence.\n")
                files += manifest
            }
            check(files.sumOf { it.length() } <= SessionLogSync.MAX_BUNDLE_BYTES) {
                "Complete diagnostic bundle exceeds 32 MB; use QR download or Save to Downloads."
            }
            return SessionLogSync.wrapCombinedText(combinedText(files))
        } finally { temp.deleteRecursively() }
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
	fun combinedText(files: List<File>): String = SessionLogSync.withContents(SessionLogSync.BUNDLE_HEADER + "\n" + files.joinToString("\n\n") { "== ${it.name} ==\n" + it.readText().let { body -> if(body.endsWith("\n")) body else body + "\n" } }).substringAfter("\n")

    /** One shareable text attachment, with explicit source sections. */
    fun singleReportFile(context: Context, files: List<File>): File {
        require(files.isNotEmpty())
        val destination = File.createTempFile("First-Sin-All-Logs-", ".txt",
            File(context.cacheDir, "export_settings").also { it.mkdirs() })
        destination.bufferedWriter(Charsets.UTF_8).use { writer ->
            writeSections(writer, files)
        }
        return destination
    }

    private fun writeSections(writer: java.io.Writer, files: List<File>) {
        files.forEachIndexed { index, file ->
            if(index > 0) writer.write("\n\n")
            writer.write("== ${file.name} ==\n")
            val body = file.readText()
            writer.write(body)
            if(!body.endsWith("\n")) writer.write("\n")
        }
    }

    /** Only an explicitly enabled, authenticated bundle receive can create this distinct export. */
    fun saveReceivedBundle(context: Context, text: String): String {
        require(SessionLogSync.isBundle(text))
        val name = "First-Sin-Universal-Sync-${System.currentTimeMillis()}.txt"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/First Sin")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Could not create combined export")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Could not open combined export")
            stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) == 1)
            return name
        } catch(t: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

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
			output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writeSections(writer, files)
            }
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

	suspend fun copy(context: Context, files: List<File>)
	{
		val clipboardText = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val text = files.joinToString("\n\n") { file ->
            val contents = file.bufferedReader().use { reader ->
                val buffer = CharArray(20_001)
                var count = 0
                while(count < buffer.size) {
                    val next = reader.read(buffer, count, buffer.size - count)
                    if(next <= 0) break
                    count += next
                }
                String(buffer, 0, minOf(count, 20_000)) +
                    if(count > 20_000) "\n[Clipboard excerpt only; use Save to Downloads or Send Report for the complete file.]" else ""
            }
            "== ${file.name} ==\n" + contents
        }
		val bounded = if(text.length > LogRedactor.MAX_INPUT_CHARS - 120)
            text.take(LogRedactor.MAX_INPUT_CHARS - 120) + "\n[Clipboard excerpt only; use Save to Downloads or Send Report for the complete report.]"
        else text
        LogRedactor.redact(bounded)
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
		clipboard.setPrimaryClip(ClipData.newPlainText("First Sin report", clipboardText))
		Toast.makeText(context, "Redacted report copied", Toast.LENGTH_SHORT).show()
	}
}

