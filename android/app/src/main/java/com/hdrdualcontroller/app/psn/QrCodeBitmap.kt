// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Local QR renderer. OAuth URLs never leave the device for encoding. */
internal object QrCodeBitmap {
	fun encode(text: String, sizePx: Int = 512): Bitmap? {
		if(text.isBlank() || sizePx < 64) return null
		return try {
			val matrix = QRCodeWriter().encode(
				text, BarcodeFormat.QR_CODE, sizePx, sizePx,
				mapOf(
					EncodeHintType.MARGIN to 1,
					EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
					EncodeHintType.CHARACTER_SET to "UTF-8"))
			val pixels = IntArray(sizePx * sizePx)
			for(y in 0 until sizePx) {
				val row = y * sizePx
				for(x in 0 until sizePx)
					pixels[row + x] = if(matrix[x, y]) Color.BLACK else Color.WHITE
			}
			Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
				it.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
			}
		} catch(_: Exception) { null }
	}
}
