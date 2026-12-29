// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.hdrdualcontroller.app.stream.PerformanceCsv
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.hdrdualcontroller.app.common.CrashLogger
import com.hdrdualcontroller.app.common.CrashReport
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.common.LogFile
import com.hdrdualcontroller.app.common.LogManager
import com.hdrdualcontroller.app.common.LogRedactor
import com.hdrdualcontroller.app.common.ext.viewModelFactory
import com.hdrdualcontroller.app.common.fileProviderAuthority
import com.hdrdualcontroller.app.settings.SettingsLogsViewModel
import com.hdrdualcontroller.app.ui.AppScaffold
import com.hdrdualcontroller.app.ui.DrawableIcon
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvConfirm
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun LogsScreen(onBack: () -> Unit)
{
	val context = LocalContext.current
	val viewModel: SettingsLogsViewModel = viewModel(factory = viewModelFactory { SettingsLogsViewModel(LogManager(context)) })
	val logs by viewModel.sessionLogs.observeAsState(emptyList())
	androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
		viewModel.refresh()
		onPauseOrDispose { }
	}
	val dateFormat = DateFormat.getDateInstance(DateFormat.SHORT)
	val timeFormat = SimpleDateFormat("HH:mm:ss:SSS", Locale.getDefault())

	// NIXANI: the last crash the app recorded (Java exception, native signal, ANR), with Share and Clear
	var crash by remember { mutableStateOf(CrashLogger.lastCrash(context)) }

	AppScaffold(title = stringResource(R.string.preferences_logs_title), onBack = onBack) { padding ->
		Column(Modifier.fillMaxSize().padding(padding))
		{
		crash?.let { report ->
			CrashCard(report, onShare = { shareCrash(context, report) }, onClear = { CrashLogger.clearLast(context); crash = null },
				onClearOld = { CrashLogger.clearHistory(context); crash = null })
		}
		var selecting by remember { mutableStateOf(false) }
		var selected by remember { mutableStateOf(setOf<String>()) }
		var shareUrl by remember { mutableStateOf<String?>(null) }
		var shareQr by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
		var shareError by remember { mutableStateOf<String?>(null) }
		androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LogShareServer.stop() } }
		fun selectedLogs() = if(selecting && selected.isNotEmpty()) logs.filter { it.filename in selected } else listOfNotNull(logs.firstOrNull())
		fun directShare() {
			try { SessionReport.share(context, SessionReport.build(context, selectedLogs()), "Share log file") }
			catch(_: Exception) { Toast.makeText(context, "No share app available; use QR download instead.", Toast.LENGTH_SHORT).show() }
		}
		fun toggleSelection() { selecting = !selecting; if(!selecting) selected = emptySet() }
		fun reportText(): String {
			val chosen = if(selecting && selected.isNotEmpty()) logs.filter { it.filename in selected } else listOfNotNull(logs.firstOrNull())
			return SessionReport.build(context, chosen).joinToString("\n\n") { file ->
				runCatching { file.readText() }.getOrDefault("")
			}
		}
		fun showInAppShare() {
			shareError = null
			try {
				val url = LogShareServer.start(context, reportText())
				shareUrl = url
				shareQr = com.hdrdualcontroller.app.psn.QrCodeBitmap.encode(url, 512)
			} catch(t: Exception) {
				shareUrl = null
				shareQr = null
				shareError = t.message ?: "The local log server could not start."
			}
		}
		if(logs.isNotEmpty()) {
			Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Text("Share or scan to download a redacted session report. QR links expire after five minutes.",
					style = MaterialTheme.typography.bodySmall)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					TextButton(onClick = { directShare() }, modifier = Modifier.weight(1f).dpadTarget().tvConfirm { directShare() }) { Text("Share log file") }
					TextButton(onClick = { showInAppShare() }, modifier = Modifier.weight(1f).dpadTarget().tvConfirm { showInAppShare() }) { Text("QR download") }
				}
				TextButton(onClick = { toggleSelection() }, modifier = Modifier.dpadTarget().tvConfirm { toggleSelection() }) {
					Text(if(selecting) "Done selecting" else stringResource(R.string.first_sin_select_logs))
				}
				TextButton(onClick = {
					try { SessionReport.copy(context, SessionReport.build(context, selectedLogs())) }
					catch(_: Exception) { Toast.makeText(context, "Could not copy report", Toast.LENGTH_SHORT).show() }
				}, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.first_sin_copy_report)) }

				shareError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
				shareUrl?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
				shareQr?.let { bitmap ->
					androidx.compose.foundation.Image(
						bitmap = bitmap.asImageBitmap(),
						contentDescription = "Session log QR code",
						modifier = Modifier.padding(8.dp))
				}
				if(shareUrl != null)
					TextButton(onClick = { shareUrl = null; shareQr = null; LogShareServer.stop() }, modifier = Modifier.dpadTarget()) { Text("Close QR") }
			}
		}
		Box(Modifier.weight(1f).fillMaxWidth())
		{
			if(logs.isEmpty())
				Text(
					stringResource(R.string.session_logs_empty_info),
					textAlign = TextAlign.Center,
					modifier = Modifier.align(Alignment.Center).padding(32.dp))
			else
				LazyColumn {
					items(logs, key = { it.filename }) { logFile ->
						ListItem(
							headlineContent = { Text("${dateFormat.format(logFile.date)} ${timeFormat.format(logFile.date)}") },
							leadingContent = if(!selecting) null else {
								{
									androidx.compose.material3.Checkbox(
										checked = logFile.filename in selected,
										modifier = Modifier.dpadTarget().tvConfirm {
											selected = if(logFile.filename in selected) selected - logFile.filename else selected + logFile.filename
										},
										onCheckedChange = { on ->
											selected = if(on) selected + logFile.filename else selected - logFile.filename
										})
								}
							},
							supportingContent = {
								Column {
									Text(logFile.filename)
									TextButton(onClick = { sharePerformanceCsv(context, logFile) }, modifier = Modifier.dpadTarget()) { Text("Share performance CSV") }
								}
							},
							trailingContent = {
								Row {
									IconButton(onClick = { shareLogFile(context, logFile) }, modifier = Modifier.dpadTarget()) {
										DrawableIcon(R.drawable.ic_share, stringResource(R.string.action_share_log))
									}
									IconButton(onClick = { viewModel.deleteLog(logFile) }, modifier = Modifier.dpadTarget()) {
										DrawableIcon(R.drawable.ic_delete_row, stringResource(R.string.action_delete))
									}
								}
							})
					}
				}
		}
		}
	}
}

