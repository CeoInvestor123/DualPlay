// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.hdrdualcontroller.app.lib.PsnHolepunch
import com.hdrdualcontroller.app.psn.PsnDiag
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** NIXANI: one recorded crash, shown in Settings > Session Logs. */
data class CrashReport(val timeMs: Long, val title: String, val text: String)

/**
 * NIXANI: crash logging, so the next crash leaves a trace.
 *
 *  - Java/Kotlin: [install] puts an uncaught-exception handler in front of the system one. It writes the full stack trace (with
 *    causes, thread name, app version, device) to app-private storage (files/crash/last-crash.txt + crash-history.txt), to the PSN
 *    diagnostic log (files/nixani-psn-log.txt, published to Download/nixani-psn-log.txt) and to the newest session log, then
 *    lets the system handler end the process as before.
 *  - Native: crash-handler.c writes files/crash/native-crash.txt (signal, fault address, thread, short backtrace) when the process
 *    dies from a signal; the note is picked up at the next start ([startupTasks]).
 *  - The system's own record of how the previous process ended (ApplicationExitInfo: crash, native crash, ANR, killed...) is added
 *    at the next start too, which also covers the cases where no handler could run (ANR, kill).
 * Settings > Session Logs shows the last crash with Share and Clear.
 */
object CrashLogger
{
	private const val TAG = "DualPlay"
	private const val DIR = "crash"
	private const val LAST = "last-crash.txt"
	private const val HISTORY = "crash-history.txt"
	private const val NATIVE = "native-crash.txt"
	private const val PREFS = "nixani_crash"
	private const val KEY_LAST_EXIT_TS = "last_exit_ts"
	const val HISTORY_MAX_BYTES = 200_000
	const val TRACE_EXCERPT_CHARS = 16000
	const val TRACE_READ_MAX_BYTES = 128_000

	@Volatile private var installed = false
	@Volatile private var inHandler = false

	fun dir(context: Context) = File(context.applicationContext.filesDir, DIR).also { it.mkdirs() }

	/** Call from Application.onCreate (main thread, before anything else can crash). */
	fun install(app: Context)
	{
		if(installed)
			return
		installed = true
		val context = app.applicationContext
		val previous = Thread.getDefaultUncaughtExceptionHandler()
		Thread.setDefaultUncaughtExceptionHandler { thread, error ->
			if(!inHandler) // a crash inside the handler must not recurse
			{
				inHandler = true
				try
				{
					val title = "Uncaught " + error.javaClass.name + " in thread '" + thread.name + "'"
					record(context, title, formatJavaCrash(thread.name, error, System.currentTimeMillis(), versionInfo(context)))
					publishBlocking(context)
				}
				catch(_: Throwable) {}
			}
			previous?.uncaughtException(thread, error)
		}
	}

    fun backgroundFailure(context: Context, task: String, error: Throwable) {
        runCatching {
            val trace = com.hdrdualcontroller.app.common.LogRedactor.redactSession(formatJavaCrash(task, error, System.currentTimeMillis(), versionInfo(context)))
            record(context, "Background failure: " + task, trace)
        }
    }

    fun <T> guardBackground(task: String, onFailure: (String, Throwable) -> Unit, work: () -> T): T? =
        try { work() } catch(cancel: java.util.concurrent.CancellationException) { throw cancel }
        catch(error: Throwable) { runCatching { onFailure(task, error) }; null }

	/** Background work for the start of the app: native crash handler, the note of a previous native crash, the system's exit reasons. */
	fun startupTasks(app: Context)
	{
		val context = app.applicationContext
		Thread({
			runCatching { val history = File(dir(context), HISTORY); if(history.isFile) history.writeText(trimHistory(history.readText(), HISTORY_MAX_BYTES)) }
        runCatching { importNativeNote(context) }.onFailure { Log.w(TAG, "native crash note import failed", it) }
			runCatching { recordExitReasons(context) }.onFailure { Log.w(TAG, "exit reason import failed", it) }
			runCatching { PsnHolepunch.setCrashNotePath(File(dir(context), NATIVE).absolutePath) }.onFailure { Log.w(TAG, "native crash handler not installed", it) }
		}, "NixaniCrashStartup").apply {
			isDaemon = true
			start()
		}
	}

	// ---- recording ----

