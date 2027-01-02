package com.hdrdualcontroller.app.ui.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsFocused
import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import com.hdrdualcontroller.app.stream.OverlayLayoutPolicy
import com.hdrdualcontroller.app.ui.stream.StreamStatusInfo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import com.hdrdualcontroller.app.ui.dpadTarget
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.session.StreamStateConnected
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.stream.TransformMode
import com.hdrdualcontroller.app.ui.main.ConsoleCarousel
import com.hdrdualcontroller.app.ui.main.ConsoleActionRow
import com.hdrdualcontroller.app.ui.main.ConsoleConnectBar
import com.hdrdualcontroller.app.ui.main.DualSenseDiagnosticsContent
import com.hdrdualcontroller.app.ui.main.HomeCarouselItem
import com.hdrdualcontroller.app.ui.main.TvNavRail
import com.hdrdualcontroller.app.ui.settings.DualSenseLivePad
import com.hdrdualcontroller.app.ui.settings.LogsScreen
import com.hdrdualcontroller.app.ui.stream.StreamMappingInfo
import com.hdrdualcontroller.app.ui.stream.StreamOptions
import com.hdrdualcontroller.app.ui.stream.StreamQuickActions
import com.hdrdualcontroller.app.ui.stream.StreamOverlay
import com.hdrdualcontroller.app.ui.theme.DualPlayTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * JVM Compose screenshots used when Android emulators cannot boot (no KVM).
 * Mock console names and logs only; no credentials.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-xhdpi")
class BetaPreviewScreenshotTvTest
{
	@get:Rule val compose = createAndroidComposeRule<PreviewHostActivity>()

	@Test fun homeHeaderMusicThenLogs()
	{
		var opened = false
		compose.setContent {
			DualPlayTheme {
				com.hdrdualcontroller.app.ui.main.HomeHeaderBar(
					controller = DualSenseCardMonitor.State(), musicEnabled = false,
					onToggleMusic = {}, onDiscover = {}, discoveryActive = true, onOpenLogs = { opened = true })
			}
		}
		compose.waitForIdle()
		val context = RuntimeEnvironment.getApplication()
		val logs = compose.onNodeWithContentDescription(context.getString(R.string.preferences_logs_title))
		val wifi = compose.onNodeWithContentDescription(context.getString(com.hdrdualcontroller.app.R.string.action_discover))
		val music = compose.onNodeWithContentDescription(context.getString(com.hdrdualcontroller.app.R.string.first_sin_music_turn_on))
		wifi.assertDoesNotExist() // TV discovery is automatic; the redundant header icon was removed.
		org.junit.Assert.assertTrue(music.fetchSemanticsNode().boundsInRoot.left < logs.fetchSemanticsNode().boundsInRoot.left)
		logs.performClick()
		compose.runOnIdle { org.junit.Assert.assertTrue(opened) }
		compose.saveShot("tv-home-log-shortcut")
	}

    @Test fun homeHeaderLiveControlsAndLogsAcceptNativeDpadConfirm() {
        var mapping = 0
        var logsOpened = 0
        compose.setContent {
            DualPlayTheme {
                com.hdrdualcontroller.app.ui.main.HomeHeaderBar(
                    controller = DualSenseCardMonitor.State(), musicEnabled = false,
                    onToggleMusic = {}, onDiscover = {}, discoveryActive = true,
                    onOpenLogs = { logsOpened++ }, onOpenMapping = { mapping++ })
            }
        }
        val live = compose.onNodeWithText("Live controls")
        live.requestFocus()
        compose.waitForIdle()
        live.assertIsFocused()
        sendNativeDpadCenter()
        compose.runOnIdle { org.junit.Assert.assertEquals(1, mapping) }
        val logs = compose.onNodeWithContentDescription(compose.activity.getString(R.string.preferences_logs_title))
        logs.requestFocus()
        compose.waitForIdle()
        logs.assertIsFocused()
        sendNativeDpadCenter()
        compose.runOnIdle { org.junit.Assert.assertEquals(1, logsOpened) }
        // Bluetooth Cross is normally delivered as BUTTON_A, not DPAD_CENTER.
        sendNativeConfirm(KeyEvent.KEYCODE_BUTTON_A, android.view.InputDevice.SOURCE_GAMEPAD)
        compose.runOnIdle { org.junit.Assert.assertEquals(2, logsOpened) }
    }

    private fun sendNativeDpadCenter() =
        sendNativeConfirm(KeyEvent.KEYCODE_DPAD_CENTER, android.view.InputDevice.SOURCE_DPAD)

