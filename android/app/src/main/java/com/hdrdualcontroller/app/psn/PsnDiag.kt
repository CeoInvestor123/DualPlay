// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.hdrdualcontroller.app.lib.PsnHolepunch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NIXANI: diagnostic log for away-from-home play.
 * Lines are appended to an app-private file (filesDir/nixani-psn-log.txt) by Kotlin and by the native code, and copied
 * (overwritten) to Download/nixani-psn-log.txt through MediaStore, which needs no permission. A copy also goes to the
 * app's external files dir. Sensitive values and structured payloads are redacted before logging.
 */
object PsnDiag
{
	const val FILE_NAME = "nixani-psn-log.txt"
	private const val TAG = "NixaniPSN"
	private const val MAX_BYTES = 1_500_000L

	@Volatile private var privateFile: File? = null
	private val lock = Any()
	private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
	@Volatile private var selfTestDone = false

	fun init(context: Context)
	{
		if(privateFile != null)
			return
		synchronized(lock)
		{
			if(privateFile != null)
				return
			val file = File(context.applicationContext.filesDir, FILE_NAME)
			if(file.exists() && file.length() > MAX_BYTES)
				file.delete()
			privateFile = file
			PsnHolepunch.setDiagLogPath(file.absolutePath)
			append("I", "---- Nixani PSN diagnostics, app " + versionInfo(context) + ", Android " + Build.VERSION.RELEASE +
				" (API " + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL + " ----")
		}
	}

	private fun versionInfo(context: Context) = try
	{
		val info = context.packageManager.getPackageInfo(context.packageName, 0)
		info.versionName + " (" + info.longVersionCode + ")"
	}
	catch(_: Exception) { "?" }

	fun redact(text: String): String = com.hdrdualcontroller.app.common.LogRedactor.redactSession(text
		.replace(Regex("(?i)(authorization:\\s*)\\S+(\\s+\\S+)?"), "$1<redacted>")
		.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+"), "$1<redacted>")
		.replace(Regex("(?i)(token\"?\\s*[:=]\\s*\"?)[^\",&\\s}]+"), "$1<redacted>")
		.replace(Regex("(/oauth/token/)[^/?\\s\"]+"), "$1<redacted>")
		.replace(Regex("(?i)(npsso\"?\\s*[:=]\\s*\"?)[^\",&\\s}]+"), "$1<redacted>")
		.replace(Regex("eyJ[A-Za-z0-9._-]{10,}"), "<redacted>"))

	private fun append(level: String, text: String)
	{
		val file = privateFile ?: return
		val line = fmt.format(Date()) + " [" + level + "] " + redact(text) + "\n"
		synchronized(lock) { runCatching { file.appendText(line) } }
	}

	fun log(text: String)
	{
		Log.i(TAG, redact(text))
		append("I", text)
	}

	fun logError(text: String, error: Throwable? = null)
	{
		val full = if(error != null) text + ": " + error.javaClass.simpleName + ": " + (error.message ?: "") else text
		Log.e(TAG, redact(full))
		append("E", full)
	}

	/** One Sony HTTP call from Kotlin. url is logged with the token path segment redacted; body is cut to 2000 characters. */
	fun http(method: String, url: String, status: Int, body: String?)
	{
		val shown = redact(body ?: "").replace('\n', ' ').replace('\r', ' ').take(2000)
		log("HTTP " + method + " " + url + " -> " + status + (if(shown.isNotEmpty()) " body: " + shown else ""))
	}

	/** Copies the log to Download/nixani-psn-log.txt (MediaStore) and to the app's external files dir. Blocking. */
	fun publish(context: Context)
	{
		val file = privateFile ?: return
		val bytes = synchronized(lock) {
			runCatching {
				val raw = file.readText()
				com.hdrdualcontroller.app.common.LogRedactor.redactSession(redact(raw)).toByteArray(Charsets.UTF_8)
			}.getOrNull()
		} ?: return
		runCatching { context.getExternalFilesDir(null)?.let { File(it, FILE_NAME).writeBytes(bytes) } }
		try
		{
			val resolver = context.contentResolver
			val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
			var uri: Uri? = null
			resolver.query(
				collection, arrayOf(MediaStore.MediaColumns._ID),
				MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
				arrayOf(FILE_NAME, "Download/%"), null)?.use {
				if(it.moveToFirst())
					uri = ContentUris.withAppendedId(collection, it.getLong(0))
			}
			if(uri == null)
			{
				val values = ContentValues().apply {
					put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
					put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
					put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
				}
				uri = resolver.insert(collection, values)
			}
			val target = uri ?: throw IllegalStateException("MediaStore insert returned null")
			resolver.openOutputStream(target, "wt")?.use { it.write(bytes) }
		}
		catch(e: Exception)
		{
			Log.e(TAG, "Publishing the diagnostic log to Download failed", e)
		}
	}

	fun publishAsync(context: Context)
	{
		val app = context.applicationContext
		Thread({ publish(app) }, "NixaniPSNPublish").start()
	}

	/** Runs the native network self test once per process (curl/TLS to Sony and GitHub, interfaces, UDP/STUN). Blocking. */
	fun selfTest(context: Context)
	{
		if(selfTestDone)
			return
		selfTestDone = true
		init(context)
		try
		{
			PsnRemote.ensureCaBundle(context)
			log("self test: start")
			PsnHolepunch.selfTest()
			log("self test: done")
		}
		catch(e: Throwable)
		{
			logError("self test failed", e)
		}
		publish(context)
	}
}
