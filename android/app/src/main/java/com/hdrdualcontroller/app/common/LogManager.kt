// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

fun fileProviderAuthority(context: Context) = "${context.packageName}.fileprovider"
private const val baseDirName = "session_logs" // must be in sync with filepaths.xml
private val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US)
private const val filePrefix = "chiaki_session_"
private const val filePostfix = ".log"
private val fileRegex = Regex("$filePrefix(.*)$filePostfix")
private const val keepLogFilesCount = 5

class LogFile private constructor(val logManager: LogManager, val filename: String, val file: File)
{
	val isSyncedBundle: Boolean get() = filename.startsWith("chiaki_session_synced_bundle_")
	val isSynced: Boolean get() = filename.startsWith("chiaki_session_synced_")
	val date = fileRegex.matchEntire(filename)?.groupValues?.get(1)?.let {
		// NIXANI: SimpleDateFormat is not thread-safe and the card monitor thread reads the file list while the UI thread does too
		runCatching { synchronized(dateFormat) { dateFormat.parse(it) } }.getOrNull()
	} ?: Date(file.lastModified())

	companion object
	{
		fun fromFile(logManager: LogManager, file: File) =
			if(file.name.matches(fileRegex)) LogFile(logManager, file.name, file) else null

		fun fromFilename(logManager: LogManager, filename: String) =
			fromFile(logManager, File(logManager.baseDir, filename))
	}
}

class LogManager(context: Context)
{
	private val app = context.applicationContext
	val baseDir: File get() = File(app.filesDir, baseDirName).also {
		it.mkdirs()
	}

	/** App-private dirs that can hold session logs on phones and Android TV, including Android 14 scoped storage. */
	private fun searchDirs(): List<File>
	{
		val dirs = mutableListOf(baseDir, app.filesDir, File(app.cacheDir, baseDirName))
		runCatching { app.getExternalFilesDir(null) }.getOrNull()?.let { external ->
			dirs += File(external, baseDirName)
			dirs += external
		}
		runCatching { app.getExternalFilesDirs(null) }.getOrNull()?.forEach { external ->
			if(external != null)
			{
				dirs += File(external, baseDirName)
				dirs += external
			}
		}
		return dirs.distinctBy { it.absolutePath }
	}

	val files: List<LogFile> get()
	{
		val found = LinkedHashMap<String, LogFile>()
		for(dir in searchDirs())
		{
			val listed = dir.listFiles() ?: continue
			for(file in listed)
			{
				if(!file.isFile || !file.name.matches(fileRegex)) continue
				val log = LogFile.fromFile(this, file) ?: continue
				val previous = found[file.name]
				if(previous == null || file.lastModified() >= previous.file.lastModified())
					found[file.name] = log
			}
		}
		return found.values.sortedByDescending { it.date }
	}

	fun createNewFile(): LogFile
	{
		// Received reports must not evict local session history or be deleted by a new stream.
		val currentFiles = files.filterNot { it.isSynced }
		if(currentFiles.size > keepLogFilesCount)
		{
			currentFiles.subList(keepLogFilesCount, currentFiles.size).forEach {
				it.file.delete()
                File(it.file.parentFile, "hdpcm_" + it.filename).delete()
			}
		}

		val date = Date()
		val filename = "$filePrefix${synchronized(dateFormat) { dateFormat.format(date) }}$filePostfix"
		return LogFile.fromFilename(this, filename)!!
	}
}

