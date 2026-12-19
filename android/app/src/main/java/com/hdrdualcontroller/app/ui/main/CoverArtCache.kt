// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** In-memory + disk cache for Recently Played covers. Decode stays off the main thread. */
internal object CoverArtCache {
	private const val MAX_PX = 384
	private val memory = object: LruCache<String, Bitmap>(24) {}

	fun maxPx() = MAX_PX

	fun sampleSize(width: Int, height: Int, maxPx: Int = MAX_PX): Int {
		var sample = 1
		var w = width
		var h = height
		while(w / 2 >= maxPx && h / 2 >= maxPx) {
			w /= 2
			h /= 2
			sample *= 2
		}
		return sample.coerceAtLeast(1)
	}

	fun get(context: Context, imageUrl: String): Bitmap? {
		if(imageUrl.isBlank()) return null
		memory.get(imageUrl)?.let { return it }
		val disk = diskFile(context, imageUrl)
		if(disk.isFile) {
			decodeFile(disk)?.let {
				memory.put(imageUrl, it)
				return it
			}
		}
		val downloaded = download(imageUrl) ?: return null
		runCatching { disk.writeBytes(downloaded) }
		val bitmap = decodeBytes(downloaded) ?: return null
		memory.put(imageUrl, bitmap)
		return bitmap
	}

	private fun diskFile(context: Context, imageUrl: String): File {
		val dir = File(context.cacheDir, "coverArt").apply { mkdirs() }
		val key = MessageDigest.getInstance("SHA-256").digest(imageUrl.toByteArray())
			.joinToString("") { "%02x".format(it.toInt() and 255) }
		return File(dir, key)
	}

	private fun decodeFile(file: File): Bitmap? {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeFile(file.absolutePath, bounds)
		val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
		return BitmapFactory.decodeFile(file.absolutePath, opts)
	}

	private fun decodeBytes(bytes: ByteArray): Bitmap? {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
		val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
		return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
	}

	private fun download(imageUrl: String): ByteArray? = runCatching {
		val url = URL(imageUrl)
		require(url.protocol == "https" && (url.host.endsWith(".playstation.com") ||
			url.host.endsWith(".playstation.net") || url.host.endsWith(".sonyentertainmentnetwork.com")))
		val conn = url.openConnection() as HttpsURLConnection
		try {
			conn.instanceFollowRedirects = false
			conn.connectTimeout = 5000
			conn.readTimeout = 6000
			if(conn.responseCode != 200) return@runCatching null
			conn.inputStream.use { it.readBytes() }
		} finally {
			conn.disconnect()
		}
	}.getOrNull()
}
