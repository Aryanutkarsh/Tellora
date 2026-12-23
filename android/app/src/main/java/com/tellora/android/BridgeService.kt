package com.tellora.android

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.app.PendingIntent
import com.tellora.android.calls.CallMonitor
import com.tellora.android.clipboard.ClipboardSendActivity
import com.tellora.android.clipboard.ClipboardWatcher
import com.tellora.android.files.FileTransfers
import com.tellora.android.update.AppUpdate
import com.tellora.android.findphone.FindPhone
import com.tellora.android.mirror.ScreenMirror
import com.tellora.android.status.DeviceStatus
import android.net.Uri
import androidx.core.content.IntentCompat
import com.tellora.android.networking.BridgeClient
import com.tellora.android.networking.MacLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Foreground service that keeps the phone connected to the Mac. */
class BridgeService : Service() {

    companion object {
        const val ACTION_SEND_FILES = "com.tellora.android.SEND_FILES"
        const val EXTRA_URIS = "uris"
        const val ACTION_START_MIRROR = "com.tellora.android.START_MIRROR"
        const val ACTION_STOP_MIRROR = "com.tellora.android.STOP_MIRROR"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channelId = "bridge"
    private var statusText = "Looking for your computer"

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "Tellora connection", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(1, notification(statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        FileTransfers.init(this, scope)
        AppUpdate.init(this)
        FindPhone.init(this)
        ScreenMirror.init(this, scope)
        BridgeClient.start(this, scope)
        CallMonitor.start(this)
        ClipboardWatcher.start(this, scope)   // the log reader itself starts when Tellora is opened
        DeviceStatus.start(this)

        // Keep the ongoing notification in step with the connection.
        scope.launch {
            BridgeClient.state.combine(ScreenMirror.active) { state, mirroring -> state to mirroring }.collect { (state, mirroring) ->
                if (state !is BridgeClient.State.Connected && mirroring) ScreenMirror.stop(reportToMac = false)
                val text = when (state) {
                    is BridgeClient.State.Connected ->
                        "Connected to ${state.macName}" + if (MacLocator.isUsb(state.host)) " over USB" else ""
                    is BridgeClient.State.Connecting ->
                        if (MacLocator.isUsb(state.host)) "Connecting over USB…" else "Connecting to ${state.host}…"
                    BridgeClient.State.Searching -> "Looking for your computer"
                    is BridgeClient.State.Reconnecting -> "Reconnecting to your computer…"
                    is BridgeClient.State.NotPaired -> "Not paired. Open the app to pair with your computer."
                    is BridgeClient.State.Waiting -> "Not connected: ${state.reason}"
                    BridgeClient.State.Stopped -> "Stopped"
                }
                statusText = text
                if (!mirroring) dropMediaProjectionType()
                getSystemService(NotificationManager::class.java).notify(1, notification(text))
            }
        }
    }

    private var hasMediaProjectionType = false

    /** Back to a plain connected-device service once mirroring ends. */
    private fun dropMediaProjectionType() {
        if (!hasMediaProjectionType) return
        hasMediaProjectionType = false
        runCatching {
            startForeground(1, notification(statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    private fun notification(text: String): Notification {
        val mirroring = ScreenMirror.active.value
        val builder = Notification.Builder(this, channelId)
            .setContentTitle(if (mirroring) "Mirroring this screen to your computer" else "Tellora")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
        if (mirroring) {
            builder.addAction(
                Notification.Action.Builder(
                    null, "Stop mirroring",
                    PendingIntent.getService(
                        this, 5, Intent(this, BridgeService::class.java).setAction(ACTION_STOP_MIRROR),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                ).build()
            )
        }
        return builder
            .addAction(
                Notification.Action.Builder(
                    null, "Send clipboard to computer",
                    PendingIntent.getActivity(
                        this, 1,
                        Intent(this, ClipboardSendActivity::class.java)
                            .setAction(ClipboardSendActivity.ACTION_SEND_CLIPBOARD)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                ).build()
            )
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == FindPhone.ACTION_STOP) FindPhone.stop()
        if (intent?.action == ACTION_STOP_MIRROR) ScreenMirror.stop()
        if (intent?.action == ACTION_START_MIRROR) {
            val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
            val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            if (data != null) {
                // Android requires the media-projection service type before capture starts.
                try {
                    startForeground(
                        1, notification(statusText),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                    hasMediaProjectionType = true
                    ScreenMirror.begin(code, data)
                } catch (e: Exception) {
                    android.util.Log.w("Tellora", "Couldn't start mirroring: $e")
                    ScreenMirror.stop(message = "Android didn't allow screen mirroring to start.")
                }
            }
        }
        if (intent?.action == ACTION_SEND_FILES) {
            val uris = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_URIS, Uri::class.java).orEmpty()
            FileTransfers.enqueue(uris)
        }
        return START_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        BridgeClient.stop()
        CallMonitor.stop()
        ClipboardWatcher.stop(this)
        DeviceStatus.stop()
        FindPhone.stop()
        ScreenMirror.stop(reportToMac = false)
        scope.cancel()
        super.onDestroy()
    }
}