    private fun sendNativeConfirm(keyCode: Int, source: Int) {
        val host = compose.activity
        compose.runOnIdle {
            val now = android.os.SystemClock.uptimeMillis()
            host.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source))
            host.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source))
        }
        compose.waitForIdle()
    }

	@Test fun homeRailAndConsoleFocus()
	{
		compose.setContent {
			DualPlayTheme {
				Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
					TvNavRail("home", {}, {}, {}, {})
					Column(Modifier.weight(1f).padding(24.dp)) {
						androidx.compose.material3.Text(
							"DEMO consoles · mock data, no PlayStation connected",
							color = MaterialTheme.colorScheme.primary)
						ConsoleCarousel(demoConsoles(), "lan:bluelock", {}, {}, television = true)
						ConsoleConnectBar(demoConsoles().first(), {}, {})
						ConsoleActionRow({}, {}, {}, {})
					}
				}
			}
		}
		compose.waitForIdle()
		runCatching { compose.onNodeWithText("Home").requestFocus() }
		compose.waitForIdle()
		compose.saveShot("tv-home-rail-focus")
		runCatching { compose.onNodeWithText("BLUE-LOCK").requestFocus() }
		compose.waitForIdle()
		compose.saveShot("tv-home-console-focus")
	}

	@Test fun sessionReport()
	{
		val stats = com.hdrdualcontroller.app.stream.SessionReportStats.fromCsv(
			"BLUE-LOCK", 1_735_430_400_000L, 754_000L,
			listOf(List(com.hdrdualcontroller.app.stream.PerformanceCsv.header.split(',').size) { "" }.toMutableList().also {
				it[0] = "1200"; it[1] = "18000"; it[2] = "0.1"; it[3] = "4.2"; it[4] = "59.6"; it[6] = "4.7"; it[7] = "8.1"; it[9] = "72"; it[15] = "2"; it[18] = "24"; it[23] = "220"
			}.joinToString(",")),
			1454, 1454)
		compose.setContent {
			DualPlayTheme {
				com.hdrdualcontroller.app.ui.stream.SessionReportScreen(stats, {}, {}, {})
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-session-report")
	}

	@Test fun xrAndFnSettings()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(Color(0xFF090A14)).padding(24.dp)) {
					androidx.compose.material3.Text("XR glasses", style = MaterialTheme.typography.headlineSmall, color = Color.White)
					androidx.compose.material3.Text("Auto-enable XR on an external display", color = Color.White)
					androidx.compose.material3.Text("Virtual screen size 80%", color = Color.White)
					androidx.compose.material3.Text("Safe-area margin 24 dp", color = Color.White)
					androidx.compose.material3.Text("Ultrawide letterbox", color = Color.White)
					androidx.compose.material3.Text("Head tracking / 3DoF is not available without a glasses vendor SDK.", color = Color.White)
					androidx.compose.material3.Text("Fn + Options: OVERLAY", color = Color.White)
					androidx.compose.material3.Text("Fn + Share: SESSION_REPORT", color = Color.White)
					androidx.compose.material3.Text("Fn shortcuts work only while Fn is held.", color = Color.White)
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-xr-fn-settings")
	}

	@Test fun settingsRegroup()
	{
		compose.setContent {
			DualPlayTheme {
				Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
					Column(Modifier.padding(16.dp)) {
						androidx.compose.material3.Text("Settings", style = MaterialTheme.typography.titleLarge)
						androidx.compose.material3.FilterChip(selected = false, onClick = {},
							label = { androidx.compose.material3.Text("Session Logs") },
							modifier = Modifier.padding(top = 8.dp).dpadTarget())
						com.hdrdualcontroller.app.ui.settings.SettingsCategory.values()
							.filter { it != com.hdrdualcontroller.app.ui.settings.SettingsCategory.ACCOUNT }
							.forEach { item ->
								androidx.compose.material3.FilterChip(
									selected = item == com.hdrdualcontroller.app.ui.settings.SettingsCategory.STREAMING,
									onClick = {},
									label = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(item.title)) },
									modifier = Modifier.padding(top = 8.dp).dpadTarget())
							}
					}
					Column(Modifier.padding(24.dp)) {
						androidx.compose.material3.Text("Streaming", style = MaterialTheme.typography.headlineSmall)
						androidx.compose.material3.Text("Fast connect, latency, overlay, and session options")
						androidx.compose.material3.Text("Beta 49 Preview · regrouped categories")
					}
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-settings")
	}

	@Test fun sessionLogs()
	{
		seedLogs()
		compose.setContent { DualPlayTheme { LogsScreen(onBack = {}) } }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("chiaki_session_2026-12-28_21-15-02-000.log").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
		val qr = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_qr_download)).fetchSemanticsNode().boundsInRoot
		val save = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_save_to_downloads)).fetchSemanticsNode().boundsInRoot
		val send = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_send_report)).fetchSemanticsNode().boundsInRoot
		val copy = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_copy_report)).fetchSemanticsNode().boundsInRoot
		// TV: all four actions occupy one row in the requested order.
		org.junit.Assert.assertTrue(qr.left < save.left && save.left < send.left && send.left < copy.left)
		org.junit.Assert.assertTrue(maxOf(qr.top, save.top, send.top, copy.top) < minOf(qr.bottom, save.bottom, send.bottom, copy.bottom))
		compose.saveShot("tv-session-logs")
	}

    @Test fun universalLogSyncControllerConfirmAvailableWithoutSessionLogs() {
        val context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "session_logs").listFiles()?.forEach { it.delete() }
        val prefs = context.getSharedPreferences(com.hdrdualcontroller.app.sync.UniversalSyncEngine.PREFS, 0)
        prefs.edit().clear().commit()
        compose.setContent { DualPlayTheme { LogsScreen(onBack = {}) } }
        compose.waitForIdle()
        val sendAll = compose.onNodeWithText(context.getString(R.string.first_sin_sync_send_all))
        sendAll.requestFocus()
        compose.waitForIdle()
        sendAll.assertIsFocused()
        sendNativeDpadCenter()
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("No paired device. Pair both devices in Universal Sync first.").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun receivingReportsDoesNotEvictLocalSessionHistory() {
        seedLogs()
        val context = RuntimeEnvironment.getApplication()
        val manager = com.hdrdualcontroller.app.common.LogManager(context)
        val local = manager.files.filterNot { it.isSynced }.map { it.file }
        repeat(7) { index ->
            File(manager.baseDir, "chiaki_session_synced_bundle_test$index.log").writeText("received $index")
        }
        manager.createNewFile()
        local.forEach { org.junit.Assert.assertTrue(it.exists()) }
        org.junit.Assert.assertEquals(7, manager.files.count { it.isSynced })
    }

    @Test fun universalSyncPairedLoopbackDeliversCompleteBundleOnlyAfterOptIn() {
        seedLogs()
        val context = RuntimeEnvironment.getApplication()
        val manager = com.hdrdualcontroller.app.common.LogManager(context)
        val prefs = context.getSharedPreferences(com.hdrdualcontroller.app.sync.UniversalSyncEngine.PREFS, 0)
        prefs.edit().putString("paired_name", "Loopback test")
            .putString("paired_host", "127.0.0.1").putString("paired_secret", "test-only-pairing-key")
            .putInt("paired_port", com.hdrdualcontroller.app.sync.UniversalSyncProtocol.PORT).commit()
        val psn = File(context.filesDir, com.hdrdualcontroller.app.psn.PsnDiag.FILE_NAME)
        val crash = File(com.hdrdualcontroller.app.common.CrashLogger.dir(context), "crash-history.txt")
        val receiver = com.hdrdualcontroller.app.sync.UniversalSyncEngine(context)
        val sender = com.hdrdualcontroller.app.sync.UniversalSyncEngine(context)
        try {
            psn.writeText("Loopback PSN diagnostic\nNPSSO: secretForTest")
            crash.writeText("Loopback crash diagnostic")
            receiver.start()
            org.junit.Assert.assertTrue(receiver.state.value.advertising)
            org.junit.Assert.assertFalse(sender.sendLatestSessionLog())
            org.junit.Assert.assertTrue(manager.files.none { it.isSynced })
            receiver.receiveSessionLogs = true
            org.junit.Assert.assertTrue(sender.state.value.lastError ?: "Complete transfer failed", sender.sendLatestSessionLog())
            val received = manager.files.single { it.isSyncedBundle }.file.readText()
            org.junit.Assert.assertTrue(received.contains("DEMO session log for BLUE-LOCK"))
            org.junit.Assert.assertTrue(received.contains("DEMO earlier session"))
            org.junit.Assert.assertTrue(received.contains("Loopback PSN diagnostic"))
            org.junit.Assert.assertTrue(received.contains("Loopback crash diagnostic"))
            org.junit.Assert.assertTrue(received.contains("controller-diagnostics.txt"))
            org.junit.Assert.assertFalse(received.contains("secretForTest"))
            org.junit.Assert.assertTrue(sender.state.value.logTransferStatus.orEmpty().contains("verified receipt"))
        } finally {
            receiver.stop()
            psn.delete()
            crash.delete()
            manager.files.filter { it.isSynced }.forEach { it.file.delete() }
            prefs.edit().clear().commit()
        }
    }

    @Test fun universalSyncCanBundleSupplementalDiagnosticsWithoutAStream() {
        val context = RuntimeEnvironment.getApplication()
        val manager = com.hdrdualcontroller.app.common.LogManager(context)
        manager.baseDir.listFiles()?.forEach { it.delete() }
        val psn = File(context.filesDir, com.hdrdualcontroller.app.psn.PsnDiag.FILE_NAME)
        try {
            psn.writeText("PSN-only diagnostic marker")
            val bundle = com.hdrdualcontroller.app.ui.settings.SessionReport.syncBundle(context)
            org.junit.Assert.assertTrue(bundle.contains("PSN-only diagnostic marker"))
            org.junit.Assert.assertTrue(bundle.contains("controller-diagnostics.txt"))
        } finally { psn.delete() }
    }

	@Test fun dualSenseLiveViews()
	{
		val live = mutableStateOf(LiveSnapshot.EMPTY)
		compose.setContent {
			DualPlayTheme {
				DualSenseLivePad(
					layout = ControllerLayout.PLAYSTATION,
					profile = ControllerProfile.parse(""),
					live = live,
					edge = true,
					onChange = { _, _ -> },
					productId = 0x0df2,
					controllerName = "DualSense Edge DEMO")
			}
		}
		compose.waitForIdle()
		runCatching { compose.onNodeWithText("Front").performClick() }
		compose.waitForIdle()
		compose.saveShot("tv-dualsense-front")
		runCatching { compose.onNodeWithText("Shoulders").performClick() }
		compose.waitForIdle()
		compose.saveShot("tv-dualsense-shoulders")
		runCatching { compose.onNodeWithText("Rear").performClick() }
		compose.waitForIdle()
		compose.saveShot("tv-dualsense-rear")
	}

	@Test
	@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
	fun compactAndDetailedStatusKeepMetricsAtTopRight()
	{
		val size = mutableStateOf(0)
		val compact = listOf("Bitrate: 25 Mbps", "RTT: 3 ms", "Loss: 0%", "FPS: 60")
		val all = compact + listOf("Requested: 30 Mbps", "Decode: 3.9 ms", "Audio: 22 ms",
			"FEC recovered: 20", "FEC failed: 0", "Thermal: normal", "Display: 60 Hz", "Frames lost: 0")
		compose.setContent {
			DualPlayTheme {
				StreamOverlay(
					consoleName = "Preview",
					state = StreamStateConnected,
					panelOpen = false,
					onPanelOpenChange = {},
					options = demoOptions(),
					onReconnect = {}, onQuit = {}, onSubmitPin = {},
					controllerStatus = DualSenseCardMonitor.State(connected = false),
					status = StreamStatusInfo(visible = true, lines = all, compactLines = compact,
						size = size.value, corner = OverlayLayoutPolicy.TOP_END,
						onToggle = {}, onCycleSize = {}, onMoveCorner = {}))
			}
		}
		compose.waitForIdle()
		for(line in compact) compose.onNodeWithText(line, useUnmergedTree = true).assertExists()
		val hint = compose.activity.getString(com.hdrdualcontroller.app.R.string.first_sin_status_scroll_hint)
		val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
		val compactPanel = compose.onNodeWithContentDescription(hint, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
		org.junit.Assert.assertTrue(compactPanel.left >= root.left + root.width / 2f)
		compose.runOnIdle { size.value = 1 }
		compose.waitForIdle()
		for(line in all) compose.onNodeWithText(line, useUnmergedTree = true).assertExists()
		compose.onNodeWithText("Pad submissions:", substring = true, useUnmergedTree = true).assertExists()
		compose.onNodeWithText("Pad dispatch to JNI:", substring = true, useUnmergedTree = true).assertExists()
		val detailPanel = compose.onNodeWithContentDescription(hint, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
		org.junit.Assert.assertTrue(detailPanel.width <= root.width * 0.65f)
		org.junit.Assert.assertTrue(detailPanel.right > root.left + root.width * 0.90f)
	}

    @Test fun universalSyncCollectsLocalSessionsAndSupplementalDiagnostics() {
        val context = RuntimeEnvironment.getApplication()
        val manager = com.hdrdualcontroller.app.common.LogManager(context)
        seedLogs()
        val local = manager.files.filterNot { it.filename.contains("_synced_") }
        val columns = com.hdrdualcontroller.app.stream.PerformanceCsv.header.split(',').size
        val row = "1000,15000" + ",".repeat(columns - 2)
        local.first().file.appendText("\n[I] PerfCSV: " + row + "\n")
        val psn = File(context.filesDir, com.hdrdualcontroller.app.psn.PsnDiag.FILE_NAME)
        val crash = File(com.hdrdualcontroller.app.common.CrashLogger.dir(context), "crash-history.txt")
        val synced = File(manager.baseDir, "chiaki_session_synced_test.log")
        try {
            psn.writeText("PSN diagnostic marker\nNPSSO: privateTestToken")
            crash.writeText("Crash history marker")
            synced.writeText("Remote peer marker must not be echoed")
            val bundle = com.hdrdualcontroller.app.ui.settings.SessionReport.syncBundle(context)
            org.junit.Assert.assertTrue(com.hdrdualcontroller.app.sync.SessionLogSync.isBundle(bundle))
            local.forEach { org.junit.Assert.assertTrue(bundle.contains("redacted_" + it.filename)) }
            org.junit.Assert.assertTrue(bundle.contains("performance_" + local.first().filename.removeSuffix(".log") + ".csv"))
            org.junit.Assert.assertTrue(bundle.contains(row))
            org.junit.Assert.assertTrue(bundle.contains("PSN diagnostic marker"))
            org.junit.Assert.assertTrue(bundle.contains("Crash history marker"))
            org.junit.Assert.assertTrue(bundle.contains("controller-diagnostics.txt"))
            org.junit.Assert.assertFalse(bundle.contains("privateTestToken"))
            org.junit.Assert.assertFalse(bundle.contains("Remote peer marker"))
            val received = File(manager.baseDir, "chiaki_session_synced_bundle_test.log").apply { writeText(bundle) }
            try {
                val file = com.hdrdualcontroller.app.common.LogFile.fromFile(manager, received)!!
                val report = com.hdrdualcontroller.app.ui.settings.SessionReport.build(context, listOf(file))
                org.junit.Assert.assertEquals(1, report.size)
                org.junit.Assert.assertTrue(report.single().readText().contains(row))
            } finally { received.delete() }
        } finally { synced.delete(); psn.delete(); crash.delete() }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun classicMiniRestoredForRev9UpgradeAndStyleRemainsSelectable() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        val old = prefs.getBoolean("status_overlay_categorized", false)
        val hadNew = prefs.contains("status_overlay_categorized_rev10")
        val new = prefs.getBoolean("status_overlay_categorized_rev10", false)
        prefs.edit().putBoolean("status_overlay_categorized", true).remove("status_overlay_categorized_rev10").commit()
        try {
            val panel = mutableStateOf(false)
            val corner = mutableStateOf(OverlayLayoutPolicy.TOP_END)
            val lines = listOf("FPS 59.4", "Received 10.29 Mbps", "RTT 2.7 ms", "Loss 0.0%", "Battery 60%", "Network Wi-Fi")
            val bar = "1080p (HEVC+HDR) | RTT 2.7 ms | BT 10.29 Mbps | Loss 0.0% | DT 3.69 ms | 59.4 FPS | Battery 60% | Wi-Fi"
            val expected = com.hdrdualcontroller.app.stream.MiniOverlayFormat.compactBar(bar)
            compose.setContent {
                DualPlayTheme {
                    StreamOverlay(consoleName = "Preview", state = StreamStateConnected,
                        panelOpen = panel.value, onPanelOpenChange = { panel.value = it }, options = demoOptions(),
                        onReconnect = {}, onQuit = {}, onSubmitPin = {},
                        status = StreamStatusInfo(visible = true, lines = lines, compactLines = lines, miniLines = lines,
                            miniBar = bar, mini = true, size = 0, corner = corner.value, onToggle = {},
                            onCycleSize = {}, onMoveCorner = { corner.value = OverlayLayoutPolicy.nextCorner(corner.value) }))
                }
            }
            val mini = compose.onNodeWithText(expected, useUnmergedTree = true)
            mini.assertExists()
            val bounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(mini.fetchSemanticsNode().boundsInRoot.top < bounds.center.y)
            compose.runOnIdle { corner.value = OverlayLayoutPolicy.BOTTOM_START }
            org.junit.Assert.assertTrue(mini.fetchSemanticsNode().boundsInRoot.bottom > bounds.center.y)
            compose.runOnIdle { corner.value = OverlayLayoutPolicy.TOP_END; panel.value = true }
            fun click(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()
            click(R.string.action_more)
            click(R.string.stream_mini_categorized)
            compose.onNodeWithText("Video", useUnmergedTree = true).assertExists()
            mini.assertDoesNotExist()
            org.junit.Assert.assertTrue(com.hdrdualcontroller.app.common.Preferences(context).statusOverlayCategorized)
            click(R.string.stream_mini_top_bar)
            mini.assertExists()
            org.junit.Assert.assertFalse(com.hdrdualcontroller.app.common.Preferences(context).statusOverlayCategorized)
        } finally {
            prefs.edit().putBoolean("status_overlay_categorized", old).apply {
                if(hadNew) putBoolean("status_overlay_categorized_rev10", new) else remove("status_overlay_categorized_rev10")
            }.commit()
        }
    }

	@Test fun inStreamQuickSettings()
	{
        var ps = 0
        var ended = 0
		compose.setContent {
			DualPlayTheme {
				StreamOverlay(
					consoleName = "BLUE-LOCK",
					state = StreamStateConnected,
					panelOpen = true,
					onPanelOpenChange = {},
					options = demoOptions(StreamQuickActions(true, "CODEC_H265", 15000, true, true,
                        onPs = { ps++ }, onHaptics = {}, onLatency = {}, onSleep = {})),
					onReconnect = {},
					onQuit = { ended++ },
					onSubmitPin = {},
					mapping = StreamMappingInfo(false, {}, {}, {}, {}, { LiveSnapshot.EMPTY }, { _, _, _ -> }),
					controllerStatus = DualSenseCardMonitor.State(connected = false))
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-stream-quick-settings")
        fun clickLabel(id: Int) = compose.onNodeWithText(compose.activity.getString(id)).performScrollTo().performClick()
        // The compact root no longer shows these actions. They remain functional under More.
        listOf(R.string.ps_button_ps, R.string.stream_color_mode, R.string.stream_bitrate_latency, R.string.stream_disconnect).forEach { id ->
            compose.onNodeWithText(compose.activity.getString(id)).assertDoesNotExist()
        }
        compose.onNodeWithText("Resume").assertExists()
        clickLabel(R.string.action_more)
        clickLabel(R.string.ps_button_ps)
        compose.runOnIdle { org.junit.Assert.assertEquals(1, ps) }

        clickLabel(R.string.stream_color_mode)
        compose.onNodeWithText("Current stream: CODEC_H265").assertExists()
        compose.onNodeWithText("HDR10 · HEVC").assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.action_back)).performClick()

        clickLabel(R.string.stream_bitrate_latency)
        compose.onNodeWithText("Current launch request: 15.0 Mbps").assertExists()
        compose.onNodeWithText("Latency profile", substring = true).assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.action_back)).performClick()

        clickLabel(R.string.stream_disconnect)
        compose.runOnIdle { org.junit.Assert.assertEquals(0, ended) }
        clickLabel(R.string.action_cancel)
        compose.runOnIdle { org.junit.Assert.assertEquals(0, ended) }
        clickLabel(R.string.stream_disconnect)
        clickLabel(R.string.stream_confirm_disconnect)
        compose.runOnIdle { org.junit.Assert.assertEquals(1, ended) }
	}

    @Test fun adaptiveBitrateShowsAutomaticResolutionFloor() {
        // Seed the isolated Robolectric preference store before constructing Preferences.
        // Changing the resolution via a live Preferences instance calls the JNI-backed
        // bitrate flow. The dialog receives its normal recommended bitrate explicitly.
        val context = compose.activity
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(context.getString(R.string.preferences_resolution_key), "1080p")
            .putInt("adaptive_away_resolution_floor", 540)
            .putBoolean("bitrate_adaptive", false)
            .apply()
        val prefs = com.hdrdualcontroller.app.common.Preferences(context)
        compose.setContent {
            DualPlayTheme {
                com.hdrdualcontroller.app.ui.settings.BitrateDialog(null, 10000, {}, {})
            }
        }
        compose.onNodeWithText("Adaptive").performScrollTo().performClick()
        compose.onNodeWithText("Away adaptive resolution").assertExists()
        compose.onNodeWithText("1080p → 720p → 540p", substring = true).assertExists()
        compose.onNodeWithText("360p").performScrollTo().performClick()
        compose.onNodeWithText("1080p → 720p → 540p → 360p", substring = true).assertExists()
        org.junit.Assert.assertEquals(540, prefs.adaptiveAwayResolutionFloor)
    }

	@Test fun controllerDiagnostics()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(Color(0xFF090A14)).padding(24.dp)) {
					DualSenseDiagnosticsContent(DualSenseCardMonitor.State(connected = false))
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-controller-diagnostics")
	}

	@Test fun consoleDetailTv()
	{
		seedBalancedMode()
		compose.setContent {
			DualPlayTheme {
				com.hdrdualcontroller.app.ui.main.ConsoleDetailScreen(
					model = demoConsoleDetail(),
					onBack = {}, onPlayLocal = {}, onPlayAway = {}, onPlayGame = {})
			}
		}
		compose.waitForIdle()
		runCatching { compose.onNodeWithText("Competitive").requestFocus() }
		compose.waitForIdle()
		compose.saveShot("tv-console-detail")
	}

	@Test fun connectionSettingsTv()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())) {
					androidx.compose.material3.Text("DEMO connection settings · mock data, no PlayStation connected", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
					com.hdrdualcontroller.app.ui.settings.ConnectionSettingsPane(emptyList(), ps5 = true, demo = true)
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("tv-connection-settings")
	}
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BetaPreviewScreenshotPhoneTest
{
	@get:Rule val compose = createAndroidComposeRule<PreviewHostActivity>()

	@Test fun homePortrait()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
					androidx.compose.material3.Text(
						"DEMO consoles · mock data, no PlayStation connected",
						color = MaterialTheme.colorScheme.primary)
					ConsoleCarousel(demoConsoles(), "lan:bluelock", {}, {}, television = false)
					ConsoleConnectBar(demoConsoles().first(), {}, {})
					ConsoleActionRow({}, {}, {}, {})
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-home")
	}

	@Test fun sessionReportPortrait()
	{
		val stats = com.hdrdualcontroller.app.stream.SessionReportStats(
			consoleName = "BLUE-LOCK", startedAtMs = 1_735_430_400_000L, durationMs = 754_000L,
			avgFps = 59.6, low1PctFps = 54.0, low01PctFps = 48.0, stutters = 2, framesSkipped = 1,
			latencyAvgMs = 4.2, latencyP99Ms = 10.8, latencyWorstMs = 33.0, pingMs = 3.1,
			bitrateKbps = 18000.0, lossAvgPct = 0.1, lossPeakPct = 0.4, decodeAvgMs = 4.7, decodeP95Ms = 8.1,
			audioDelayMs = 24.0, controllerActiveHz = 220.0, mtuIn = 1454, mtuOut = 1454,
			stutterTimesMs = listOf(1200L))
		compose.setContent {
			DualPlayTheme {
				com.hdrdualcontroller.app.ui.stream.SessionReportScreen(stats, {}, {}, {})
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-session-report")
	}

	@Test fun xrAndFnSettingsPortrait()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(Color(0xFF090A14)).padding(16.dp)) {
					androidx.compose.material3.Text("XR glasses", style = MaterialTheme.typography.headlineSmall, color = Color.White)
					androidx.compose.material3.Text("Auto-enable XR on an external display", color = Color.White)
					androidx.compose.material3.Text("Virtual screen size 80%", color = Color.White)
					androidx.compose.material3.Text("Position X 0 / Y 0", color = Color.White)
					androidx.compose.material3.Text("Fn + Options: OVERLAY", color = Color.White)
					androidx.compose.material3.Text("Fn shortcuts work only while Fn is held.", color = Color.White)
					androidx.compose.material3.Text("Head tracking / 3DoF is not available without a glasses vendor SDK.", color = Color.White)
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-xr-fn-settings")
	}

	@Test fun settingsPortrait()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
					androidx.compose.material3.Text("Settings", style = MaterialTheme.typography.headlineSmall)
					val tiles = listOf("Session Logs") + com.hdrdualcontroller.app.ui.settings.SettingsCategory.values()
						.filter { it != com.hdrdualcontroller.app.ui.settings.SettingsCategory.ACCOUNT }
						.map { androidx.compose.ui.res.stringResource(it.title) }
					tiles.chunked(2).forEach { row ->
						Row(Modifier.padding(top = 12.dp)) {
							row.forEach { label ->
								androidx.compose.material3.Card(Modifier.weight(1f).padding(6.dp).heightIn(min = 88.dp)) {
									androidx.compose.material3.Text(label, Modifier.padding(16.dp))
								}
							}
						}
					}
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-settings")
	}

	@Test fun sessionLogsPortrait()
	{
		seedLogs()
		compose.setContent { DualPlayTheme { LogsScreen(onBack = {}) } }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("chiaki_session_2026-12-28_21-15-02-000.log").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
		val qr = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_qr_download)).fetchSemanticsNode().boundsInRoot
		val save = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_save_to_downloads)).fetchSemanticsNode().boundsInRoot
		val send = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_send_report)).fetchSemanticsNode().boundsInRoot
		val copy = compose.onNodeWithText(compose.activity.getString(R.string.first_sin_copy_report)).fetchSemanticsNode().boundsInRoot
		// Phone: wrap into two rows, preserving the TV reading order.
		org.junit.Assert.assertTrue(qr.left < save.left && send.left < copy.left)
		org.junit.Assert.assertTrue(maxOf(qr.bottom, save.bottom) < minOf(send.top, copy.top))
		compose.saveShot("phone-session-logs")
	}

	@Test fun dualSenseLivePortrait()
	{
		val live = mutableStateOf(LiveSnapshot(pressed = setOf(MapSource.L2)))
		compose.setContent {
			DualPlayTheme {
				DualSenseLivePad(
					layout = ControllerLayout.PLAYSTATION,
					profile = ControllerProfile.parse(""),
					live = live,
					edge = true,
					onChange = { _, _ -> },
					productId = 0x0df2,
					controllerName = "DualSense Edge DEMO")
			}
		}
		compose.waitForIdle()
		runCatching { compose.onNodeWithText("Front").performClick() }
		compose.waitForIdle()
		compose.saveShot("phone-dualsense-front")
		runCatching { compose.onNodeWithText("Shoulders").performClick() }
		compose.waitForIdle()
		compose.saveShot("phone-dualsense-shoulders")
		runCatching { compose.onNodeWithText("Rear").performClick() }
		compose.waitForIdle()
		compose.saveShot("phone-dualsense-rear")
	}

	@Test fun consoleDetailPortrait()
	{
		seedBalancedMode()
		compose.setContent {
			DualPlayTheme {
				com.hdrdualcontroller.app.ui.main.ConsoleDetailScreen(
					model = demoConsoleDetail(),
					onBack = {}, onPlayLocal = {}, onPlayAway = {}, onPlayGame = {})
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-console-detail")
		compose.onNodeWithText("Play local").performScrollTo()
		compose.waitForIdle()
		compose.saveShot("phone-console-detail-games")
	}

	@Test fun connectionSettingsPortrait()
	{
		compose.setContent {
			DualPlayTheme {
				Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())) {
					androidx.compose.material3.Text("DEMO connection settings · mock data, no PlayStation connected", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
					com.hdrdualcontroller.app.ui.settings.ConnectionSettingsPane(emptyList(), ps5 = true, demo = true)
				}
			}
		}
		compose.waitForIdle()
		compose.saveShot("phone-connection-settings")
		compose.onNodeWithText("Local Auto ceiling").assertDoesNotExist()
		compose.onNodeWithText(compose.activity.getString(R.string.preferences_bitrate_mode)).performScrollTo()
		compose.waitForIdle()
		compose.onNodeWithText("Try home first").performScrollTo()
		compose.waitForIdle()
		compose.saveShot("phone-connection-settings-advanced")
	}

	@Test fun expertBitrateSettingsPortrait()
	{
		val prefs = com.hdrdualcontroller.app.common.Preferences(RuntimeEnvironment.getApplication())
		val previous = prefs.expertBitrateControls
		prefs.expertBitrateControls = true
		try {
			compose.setContent {
				DualPlayTheme {
					Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
						com.hdrdualcontroller.app.ui.settings.ExpertBitrateSettings()
					}
				}
			}
			compose.onNodeWithText("Expert Auto bitrate overrides").performScrollTo()
			compose.onNodeWithText("Hold bitrate").performScrollTo()
			compose.waitForIdle()
			compose.saveShot("phone-expert-bitrate-settings")
		} finally {
			prefs.expertBitrateControls = previous
		}
	}
}

