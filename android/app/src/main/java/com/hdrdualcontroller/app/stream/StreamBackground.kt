// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hdrdualcontroller.app.R

/**
 * NIXANI v34: what keeps a stream alive while the app is minimized. The session itself lives in the stream screen's view model; this
 * foreground service (type mediaPlayback) only keeps the process at foreground priority, holds a partial wake lock so the CPU keeps
 * decoding audio and answering the console while the screen is off, and shows the ongoing "Streaming from PS5" notification with
 * an End session action. The End action reaches the stream screen through [endHandler].
 */
object StreamBackground
{
	internal val pipHomeInput = com.hdrdualcontroller.app.session.PipHomeInputGate()

	const val ACTION_END = "com.hdrdualcontroller.app.action.END_SESSION"
	const val EXTRA_NAME = "console_label"
	const val CHANNEL_ID = "stream_background"
	const val NOTIFICATION_ID = 4711

	/** Set by the stream screen: ends the session cleanly (called on any thread). */
	@Volatile var endHandler: ((String) -> Unit)? = null
	/** Set by the stream screen: writes a line (without the "Background: " prefix) to logcat and the session log. */
	@Volatile var logSink: ((String) -> Unit)? = null

	fun log(text: String)
	{
		val sink = logSink
		if(sink == null)
			Log.i("DualPlay", "Background: " + text)
		else
			runCatching { sink(text) }
	}

	/** Starts (or refreshes) the service. Must be called while the app is visible; returns false if Android refused. */
	fun start(context: Context, label: String): Boolean = try
	{
		ContextCompat.startForegroundService(context, Intent(context, StreamBackgroundService::class.java).putExtra(EXTRA_NAME, label))
		true
	}
	catch(e: Throwable)
	{
		log("foreground service could not be started: " + e.javaClass.simpleName + ": " + e.message)
		false
	}

	fun stop(context: Context)
	{
		runCatching { context.stopService(Intent(context, StreamBackgroundService::class.java)) }
	}
}

class StreamBackgroundService: Service()
{
	private var wakeLock: PowerManager.WakeLock? = null

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		if(intent?.action == StreamBackground.ACTION_END)
		{
			StreamBackground.log("End session pressed in the notification")
			val handler = StreamBackground.endHandler
			if(handler != null)
				handler("notification End session")
			stopForegroundAndSelf()
			return START_NOT_STICKY
		}
		val label = intent?.getStringExtra(StreamBackground.EXTRA_NAME) ?: "PS5"
		val notification = buildNotification(label)
		try
		{
			if(Build.VERSION.SDK_INT >= 29)
				startForeground(StreamBackground.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
			else
				startForeground(StreamBackground.NOTIFICATION_ID, notification)
		}
		catch(e: Throwable)
		{
			StreamBackground.log("startForeground failed: " + e.javaClass.simpleName + ": " + e.message)
			stopSelf()
			return START_NOT_STICKY
		}
		acquireWakeLock()
		StreamBackground.log("foreground service started (media playback, notification shown unless notifications are blocked)")
		return START_NOT_STICKY
	}

	private fun stopForegroundAndSelf()
	{
		runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
		stopSelf()
	}

	private fun buildNotification(label: String): Notification
	{
		val manager = getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(StreamBackground.CHANNEL_ID, getString(R.string.bg_notification_channel), NotificationManager.IMPORTANCE_LOW))
		val open = PendingIntent.getActivity(this, 0,
			Intent(this, StreamActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		val end = PendingIntent.getService(this, 1,
			Intent(this, StreamBackgroundService::class.java).setAction(StreamBackground.ACTION_END),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		return NotificationCompat.Builder(this, StreamBackground.CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_stream_notification)
			.setContentTitle(getString(R.string.bg_notification_title, label))
			.setContentText(getString(R.string.bg_notification_text))
			.setContentIntent(open)
			.setOngoing(true)
			.setOnlyAlertOnce(true)
			.setShowWhen(false)
			.setCategory(NotificationCompat.CATEGORY_SERVICE)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
			.addAction(R.drawable.ic_stream_end, getString(R.string.bg_notification_end), end)
			.build()
	}

	@Suppress("WakelockTimeout")
	private fun acquireWakeLock()
	{
		if(wakeLock?.isHeld == true)
			return
		runCatching {
			val pm = getSystemService(POWER_SERVICE) as PowerManager
			wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nixani:stream-background").also { it.setReferenceCounted(false); it.acquire() }
		}
	}

	override fun onTaskRemoved(rootIntent: Intent?)
	{
		// the task was swiped away in Recents: that ends the session (the stream screen is finishing too)
		StreamBackground.log("task removed from Recents, ending the session")
		StreamBackground.endHandler?.invoke("swiped away in Recents")
		stopSelf()
	}

	override fun onDestroy()
	{
		runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
		wakeLock = null
		StreamBackground.log("foreground service stopped")
		super.onDestroy()
	}
}
