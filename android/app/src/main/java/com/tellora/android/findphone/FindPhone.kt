package com.tellora.android.findphone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.tellora.android.BridgeService
import com.tellora.android.MainActivity
import com.tellora.android.networking.BridgeClient
import org.json.JSONObject

/**
 * "Ring Phone" from the Mac: plays the alarm sound at full alarm volume
 * (alarms play even in silent/vibrate mode), vibrates, and shows a
 * notification with Stop. Stops after 60 s, on Stop, or when the app opens,
 * and restores the alarm volume.
 */
object FindPhone {

    private const val TAG = "Tellora"
    const val RING = "find_phone"
    const val STATE = "find_phone_state"
    const val ACTION_STOP = "com.tellora.android.STOP_RINGING"
    private const val CHANNEL_ID = "find_phone"
    private const val NOTIFICATION_ID = 42
    private const val MAX_RING_MS = 60_000L

    private var player: MediaPlayer? = null
    private var savedAlarmVolume: Int? = null
    private val main = Handler(Looper.getMainLooper())
    private val autoStop = Runnable { stop() }
    private lateinit var app: Context

    val isRinging get() = player != null

    fun init(context: Context) {
        app = context.applicationContext
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Find my phone", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun handle(payload: JSONObject) {
        main.post { if (payload.optBoolean("ring")) start() else stop() }
    }

    private fun start() {
        if (player != null) return
        Log.i(TAG, "Ringing to be found")
        val audio = app.getSystemService(AudioManager::class.java)
        savedAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(app, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't play the find-phone sound: $e")
            null
        }

        vibrator()?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)
        )
        showNotification()
        main.postDelayed(autoStop, MAX_RING_MS)
        report(true)
    }

    /** VibratorManager is Android 12+; Android 10 and 11 have only Vibrator. */
    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else app.getSystemService(Vibrator::class.java)

    /** Stops ringing (from the computer, the notification, opening the app, or the 60 s limit). */
    fun stop() {
        main.removeCallbacks(autoStop)
        val wasRinging = player != null
        player?.runCatching { stop(); release() }
        player = null
        if (!::app.isInitialized) return
        vibrator()?.cancel()
        savedAlarmVolume?.let { volume ->
            runCatching { app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, volume, 0) }
        }
        savedAlarmVolume = null
        app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        if (wasRinging) {
            Log.i(TAG, "Stopped ringing")
            report(false)
        }
    }

    private fun showNotification() {
        val stopIntent = PendingIntent.getService(
            app, 2, Intent(app, BridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            app, 3, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = android.app.Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Your computer is looking for this phone")
            .setContentText("Tap Stop to silence it.")
            .setOngoing(true)
            .setCategory(android.app.Notification.CATEGORY_ALARM)
            .setContentIntent(open)
            .addAction(android.app.Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()
        app.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun report(ringing: Boolean) {
        BridgeClient.sendIfConnected(STATE, JSONObject().put("ringing", ringing))
    }
}