private fun seedBalancedMode()
{
	val context = RuntimeEnvironment.getApplication()
	androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit()
		.putString(context.getString(com.hdrdualcontroller.app.R.string.preferences_resolution_key), "1080p")
		.putString(context.getString(com.hdrdualcontroller.app.R.string.preferences_fps_key), "60")
		.putBoolean(context.getString(com.hdrdualcontroller.app.R.string.preferences_low_latency_key), true)
		.putBoolean("bitrate_quality_priority", false)
		.apply()
	context.getSharedPreferences("streamTools", 0).edit().putInt("pacing", 0).apply()
	context.getSharedPreferences("fsr1", 0).edit().putBoolean("enabled", false).putInt("sharp", 20).apply()
	context.getSharedPreferences("first_sin_audio", android.content.Context.MODE_PRIVATE).edit().putInt("buffer_ms", 20).apply()
}

private fun demoConsoleDetail(): com.hdrdualcontroller.app.ui.main.ConsoleDetailModel
{
	val context = RuntimeEnvironment.getApplication()
	val snapshot = com.hdrdualcontroller.app.stream.StreamModePresets.read(context)
	val prefs = com.hdrdualcontroller.app.common.Preferences(context)
	val bitrate = prefs.bitrate?.let { "$it kbps" } ?: "Auto"
	return com.hdrdualcontroller.app.ui.main.ConsoleDetailModel(
	name = "BLUE-LOCK",
	online = true,
	model = "PS4",
	lanIp = "192.168.4.22",
	modeLine = com.hdrdualcontroller.app.stream.StreamModePresets.modeLine(snapshot, bitrate, prefs.codec.value),
	controllerName = "DualSense",
	controllerLink = "Bluetooth",
	controllerHz = "active Hz not measured yet",
	networkLine = "Wi-Fi 5 GHz -43 dBm",
	networkHint = "Ethernet is steadier",
	displayLine = "60 Hz · HDR off",
	games = listOf(com.hdrdualcontroller.app.ui.main.RecentGame("DEMO title, no artwork", "", false, "")),
	demo = true)
}