@Composable
private fun CrashCard(report: CrashReport, onShare: () -> Unit, onClear: () -> Unit, onClearOld: () -> Unit)
{
	Card(Modifier.fillMaxWidth().padding(12.dp))
	{
		Column(Modifier.padding(12.dp))
		{
			Text(stringResource(R.string.crash_last_title), style = MaterialTheme.typography.titleMedium)
			Text(CrashLogger.formatTime(report.timeMs), style = MaterialTheme.typography.bodySmall)
			Text("App version: " + (CrashLogger.versionOf(report) ?: "not recorded"), style = MaterialTheme.typography.bodySmall)
			Text(report.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
			Text(
				report.text.lines().filter { it.isNotBlank() }.take(8).joinToString("\n"),
				style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 8, overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(top = 4.dp))
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End)
			{
				TextButton(onClick = onClear, modifier = Modifier.dpadTarget()) { Text("Dismiss") }
				TextButton(onClick = onClearOld, modifier = Modifier.dpadTarget()) { Text("Clear old crashes") }
				TextButton(onClick = onShare, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.crash_share)) }
			}
		}
	}
}

private fun shareCrash(context: Context, report: CrashReport)
{
	val file = try
	{
		File(File(context.cacheDir, "export_settings").also { it.mkdirs() }, "nixani-last-crash.txt").also {
			it.writeText(LogRedactor.redact(CrashLogger.formatTime(report.timeMs) + "\n" + report.title + "\n\n" + report.text + "\n"))
		}
	}
	catch(e: IOException) { return }
	val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), file)
	val send = Intent(Intent.ACTION_SEND).also {
		it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		it.type = "text/plain"
		it.putExtra(Intent.EXTRA_STREAM, uri)
		it.clipData = ClipData.newRawUri("", uri)
	}
	context.startActivity(Intent.createChooser(send, context.getString(R.string.crash_share)))
}