	/** Writes [text] as the last crash and appends it to the history, the PSN diagnostic log and the newest session log. Never throws. */
	@Synchronized fun record(context: Context, title: String, text: String, timeMs: Long = System.currentTimeMillis())
	{
		val dir = runCatching { dir(context) }.getOrNull()
		if(dir != null)
		{
			runCatching { File(dir, LAST).writeText(timeMs.toString() + "\n" + title.replace('\n', ' ') + "\n" + text.trimEnd() + "\n") }
			runCatching {
				val history = File(dir, HISTORY)
				val old = if(history.exists()) history.readText() else ""
				history.writeText(trimHistory(old + "==== " + formatTime(timeMs) + " " + title + "\n" + text + "\n", HISTORY_MAX_BYTES))
			}
		}
		runCatching { PsnDiag.init(context); PsnDiag.log("CRASH: " + title + " (full trace in crash-history.txt)") }
		runCatching {
			LogManager(context).files.firstOrNull { !it.isSynced }?.file?.appendText("[E] " + java.time.Instant.now() + " CRASH: " + title + " (full trace in crash-history.txt)\n")
		}
	}

	/** Copies the PSN diagnostic log to Download/nixani-psn-log.txt without blocking the dying process for long. */
	private fun publishBlocking(context: Context)
	{
		val t = Thread({ runCatching { PsnDiag.publish(context) } }, "NixaniCrashPublish")
		t.start()
		runCatching { t.join(2500) }
	}

	fun lastCrash(context: Context): CrashReport?
	{
		val f = File(dir(context), LAST)
		if(!f.exists())
			return null
		return runCatching { parseLast(f.readText()) }.getOrNull()
	}

	fun clearLast(context: Context)
	{
		runCatching { File(dir(context), LAST).delete() }
	}

	fun clearHistory(context: Context)
	{
		runCatching { File(dir(context), HISTORY).delete() }
		clearLast(context)
	}

	/** App version stored in the crash text, or null for an older note that did not record one. */
	fun versionOf(report: CrashReport): String?
	{
		val line = report.text.lineSequence().firstOrNull { it.startsWith("app: ") } ?: return null
		return line.removePrefix("app: ").trim().ifEmpty { null }
	}

	// ---- pure helpers (unit tested) ----

	/** Header, thread, exception and every cause with its frames. */
	fun formatJavaCrash(threadName: String, error: Throwable, timeMs: Long, version: String): String
	{
		val sw = StringWriter()
		error.printStackTrace(PrintWriter(sw))
		return "time: " + formatTime(timeMs) + "\nthread: " + threadName + "\napp: " + version +
			"\ndevice: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n" +
			sw.toString().trimEnd()
	}

	fun parseLast(raw: String): CrashReport?
	{
		val lines = raw.split('\n', limit = 3)
		if(lines.size < 3)
			return null
		val time = lines[0].trim().toLongOrNull() ?: return null
		return CrashReport(time, lines[1], lines[2])
	}

	/** Keeps the newest [maxBytes] characters, cut at a record boundary ("==== ") when there is one. */
	fun trimHistory(text: String, maxBytes: Int): String
	{
        val complete = if(text.endsWith("\n")) text.trimEnd() else text.substringBeforeLast('\n', "").trimEnd()
        if(complete.isEmpty() || maxBytes <= 0) return ""
        val records = complete.split(Regex("(?m)(?=^==== )")).filter { it.isNotBlank() }
        val unique = records.asReversed().distinctBy { record -> record.lineSequence().firstOrNull { it.startsWith("Previous process ended:") }?.substringBefore(", importance") ?: record.trim().substringAfter('\n', record.trim()) }.asReversed()
        val out = ArrayDeque<String>()
        var bytes = 0
        for(record in unique.asReversed()) {
            val line = record.trimEnd() + "\n"
            val size = line.toByteArray(Charsets.UTF_8).size
            if(bytes + size > maxBytes) {
                if(out.isEmpty()) {
                    val trimmed = StringBuilder()
                    var used = 0
                    for(part in line.lineSequence()) {
                        val chunk = part + "\n"
                        val len = chunk.toByteArray(Charsets.UTF_8).size
                        if(used + len > maxBytes) break
                        trimmed.append(chunk); used += len
                    }
                    return trimmed.toString()
                }
                break
            }
            out.addFirst(line); bytes += size
        }
        return out.joinToString("")
	}

	/** Runs of printable ASCII (like strings(1)) from a binary dump, at most [maxChars] in total. */
	/** Reads at most [TRACE_READ_MAX_BYTES] from a previous-exit dump. Never loads an unbounded ANR trace. */
	fun readTraceBytes(input: java.io.InputStream, maxBytes: Int = TRACE_READ_MAX_BYTES): ByteArray
	{
		val cap = maxBytes.coerceAtLeast(0)
		val out = java.io.ByteArrayOutputStream(minOf(cap, 8192))
		val buf = ByteArray(4096)
		var remaining = cap
		while(remaining > 0)
		{
			val n = input.read(buf, 0, minOf(buf.size, remaining))
			if(n <= 0)
				break
			out.write(buf, 0, n)
			remaining -= n
		}
		return out.toByteArray()
	}

