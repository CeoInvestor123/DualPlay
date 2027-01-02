// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.psn

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.StrictMode
import android.util.Log
import com.hdrdualcontroller.app.common.LogRedactor
import com.hdrdualcontroller.app.lib.PsnHolepunch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Diagnostic callers never perform file I/O, regex or wait for the writer.
 * Native/legacy diagnostics use a separate file: retain the full export redactor
 * for those lines because they were not written by the Kotlin redactor.
 */
object PsnDiag {
    const val FILE_NAME = "nixani-psn-log.txt"
    internal const val KOTLIN_FILE = "nixani-psn-kotlin.txt"
    private const val TAG = "NixaniPSN"
    internal const val MAX_BYTES = 256 * 1024L
    private const val MAX_PENDING = 1024
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "NixaniPSNWriter").apply { isDaemon = true }
    }
    private val initialization = AtomicReference<FutureTask<Unit>?>(null)
    private val pending = AtomicInteger()
    private val dropped = AtomicInteger()
    private val selfTestDone = AtomicBoolean()
    // Only the writer accesses these.
    private var privateFile: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        val app = context.applicationContext
        val task = FutureTask<Unit> {
            privateFile = File(app.filesDir, KOTLIN_FILE)
            // Keep the legacy path for native writers and compatibility.
            runCatching { PsnHolepunch.setDiagLogPath(File(app.filesDir, FILE_NAME).absolutePath) }
            writeLine("I", "---- First Sin PSN diagnostics, app " + versionInfo(app) +
                ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") ----", System.currentTimeMillis())
        }
        val existing = initialization.get()
        val ready = if(existing != null) existing else if(initialization.compareAndSet(null, task)) {
            writer.execute(task)
            task
        } else initialization.get()!!
        // Native PSN callers rely on init before entering JNI. Only background
        // callers wait; the UI never waits for initialization or the writer.
        if(Looper.myLooper() != Looper.getMainLooper()) runCatching { ready.get() }
    }

    private fun versionInfo(context: Context) = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName + " (" + info.longVersionCode + ")"
    } catch(_: Exception) { "?" }

    // Keep the existing PSN-specific credential coverage as well as the common
    // redactor. Precompile once and bound work per line, including legacy files.
    private val auth = Regex("""(?i)(authorization:\s*)\S+(\s+\S+)?""")
    private val bearer = Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/=-]+""")
    private val token = Regex("""(?i)(token"?\s*[:=]\s*"?)[^",&\s}]+""")
    private val oauth = Regex("""(/oauth/token/)[^/?\s"]+""")
    private val npsso = Regex("""(?i)(npsso"?\s*[:=]\s*"?)[^",&\s}]+""")
    private val jwt = Regex("""eyJ[A-Za-z0-9._-]{10,}""")
    private fun psnLine(line: String): String {
        if(line.length > LogRedactor.MAX_LINE_CHARS) return "[oversized diagnostic line omitted]"
        return line.replace(auth, "$1<redacted>").replace(bearer, "$1<redacted>")
            .replace(token, "$1<redacted>").replace(oauth, "$1<redacted>")
            .replace(npsso, "$1<redacted>").replace(jwt, "<redacted>")
    }
    fun redact(text: String): String = buildString {
        LogRedactor.redactLines(text.lineSequence().map(::psnLine), this)
    }

    private fun writeLine(level: String, text: String, at: Long) {
        val clean = redact(text)
        if(level == "E") Log.e(TAG, clean) else Log.i(TAG, clean)
        val file = privateFile ?: return
        val line = fmt.format(Date(at)) + " [" + level + "] " + clean + "\n"
        val bytes = line.toByteArray(Charsets.UTF_8)
        if(file.length() + bytes.size > MAX_BYTES && file.exists()) {
            val rotated = File(file.path + ".1")
            if(!file.renameTo(rotated)) return
        }
        file.appendBytes(bytes)
    }

    private fun append(level: String, text: String) {
        if(pending.incrementAndGet() > MAX_PENDING) {
            pending.decrementAndGet()
            dropped.incrementAndGet()
            return
        }
        // Bound queued memory and omit, rather than partially expose, huge payloads.
        val value = if(text.length <= 8192) text else "[oversized diagnostic message omitted]"
        val at = System.currentTimeMillis()
        writer.execute {
            try {
                val lost = dropped.getAndSet(0)
                if(lost > 0) writeLine("W", "$lost diagnostic messages dropped (writer backlog)", at)
                writeLine(level, value, at)
            } catch(_: Exception) {
                Log.w(TAG, "Diagnostic write failed")
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    fun log(text: String) = append("I", text)
    fun logError(text: String, error: Throwable? = null) =
        append("E", if(error == null) text else text + ": " + error.javaClass.simpleName + ": " + (error.message ?: ""))

    fun http(method: String, url: String, status: Int, body: String?) {
        // Do not include a partial, potentially unredactable structured body.
        val shown = when {
            body.isNullOrEmpty() -> ""
            body.length > 2000 -> " body: [oversized diagnostic payload omitted]"
            else -> " body: " + body.replace('\n', ' ').replace('\r', ' ')
        }
        log("HTTP $method $url -> $status$shown")
    }

    fun sourceFiles(context: Context): List<File> {
        val dir = context.applicationContext.filesDir
        return listOf(KOTLIN_FILE + ".1", KOTLIN_FILE, FILE_NAME + ".1", FILE_NAME)
            .map { File(dir, it) }.filter { it.isFile && it.length() > 0 }
    }

    /** Explicit export only. Snapshot the writer queue, then do all reads and
     * native/legacy redaction on the export thread, with no writer lock held.
     * Kotlin lines are already redacted at ingestion.
     */
    fun export(context: Context, destination: File): Boolean {
        if(Looper.myLooper() == Looper.getMainLooper()) StrictMode.noteSlowCall("PSN export on main")
        // Wait only on the export thread; this also includes recently queued lines.
        writer.submit {}.get(15, TimeUnit.SECONDS)
        val sources = sourceFiles(context)
        if(sources.isEmpty()) return false
        destination.parentFile?.mkdirs()
        destination.bufferedWriter().use { out ->
            for(file in sources) {
                val kotlin = file.name.startsWith(KOTLIN_FILE)
                // Rotation may occur concurrently; tolerate a vanished source,
                // never share a raw native file and never block a producer.
                val reader = try { file.bufferedReader() } catch(_: java.io.FileNotFoundException) { continue }
                reader.use {
                    out.appendLine(if(kotlin) "-- Kotlin PSN diagnostics --" else "-- Native / legacy PSN diagnostics --")
                    if(kotlin) it.copyTo(out)
                    else LogRedactor.redactLines(it.lineSequence().map(::psnLine), out)
                    out.appendLine()
                }
            }
        }
        return true
    }

    fun publish(context: Context) {
        if(Looper.myLooper() == Looper.getMainLooper()) {
            StrictMode.noteSlowCall("PSN publish requested on main")
            publishAsync(context)
            return
        }
        context.getExternalFilesDir(null)?.let { export(context, File(it, FILE_NAME)) }
    }

    fun publishAsync(context: Context) {
        val app = context.applicationContext
        Thread({ runCatching { publish(app) }.onFailure {
            com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(app, "PSN diagnostic publish", it)
        } }, "NixaniPSNPublish").start()
    }

    fun selfTest(context: Context) {
        if(!selfTestDone.compareAndSet(false, true)) return
        init(context)
        try {
            PsnRemote.ensureCaBundle(context)
            log("self test: start")
            PsnHolepunch.selfTest()
            log("self test: done")
        } catch(e: Throwable) {
            logError("self test failed", e)
        }
    }
}
