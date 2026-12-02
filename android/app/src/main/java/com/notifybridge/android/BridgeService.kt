package com.notifybridge.android

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.app.PendingIntent
import com.notifybridge.android.calls.CallMonitor
import com.notifybridge.android.clipboard.ClipboardSendActivity
import com.notifybridge.android.clipboard.ClipboardWatcher
import com.notifybridge.android.files.FileTransfers
import com.notifybridge.android.findphone.FindPhone
import com.notifybridge.android.status.DeviceStatus
import android.net.Uri
import androidx.core.content.IntentCompat
import com.notifybridge.android.networking.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Foreground service that keeps the phone connected to the Mac. */
class BridgeService : Service() {

    companion object {
        const val ACTION_SEND_FILES = "com.notifybridge.android.SEND_FILES"
        const val EXTRA_URIS = "uris"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channelId = "bridge"

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "NotifyBridge connection", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(1, notification("Looking for your Mac"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        FileTransfers.init(this, scope)
        FindPhone.init(this)
        BridgeClient.start(this, scope)
        CallMonitor.start(this)
        ClipboardWatcher.start(this, scope)
        ClipboardWatcher.probe(this)
        DeviceStatus.start(this)

        // Keep the ongoing notification in step with the connection.
        scope.launch {
            BridgeClient.state.collect { state ->
                val text = when (state) {
                    is BridgeClient.State.Connected -> "Connected to ${state.macName}"
                    is BridgeClient.State.Connecting -> "Connecting to ${state.host}…"
                    BridgeClient.State.Searching -> "Looking for your Mac"
                    is BridgeClient.State.NotPaired -> "Not paired. Open the app to pair with your Mac."
                    is BridgeClient.State.Waiting -> "Not connected: ${state.reason}"
                    BridgeClient.State.Stopped -> "Stopped"
                }
                getSystemService(NotificationManager::class.java).notify(1, notification(text))
            }
        }
    }

    private fun notification(text: String): Notification =
        Notification.Builder(this, channelId)
            .setContentTitle("NotifyBridge")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null, "Send clipboard to Mac",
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == FindPhone.ACTION_STOP) FindPhone.stop()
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
        scope.cancel()
        super.onDestroy()
    }
}
