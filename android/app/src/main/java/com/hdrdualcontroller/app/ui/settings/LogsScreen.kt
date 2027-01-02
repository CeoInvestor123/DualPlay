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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.hdrdualcontroller.app.common.CrashLogger
import com.hdrdualcontroller.app.common.CrashReport
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import com.hdrdualcontroller.app.ui.tvConfirm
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
    val scope = rememberCoroutineScope()
    var crash by remember { mutableStateOf<CrashReport?>(null) }
    fun refreshCrash() {
        scope.launch { crash = withContext(Dispatchers.IO) { CrashLogger.lastCrash(context) } }
    }
	androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
		viewModel.refresh()
        refreshCrash()
		onPauseOrDispose { }
	}
	val dateFormat = DateFormat.getDateInstance(DateFormat.SHORT)
	val timeFormat = SimpleDateFormat("HH:mm:ss:SSS", Locale.getDefault())

	// NIXANI: the last crash the app recorded (Java exception, native signal, ANR), with Share and Clear
	LaunchedEffect(Unit) { refreshCrash() }

	AppScaffold(title = stringResource(R.string.preferences_logs_title), onBack = onBack) { padding ->
		Column(Modifier.fillMaxSize().padding(padding))
		{
		crash?.let { report ->
			CrashCard(report,
                onShare = { scope.launch {
                    try { shareCrash(context, report) }
                    catch(cancelled: CancellationException) { throw cancelled }
                    catch(_: Exception) { Toast.makeText(context, "Could not export crash diagnostics", Toast.LENGTH_SHORT).show() }
                } },
                onClear = { scope.launch { withContext(Dispatchers.IO) { CrashLogger.clearLast(context) }; crash = null } },
                onClearOld = { scope.launch { withContext(Dispatchers.IO) { CrashLogger.clearHistory(context) }; crash = null } })
		}
		var selecting by remember { mutableStateOf(false) }
		var selected by remember { mutableStateOf(setOf<String>()) }
		var shareUrl by remember { mutableStateOf<String?>(null) }
		var shareQr by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
		var shareError by remember { mutableStateOf<String?>(null) }
		var sharing by remember { mutableStateOf(false) }
		val qrOwner = remember { Any() }
        LaunchedEffect(Unit) {
            try { awaitCancellation() }
            finally { withContext(NonCancellable + Dispatchers.IO) { LogShareServer.stop(qrOwner) } }
        }
        val syncEngine = remember { com.hdrdualcontroller.app.sync.UniversalSyncEngine(context.applicationContext) }
        val syncState by syncEngine.state.collectAsState()
        var syncAttempted by remember { mutableStateOf(false) }
        val sendAll: () -> Unit = {
            if(!sharing) {
                sharing = true
                syncAttempted = true
                scope.launch {
                    try {
                        // The engine publishes preparation, delivery and failure status.
                        // Keep it in the focused TV screen instead of also showing a
                        // transient system toast that can fail without a notification host.
                        withContext(Dispatchers.IO) { syncEngine.sendLatestSessionLog() }
                    } finally { sharing = false }
                }
            }
        }
        fun shareItem(action: suspend () -> Unit) {
            if(sharing) return
            sharing = true
            scope.launch {
                try { action() }
                catch(cancelled: CancellationException) { throw cancelled }
                catch(_: Exception) { Toast.makeText(context, "Could not export diagnostics", Toast.LENGTH_SHORT).show() }
                finally { sharing = false }
            }
        }
		fun chosenLogs() = if(selecting && selected.isNotEmpty()) logs.filter { it.filename in selected } else logs
		fun reportText(chosen: List<LogFile>): String = SessionReport.combinedText(SessionReport.build(context, chosen))
		fun exportReport(save: Boolean) {
			if(sharing) return
			val chosen = chosenLogs()
			sharing = true
			scope.launch {
				try {
					val files = withContext(Dispatchers.IO) { SessionReport.build(context, chosen) }
					if(save) {
						val name = withContext(Dispatchers.IO) { SessionReport.saveToDownloads(context, files) }
						Toast.makeText(context, "Saved to Downloads/First Sin/$name", Toast.LENGTH_LONG).show()
					} else {
						val single = withContext(Dispatchers.IO) { SessionReport.singleReportFile(context, files) }
                        SessionReport.share(context, listOf(single), "Send Report")
					}
				} catch(cancelled: CancellationException) {
					throw cancelled
				} catch(_: Exception) {
					Toast.makeText(context, if(save) "Could not save report; try QR download." else "No compatible share app or report unavailable; try QR download or Save to Downloads.", Toast.LENGTH_LONG).show()
				} finally {
					sharing = false
				}
			}
		}
		fun closeShare() {
			shareUrl = null
			shareQr = null
			shareError = null
			sharing = true
            scope.launch {
                try { withContext(Dispatchers.IO) { LogShareServer.stop(qrOwner) } }
                finally { sharing = false }
            }
		}
		fun showInAppShare() {
			if(sharing) return
			shareError = null
			val chosen = chosenLogs()
			sharing = true
			scope.launch {
				try {
					val (url, qr) = withContext(Dispatchers.IO) {
                        val url = LogShareServer.start(context, reportText(chosen), qrOwner)
                        url to com.hdrdualcontroller.app.psn.QrCodeBitmap.encode(url, 512)
                    }
                    shareUrl = url
                    shareQr = qr
				} catch(cancelled: CancellationException) {
                    withContext(NonCancellable + Dispatchers.IO) { LogShareServer.stop(qrOwner) }
					throw cancelled
				} catch(t: Exception) {
					withContext(Dispatchers.IO) { LogShareServer.stop(qrOwner) }
                    shareUrl = null
                    shareQr = null
                    shareError = t.message ?: "The local log server could not start."
				} finally {
					sharing = false
				}
			}
		}

		// Supplemental diagnostics can be synced/exported even without a gameplay session.
        run {
			Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
				Text("One report includes all retained local and received session logs, performance CSV, and available controller, PSN and crash diagnostics. Select individual logs to narrow it. Private values are redacted. QR links expire after five minutes.",
					style = MaterialTheme.typography.bodySmall)
				val sendReport = { exportReport(false) }
				val copyReport: () -> Unit = {
                        if(!sharing) {
                            val chosen = chosenLogs()
                            sharing = true
                            scope.launch {
                                try {
                                    val files = withContext(Dispatchers.IO) { SessionReport.build(context, chosen) }
                                    SessionReport.copy(context, files)
                                } catch(cancelled: CancellationException) {
                                    throw cancelled
                                } catch(_: Exception) {
                                    Toast.makeText(context, "Could not copy report", Toast.LENGTH_SHORT).show()
                                } finally { sharing = false }
                            }
                        }
				}
                val actions = listOf<Pair<String, () -> Unit>>(
                    stringResource(R.string.first_sin_qr_download) to { showInAppShare() },
                    stringResource(R.string.first_sin_save_to_downloads) to { exportReport(true) },
                    stringResource(R.string.first_sin_send_report) to sendReport,
                    stringResource(R.string.first_sin_copy_report) to copyReport
                )
                val columns = if(com.hdrdualcontroller.app.ui.rememberTelevision()) 4 else 2
                actions.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { (label, action) ->
                            TextButton(onClick = action, enabled = !sharing, modifier = Modifier.weight(1f).tvConfirm(enabled = !sharing, onClick = action).dpadTarget()) {
                                Text(label, style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
                TextButton(onClick = sendAll, enabled = !sharing,
                    modifier = Modifier.fillMaxWidth().tvConfirm(enabled = !sharing, onClick = sendAll).dpadTarget()) {
                    Text(stringResource(R.string.first_sin_sync_send_all))
                }
                if(syncAttempted) {
                    Text(syncState.lastError ?: syncState.logTransferStatus ?: stringResource(R.string.first_sin_sync_preparing),
                        color = if(syncState.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodySmall)
                }
                if(logs.isNotEmpty()) {
                    val toggleSelection: () -> Unit = { selecting = !selecting; if(!selecting) selected = emptySet() }
                    Row(Modifier.fillMaxWidth()) {
                        TextButton(onClick = toggleSelection, modifier = Modifier.tvConfirm(onClick = toggleSelection).dpadTarget()) {
                            Text(if(selecting) "Done selecting" else stringResource(R.string.first_sin_select_logs))
                        }
                        if(selecting) {
                            val selectAll: () -> Unit = { selected = logs.map { it.filename }.toSet() }
                            TextButton(onClick = selectAll, modifier = Modifier.tvConfirm(onClick = selectAll).dpadTarget()) {
                                Text(stringResource(R.string.first_sin_select_all_logs))
                            }
                        }
                    }
                }
				if(shareUrl != null || shareError != null) {
					AlertDialog(onDismissRequest = { closeShare() },
						title = { Text(if(shareError != null) "Report unavailable" else "Open report on your phone") },
						text = {
							Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
								shareError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
								shareUrl?.let { url ->
									Text("Connect your phone to the same local network. Scan the QR code or enter this address.")
									shareQr?.let { bitmap ->
										androidx.compose.foundation.Image(bitmap.asImageBitmap(), "Session report QR code", Modifier.size(176.dp).align(Alignment.CenterHorizontally))
									}
									Text(url, style = MaterialTheme.typography.bodySmall)
								}
							}
						},
						confirmButton = {
							TextButton(onClick = { closeShare() }, modifier = Modifier.tvConfirm { closeShare() }.dpadTarget()) { Text("Close") }
						})
				}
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
				LazyColumn(Modifier.fillMaxSize()) {
					items(logs, key = { it.filename }) { logFile ->
						ListItem(
							headlineContent = { Text("${dateFormat.format(logFile.date)} ${timeFormat.format(logFile.date)}") },
							leadingContent = if(!selecting) null else {
								{
									androidx.compose.material3.Checkbox(
										checked = logFile.filename in selected,
										modifier = Modifier.tvConfirm { selected = if(logFile.filename in selected) selected - logFile.filename else selected + logFile.filename }.dpadTarget(),
										onCheckedChange = { on ->
											selected = if(on) selected + logFile.filename else selected - logFile.filename
										})
								}
							},
							supportingContent = {
								Column {
									Text(logFile.filename)
									if(logFile.isSyncedBundle) {
                                        Text("Received diagnostics bundle")
                                        val shareBundle: () -> Unit = { shareItem { shareLogFile(context, logFile) } }
                                        TextButton(onClick = shareBundle, enabled = !sharing, modifier = Modifier.tvConfirm(enabled = !sharing, onClick = shareBundle).dpadTarget()) {
                                            Text(stringResource(R.string.first_sin_sync_share_received))
                                        }
                                    }
                                    else {
                                        val shareCsv: () -> Unit = { shareItem { sharePerformanceCsv(context, logFile) } }
                                        TextButton(onClick = shareCsv, enabled = !sharing, modifier = Modifier.tvConfirm(enabled = !sharing, onClick = shareCsv).dpadTarget()) { Text("Share performance CSV") }
                                    }
								}
							},
							trailingContent = {
								Row {
									val share: () -> Unit = { shareItem { shareLogFile(context, logFile) } }
                                    val delete: () -> Unit = { viewModel.deleteLog(logFile) }
                                    IconButton(onClick = share, enabled = !sharing, modifier = Modifier.tvConfirm(enabled = !sharing, onClick = share).dpadTarget()) {
										DrawableIcon(R.drawable.ic_share, stringResource(R.string.action_share_log))
									}
									IconButton(onClick = delete, enabled = !sharing, modifier = Modifier.tvConfirm(enabled = !sharing, onClick = delete).dpadTarget()) {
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
    var expanded by remember { mutableStateOf(false) }
	Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
	{
		Column(Modifier.padding(8.dp))
		{
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text(stringResource(R.string.crash_last_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.tvConfirm { expanded = !expanded }.dpadTarget()) { Text(if(expanded) "Collapse" else "Details") }
            }
			Text(CrashLogger.formatTime(report.timeMs), style = MaterialTheme.typography.bodySmall)
			Text("App version: " + (CrashLogger.versionOf(report) ?: "not recorded"), style = MaterialTheme.typography.bodySmall)
			Text(report.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            if(expanded) {
			Text(
				report.text.lineSequence().filter { it.isNotBlank() }.take(8).joinToString("\n"),
				style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 8, overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(top = 4.dp))
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End)
			{
				TextButton(onClick = onClear, modifier = Modifier.tvConfirm(onClick = onClear).dpadTarget()) { Text("Dismiss") }
				TextButton(onClick = onClearOld, modifier = Modifier.tvConfirm(onClick = onClearOld).dpadTarget()) { Text("Clear old crashes") }
				TextButton(onClick = onShare, modifier = Modifier.tvConfirm(onClick = onShare).dpadTarget()) { Text(stringResource(R.string.crash_share)) }
			}
            }
		}
	}
}

private suspend fun shareCrash(context: Context, report: CrashReport)
{
	val file = try
	{
        withContext(Dispatchers.IO) { File(File(context.cacheDir, "export_settings").also { it.mkdirs() }, "nixani-last-crash.txt").also {
			it.writeText(LogRedactor.redact(CrashLogger.formatTime(report.timeMs) + "\n" + report.title + "\n\n" + report.text + "\n"))
		} }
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

private suspend fun shareLogFile(context: Context, file: LogFile)
{
	// DUALPLAY: se comparte una copia redactada (sin Session ID, claves ni PIN), nunca el original.
	val redacted = try
	{
		withContext(Dispatchers.IO) { LogRedactor.redactFile(file.file, File(File(context.cacheDir, "export_settings"), "redacted_${file.filename}")) }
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


private suspend fun sharePerformanceCsv(context: Context, file: LogFile)
{
    val exported = withContext(Dispatchers.IO) {
        val rows = file.file.useLines { lines -> PerformanceCsv.extract(lines).toList() }
        if(rows.isEmpty()) null else File(File(context.cacheDir, "export_settings").also { it.mkdirs() },
            "performance_${file.filename.removeSuffix(".log")}.csv").also { target ->
            target.bufferedWriter().use { out ->
                out.appendLine(PerformanceCsv.header)
                rows.forEach { out.appendLine(it) }
            }
        }
    }
    if(exported == null) {
        Toast.makeText(context, "No v56 performance samples in this session", Toast.LENGTH_SHORT).show()
        return
    }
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
        Toast.makeText(context, "Could not export session diagnostics; try QR download.", Toast.LENGTH_SHORT).show()
    }
}

