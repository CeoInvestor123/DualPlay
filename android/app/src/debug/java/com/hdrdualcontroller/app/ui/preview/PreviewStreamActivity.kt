package com.hdrdualcontroller.app.ui.preview

import android.net.Uri
import android.os.Bundle
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.session.StreamStateConnected
import com.hdrdualcontroller.app.stream.TransformMode
import com.hdrdualcontroller.app.ui.stream.StreamMappingInfo
import com.hdrdualcontroller.app.ui.stream.StreamOptions
import com.hdrdualcontroller.app.ui.stream.StreamOverlay
import com.hdrdualcontroller.app.ui.theme.DualPlayTheme

/** Debug-only stream screen driven by a sample video. Not a live PS5 session. */
class PreviewStreamActivity : ComponentActivity()
{
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val video = intent.getStringExtra("video") ?: ""
		setContent {
			DualPlayTheme {
				var panelOpen by remember { mutableStateOf(true) }
				var mappingOpen by remember { mutableStateOf(intent.getBooleanExtra("mapping", false)) }
				var playbackFailed by remember { mutableStateOf(video.isBlank()) }
				var phase by remember { mutableFloatStateOf(0f) }
				LaunchedEffect(playbackFailed) {
					while(playbackFailed) {
						phase = (phase + 0.04f) % 1f
						delay(33)
					}
				}
				Box(Modifier.fillMaxSize().background(Color.Black)) {
					if(playbackFailed) {
						Canvas(Modifier.fillMaxSize()) {
							val bands = listOf(Color(0xFF1B4D89), Color(0xFF2E7D4F), Color(0xFF8A4B12), Color(0xFF5A2A82))
							bands.forEachIndexed { index, color ->
								drawRect(color, topLeft = Offset(0f, size.height * index / bands.size), size = androidx.compose.ui.geometry.Size(size.width, size.height / bands.size))
							}
							drawCircle(Color.White, radius = 36f, center = Offset(size.width * phase, size.height * 0.42f))
						}
					} else {
						AndroidView(factory = { context ->
							VideoView(context).apply {
								setOnErrorListener { _, _, _ ->
									playbackFailed = true
									true
								}
								if(video.startsWith("/")) setVideoPath(video.removePrefix("file://"))
								else setVideoURI(Uri.parse(video))
								setOnPreparedListener { player ->
									player.isLooping = true
									start()
								}
							}
						}, modifier = Modifier.fillMaxSize())
					}
					Text(
						"Preview - sample video, not live PS5",
						color = Color.White,
						fontSize = 22.sp,
						modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp)
							.background(Color(0xCC000000)).padding(horizontal = 16.dp, vertical = 8.dp)
					)
					StreamOverlay(
						consoleName = "BLUE-LOCK preview",
						state = StreamStateConnected,
						panelOpen = panelOpen,
						onPanelOpenChange = { panelOpen = it },
						options = StreamOptions(
							onScreenControls = false, touchpadOnly = false, microphone = false,
							displayMode = TransformMode.FIT, controlsOpacityPercent = 100,
							onOnScreenControls = {}, onTouchpadOnly = {}, onMicrophone = {},
							onDisplayMode = {}, onControlsOpacity = {}),
						onReconnect = {},
						onQuit = { finish() },
						onSubmitPin = {},
						controllerStatus = DualSenseCardMonitor.State(connected = false),
						mapping = StreamMappingInfo(
							visible = mappingOpen,
							onOpen = { mappingOpen = true; panelOpen = true },
							onClose = { mappingOpen = false },
							onShown = {},
							onHidden = {},
							live = { com.hdrdualcontroller.app.input.LiveSnapshot.EMPTY },
							onChanged = { _, _, _ -> })
					)
				}
			}
		}
	}
}
