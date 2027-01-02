package com.hdrdualcontroller.app.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.FileProvider
import com.hdrdualcontroller.app.main.MainActivity
import java.io.File

/** One paired-device listener, with a user-visible opt-in and Stop action. */
class SyncReceiveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        com.hdrdualcontroller.app.common.CrashLogger.guardBackground("Sync foreground receiver", { task, error ->
            com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(this, task, error)
            stopSelf()
        }) { startReceiver(intent) } ?: START_NOT_STICKY

    private fun startReceiver(intent: Intent?): Int {
        if(intent?.action == STOP || !enabled(this)) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Universal Sync receiver", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2, Intent(this, SyncReceiveService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("First Sin: ready to receive logs").setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
        if(Build.VERSION.SDK_INT >= 29) startForeground(1240, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1240, notification)
        Thread({ com.hdrdualcontroller.app.common.CrashLogger.guardBackground("Sync receiver worker", { task, error -> com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(this, task, error); stopSelf() }) { if(enabled(this)) UniversalSyncEngine.get(this).setBackgroundReceive(true) } }, "FirstSinSyncReceiver").start()
        return START_STICKY
    }
    override fun onDestroy() {
        runCatching { UniversalSyncEngine.get(this).setBackgroundReceive(false) }.onFailure { com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(this, "Sync stop", it) }
        super.onDestroy()
    }
    companion object {
        const val ENABLED = "receive_session_logs_background"
        private const val CHANNEL = "firstsin_sync_receive"
        private const val STOP = "firstsin.sync.STOP"
        private fun prefs(context: Context) = context.getSharedPreferences(UniversalSyncEngine.PREFS, Context.MODE_PRIVATE)
        fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, false)
        fun setEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(ENABLED, enabled).apply()
            if(enabled) startIfEnabled(context)
            else {
                UniversalSyncEngine.get(context).setBackgroundReceive(false)
                context.stopService(Intent(context, SyncReceiveService::class.java))
            }
        }
        fun startIfEnabled(context: Context) {
            UniversalSyncEngine.get(context).resumeOutbox()
            if(enabled(context)) runCatching { context.startForegroundService(Intent(context, SyncReceiveService::class.java)) }.onFailure { com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "Sync start", it) }
        }
        fun notifyReceived(context: Context, peer: String?, file: File) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Universal Sync receiver", NotificationManager.IMPORTANCE_LOW))
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val open = PendingIntent.getActivity(context, file.name.hashCode(), Intent.createChooser(share, "Share received logs").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                nm.notify(file.name.hashCode(), Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Logs received from " + (peer ?: "paired device")).setContentText("Tap to share the saved bundle")
                    .setAutoCancel(true).setContentIntent(open).build())
            }
        }
    }
}

class SyncReceiveBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action == Intent.ACTION_BOOT_COMPLETED) runCatching { SyncReceiveService.startIfEnabled(context) }.onFailure { com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "Sync boot", it) }
    }
}