	fun excerptTrace(trace: ByteArray, anr: Boolean): String
	{
		if(trace.isEmpty())
			return ""
		val raw = if(anr) String(trace, Charsets.UTF_8).take(TRACE_EXCERPT_CHARS) else nativeExcerpt(trace)
		return LogRedactor.redact(raw)
	}

	/** Keep tombstone backtrace lines, including pc offsets and the faulting thread. */
	fun nativeExcerpt(trace: ByteArray): String
	{
		val text = String(trace, Charsets.UTF_8)
		val useful = text.lineSequence().filter { line ->
			line.contains("signal") || line.contains("fault addr") || line.contains("Abort message") ||
				line.contains("pid:") || line.contains("tid:") || line.contains("name:") ||
				line.contains("backtrace:") || line.contains(" pc ") || line.startsWith("  #") ||
				line.contains("libchiaki-jni.so") || line.contains(">>> ")
		}.joinToString("\n")
		if(useful.isNotBlank())
			return useful.take(TRACE_EXCERPT_CHARS)
		return printableStrings(trace, minLength = 4)
	}

	fun printableStrings(bytes: ByteArray, minLength: Int = 6, maxChars: Int = TRACE_EXCERPT_CHARS): String
	{
		val out = StringBuilder()
		val run = StringBuilder()
		fun flush()
		{
			if(run.length >= minLength && out.length < maxChars)
				out.append(run.take(maxChars - out.length)).append('\n')
			run.setLength(0)
		}
		for(b in bytes)
		{
			val c = b.toInt() and 0xFF
			if(c in 0x20..0x7E)
				run.append(c.toChar())
			else
				flush()
			if(out.length >= maxChars)
				break
		}
		flush()
		return out.toString().trimEnd()
	}

	fun exitReasonName(reason: Int): String = when(reason)
	{
		ApplicationExitInfo.REASON_ANR -> "ANR (app not responding)"
		ApplicationExitInfo.REASON_CRASH -> "CRASH (Java exception)"
		ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (signal)"
		ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
		ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
		ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
		ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
		ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
		ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (killed by the system)"
		ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
		ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
		ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED (swiped away / force stopped)"
		ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
		else -> "OTHER($reason)"
	}

	/** True for exit reasons that mean "the app broke" (as opposed to the user closing it or the system reclaiming memory). */
	fun isCrashReason(reason: Int) =
		reason == ApplicationExitInfo.REASON_CRASH || reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
			reason == ApplicationExitInfo.REASON_ANR || reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE

	// ---- start-up imports ----

	private fun importNativeNote(context: Context)
	{
		val f = File(dir(context), NATIVE)
		if(!f.exists() || f.length() == 0L)
			return
		val text = f.readText()
		f.delete()
		val first = text.lineSequence().firstOrNull() ?: "NATIVE CRASH"
		record(context, "Native crash: " + first.removePrefix("NATIVE CRASH ").trim(), "app: " + versionInfo(context) + "\n" + text.trimEnd())
	}

	private fun recordExitReasons(context: Context)
	{
		val am = context.getSystemService(ActivityManager::class.java) ?: return
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val lastSeen = prefs.getLong(KEY_LAST_EXIT_TS, 0L)
		val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, 8).filter { it.timestamp > lastSeen }.sortedBy { it.timestamp }
		if(infos.isEmpty())
			return
		val javaCrashTimes = lastCrash(context)?.timeMs
		for(info in infos)
		{
			val line = "Previous process ended: " + exitReasonName(info.reason) + ", status " + info.status + ", " + formatTime(info.timestamp) +
				(info.description?.let { ", " + it } ?: "") + ", importance " + info.importance + ", pss " + info.pss + " kB"
			Log.i(TAG, line)
			runCatching { PsnDiag.init(context); PsnDiag.log(line) }
			if(!isCrashReason(info.reason))
				continue
			// the Java handler already recorded a Java crash that happened at (about) this time
			val alreadyHave = info.reason == ApplicationExitInfo.REASON_CRASH && javaCrashTimes != null && Math.abs(javaCrashTimes - info.timestamp) < 15_000
			if(alreadyHave)
				continue
			val trace = runCatching { info.traceInputStream?.use { readTraceBytes(it) } }.getOrNull()
			val excerpt = if(trace == null || trace.isEmpty()) "" else "\nnative trace:\n" +
				excerptTrace(trace, info.reason == ApplicationExitInfo.REASON_ANR)
			record(context, exitReasonName(info.reason), line + "\napp: " + versionInfo(context) + excerpt, info.timestamp)
		}
		prefs.edit().putLong(KEY_LAST_EXIT_TS, infos.maxOf { it.timestamp }).apply()
	}

	private fun versionInfo(context: Context) = try
	{
		val info = context.packageManager.getPackageInfo(context.packageName, 0)
		info.versionName + " (" + info.longVersionCode + ")"
	}
	catch(_: Exception) { "?" }

	fun formatTime(timeMs: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date(timeMs))
}