private fun shareLogFile(context: Context, file: LogFile)
{
	// DUALPLAY: se comparte una copia redactada (sin Session ID, claves ni PIN), nunca el original.
	val redacted = try
	{
		LogRedactor.redactFile(file.file, File(File(context.cacheDir, "export_settings"), "redacted_${file.filename}"))
	}
	catch(e: IOException)
	{
		return
	}
	val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), redacted)
	val send = Intent(Intent.ACTION_SEND).also {
		it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		it.type = "text/plain"
		it.putExtra(Intent.EXTRA_STREAM, uri)
		it.clipData = ClipData.newRawUri("", uri)
	}
	context.startActivity(Intent.createChooser(send, context.getString(R.string.action_share_log)))
}


private fun sharePerformanceCsv(context: Context, file: LogFile)
{
	val exported = File(File(context.cacheDir, "export_settings").also { it.mkdirs() }, "performance_${file.filename.removeSuffix(".log")}.csv")
	val rows = try {
		file.file.useLines { lines -> PerformanceCsv.extract(lines).toList() }
	} catch(e: IOException) { emptyList() }
	if(rows.isEmpty()) {
		Toast.makeText(context, "No v56 performance samples in this session", Toast.LENGTH_SHORT).show()
		return
	}
	try {
		exported.bufferedWriter().use { out ->
			out.appendLine(PerformanceCsv.header)
			rows.forEach { out.appendLine(it) }
		}
	} catch(e: IOException) { return }
	val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), exported)
	val send = Intent(Intent.ACTION_SEND).also {
		it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		it.type = "text/csv"
		it.putExtra(Intent.EXTRA_STREAM, uri)
		it.clipData = ClipData.newRawUri("", uri)
	}
	context.startActivity(Intent.createChooser(send, "Share performance CSV"))
}

/** Export only the redacted log and numeric performance CSV, never raw logs/settings. */
private fun shareSessionBundle(context: Context, file: LogFile) {
    try {
        val dir = File(context.cacheDir, "export_settings").also { it.mkdirs() }
        val redacted = LogRedactor.redactFile(file.file, File(dir, "redacted_${file.filename}"))
        val uris = arrayListOf(FileProvider.getUriForFile(context, fileProviderAuthority(context), redacted))
        val rows = file.file.useLines { PerformanceCsv.extract(it).toList() }
        if(rows.isNotEmpty()) {
            val csv = File(dir, "performance_${file.filename.removeSuffix(".log")}.csv")
            csv.bufferedWriter().use { out ->
                out.appendLine(PerformanceCsv.header)
                rows.forEach { out.appendLine(it) }
            }
            uris.add(FileProvider.getUriForFile(context, fileProviderAuthority(context), csv))
        } else Toast.makeText(context, context.getString(R.string.first_sin_no_csv), Toast.LENGTH_SHORT).show()
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newRawUri("", uris.first()).also { clip ->
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
        }
        context.startActivity(Intent.createChooser(send, context.getString(R.string.first_sin_share_latest)))
    } catch(e: IOException) {
        Toast.makeText(context, "Could not export session diagnostics", Toast.LENGTH_SHORT).show()
    }
}
