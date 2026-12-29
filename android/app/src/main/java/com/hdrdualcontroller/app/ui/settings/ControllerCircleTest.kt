// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.hypot

/** 30-second stick circle test. Grades Android sample timing only while a stick is moving. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ControllerCircleTestDialog(onDismiss: () -> Unit)
{
	var status by remember { mutableStateOf("Move both sticks in full circles for 30 seconds.") }
	var samples by remember { mutableStateOf(0) }
	var moving by remember { mutableStateOf(0) }
	var maxGapMs by remember { mutableStateOf(0L) }
	var lastNs by remember { mutableStateOf(0L) }
	var leftBins by remember { mutableStateOf(0) }
	var rightBins by remember { mutableStateOf(0) }
	LaunchedEffect(Unit) {
		delay(30_000)
		status = "Done. Moving samples $moving, max interval ${maxGapMs} ms, left circle bins $leftBins/8, right circle bins $rightBins/8. This is Android sample timing, not hardware polling."
	}
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text("Stick circle test") },
		text = {
			Column(Modifier.fillMaxWidth().pointerInteropFilter { event ->
				if(event.actionMasked == MotionEvent.ACTION_MOVE && event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
					samples++
					val lx = event.getAxisValue(MotionEvent.AXIS_X)
					val ly = event.getAxisValue(MotionEvent.AXIS_Y)
					val rx = event.getAxisValue(MotionEvent.AXIS_Z)
					val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
					val left = hypot(lx, ly) > 0.35f
					val right = hypot(rx, ry) > 0.35f
					if(left || right) {
						moving++
						val now = event.eventTime
						if(lastNs != 0L) maxGapMs = maxOf(maxGapMs, now - lastNs)
						lastNs = now
						if(left) leftBins = leftBins or (1 shl (((atan2(ly, lx) + Math.PI) / (Math.PI / 4)).toInt() and 7))
						if(right) rightBins = rightBins or (1 shl (((atan2(ry, rx) + Math.PI) / (Math.PI / 4)).toInt() and 7))
					} else lastNs = 0L
					status = "Samples $samples, moving $moving, max interval ${maxGapMs} ms"
				}
				true
			}.padding(8.dp)) { Text(status) }
		},
		confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
	)
}

private fun Int.countBits() = Integer.bitCount(this)