private fun demoConsoles() = listOf(
	HomeCarouselItem("lan:bluelock", "BLUE-LOCK", ps5 = false, localAvailable = true, awayAvailable = false,
		accent = Color(0xFF5CFFFF), status = "Ready · DEMO"),
	HomeCarouselItem("lan:catden", "Cat-Den", ps5 = true, localAvailable = true, awayAvailable = true,
		accent = Color(0xFFFFC857), status = "Standby · DEMO")
)

private fun demoOptions(quick: StreamQuickActions? = null) = StreamOptions(
	onScreenControls = true, touchpadOnly = false, microphone = false,
	displayMode = TransformMode.FIT, controlsOpacityPercent = 100,
	onOnScreenControls = {}, onTouchpadOnly = {}, onMicrophone = {},
	onDisplayMode = {}, onControlsOpacity = {}, quick = quick)

private fun seedLogs()
{
	val context = RuntimeEnvironment.getApplication()
	val dir = File(context.filesDir, "session_logs").also { it.mkdirs() }
	dir.listFiles()?.forEach { it.delete() }
	File(dir, "chiaki_session_2026-12-28_21-15-02-000.log").writeText(
		"DEMO session log for BLUE-LOCK\nperformance csv placeholder\n")
	File(dir, "chiaki_session_2026-12-27_18-02-44-000.log").writeText(
		"DEMO earlier session\n")
}

private fun AndroidComposeTestRule<ActivityScenarioRule<PreviewHostActivity>, PreviewHostActivity>.saveShot(name: String)
{
	val prefix = System.getenv("PREVIEW_PREFIX") ?: "beta48-preview"
	val outDir = File(System.getenv("PREVIEW_OUT") ?: "/opt/cursor/artifacts").also { it.mkdirs() }
	waitForIdle()
	val view = activity.window.decorView
	val width = view.width.coerceAtLeast(1)
	val height = view.height.coerceAtLeast(1)
	val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
	view.draw(android.graphics.Canvas(image))
	File(outDir, "$prefix-$name.png").outputStream().use { out ->
		image.compress(Bitmap.CompressFormat.PNG, 100, out)
	}
}


