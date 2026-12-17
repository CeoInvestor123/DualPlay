package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper

/** Separate local preferences: don't export the user's document URI in stream logs or settings backups. */
object HomeMusicSettings {
    private fun prefs(context: Context) = context.getSharedPreferences("first_sin_home_music", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun uri(context: Context): Uri? = prefs(context).getString("uri", null)?.let(Uri::parse)
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled && uri(context) != null).apply()
    }
    fun select(context: Context, selected: Uri): Boolean {
        if(selected.scheme != "content") return false
        return runCatching {
            context.contentResolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val old = uri(context)
            if(old != null && old != selected) runCatching {
                context.contentResolver.releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            prefs(context).edit().putString("uri", selected.toString()).apply()
            true
        }.getOrDefault(false)
    }
    fun clear(context: Context) {
        uri(context)?.let { runCatching { context.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        prefs(context).edit().remove("uri").putBoolean("enabled", false).apply()
    }
}

/** Owned by the Home composition. No service, network audio or playback while streaming/backgrounded. */
class HomeMusicPlayer(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    fun start() {
        stop()
        if(!HomeMusicSettings.enabled(app)) return
        val uri = HomeMusicSettings.uri(app) ?: return
        val manager = audio ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change -> if(change < 0) stop() }, Handler(Looper.getMainLooper()))
            .build()
        if(runCatching { manager.requestAudioFocus(request) }.getOrNull() != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus = request
        runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(attributes)
            mp.setDataSource(app, uri)
            mp.isLooping = true
            mp.setVolume(0.35f, 0.35f)
            mp.setOnPreparedListener { ready ->
                if(player === ready) runCatching { ready.start() }.onFailure { stop() }
            }
            mp.setOnErrorListener { failed, _, _ -> if(player === failed) stop(); true }
            mp.prepareAsync()
        }.onFailure { stop() }
    }

    fun stop() {
        val old = player
        player = null
        old?.let { runCatching { it.release() } }
        val request = focus
        focus = null
        request?.let { runCatching { audio?.abandonAudioFocusRequest(it) } }
    }
}
