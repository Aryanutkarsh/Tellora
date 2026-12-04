package com.tellora.android.clipboard

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.tellora.android.MainActivity
import com.tellora.android.networking.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sends phone copies to the Mac automatically, despite Android 10+ only
 * letting the focused app read the clipboard.
 *
 * We register a clip-changed listener. Android refuses to notify us in the
 * background and logs "Denying clipboard access to <our package>". With
 * READ_LOGS (a development permission granted once over adb) we see that
 * line, which means "something was copied". We then open an invisible
 * activity: with focus it may read the clipboard, sends it, and closes.
 * Opening it from the background needs "Display over other apps".
 * Same approach as KDE Connect.
 */
object ClipboardWatcher {

    private const val TAG = "Tellora"
    private const val CHANNEL_ID = "clipboard"
    private const val PAUSED_NOTIFICATION_ID = 44

    /*
     * Android 13+ shows "Allow access to all device logs?" only when the app
     * is ON SCREEN as the reader starts. Started in the background (after a
     * reboot or update) it is refused silently, and Android then ignores new
     * requests from the app for about a minute. So the reader is only ever
     * started while Tellora is open; after a restart a notification asks the
     * user to open it. One approval lasts as long as the reader keeps running.
     */
    @Volatile private var appResumed = false
    @Volatile private var pausedSinceReaderStart = false
    private var retryJob: Job? = null

    private var job: Job? = null
    private var probeJob: Job? = null
    private var scope: CoroutineScope? = null
    private var process: Process? = null

    /**
     * Whether the log reader can actually see the system's clipboard lines.
     * Android 13+ asks "Allow access to all device logs?" each time the reader
     * starts; without approval it only sees our own lines. null = not checked yet.
     */
    private val _logAccess = MutableStateFlow<Boolean?>(null)
    val logAccess: StateFlow<Boolean?> = _logAccess.asStateFlow()
    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null
    @Volatile private var lastTrigger = 0L

    /** Set when we write the clipboard ourselves (text from the Mac), so it isn't sent back. */
    @Volatile var lastOwnWrite = 0L

    fun canReadLogs(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    fun canOpenReader(context: Context) = Settings.canDrawOverlays(context)

    val isRunning: Boolean get() = job?.isActive == true

    /**
     * Called by the service. Registers the clipboard listener; the log reader
     * itself waits until Tellora is on screen ([onAppResumed]).
     */
    fun start(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        this.scope = scope
        if (listener != null) return
        if (!canReadLogs(app)) {
            Log.i(TAG, "Clipboard watcher off: READ_LOGS not granted")
            return
        }
        // The listener itself never gets called in the background; registering
        // it makes the system log a denial on every clipboard change.
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        val l = ClipboardManager.OnPrimaryClipChangedListener { }
        listener = l
        Handler(Looper.getMainLooper()).post { clipboard.addPrimaryClipChangedListener(l) }

        if (appResumed) {
            startReader(app)
        } else {
            _logAccess.value = false
            Log.i(TAG, "Clipboard watcher: waiting for Tellora to be opened to ask for log access")
            showPausedNotification(app)
        }
    }

    /** Tellora's window is on screen: the one moment Android will ask the user. */
    fun onAppResumed(context: Context) {
        appResumed = true
        pausedSinceReaderStart = true   // came back from something (maybe the dialog)
        val app = context.applicationContext
        if (scope == null || !canReadLogs(app)) return
        if (!isRunning) {
            startReader(app)
        }
    }

    fun onAppPaused() {
        appResumed = false
        pausedSinceReaderStart = true   // e.g. the log-access dialog covered the app
    }

    private fun startReader(app: Context) {
        val s = scope ?: return
        if (isRunning) return
        _logAccess.value = null
        pausedSinceReaderStart = false
        cancelPausedNotification(app)
        job = s.launch(Dispatchers.IO) {
            try {
                // -T 1: start at the newest line, so old denials don't fire.
                val p = ProcessBuilder("logcat", "-T", "1", "-v", "brief", "ClipboardService:V", "*:S")
                    .redirectErrorStream(true)
                    .start()
                process = p
                Log.i(TAG, "Clipboard watcher started")
                p.inputStream.bufferedReader().forEachLine { line ->
                    // Any ClipboardService line proves the system lets us read its logs.
                    if (_logAccess.value != true && line.contains("ClipboardService")) {
                        _logAccess.value = true
                        retryJob?.cancel()
                        cancelPausedNotification(app)
                        Log.i(TAG, "Clipboard watcher: log access confirmed")
                    }
                    if (line.contains(app.packageName)) onClipboardChanged(app)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Clipboard watcher stopped: $e")
            }
        }
        watchForSilentRefusal(app)
    }

    /**
     * If Android is still in its one-minute lockout it refuses without showing
     * the dialog, so the app stays on screen. Notice that and ask again a bit
     * later, while Tellora is still open, instead of making the user tap repeatedly.
     */
    private fun watchForSilentRefusal(app: Context) {
        val s = scope ?: return
        retryJob?.cancel()
        retryJob = s.launch(Dispatchers.IO) {
            delay(3_000)
            if (_logAccess.value == true || pausedSinceReaderStart || !appResumed) return@launch
            // No dialog appeared: Android refused silently. Try again until it asks.
            repeat(6) { attempt ->
                Log.i(TAG, "Clipboard watcher: Android didn't ask yet; retrying in 15 s (${attempt + 1}/6)")
                delay(15_000)
                if (_logAccess.value == true || !appResumed) return@launch
                stopReader()
                startReader(app)
                delay(3_000)
                if (pausedSinceReaderStart || _logAccess.value == true) return@launch
            }
        }
    }

    private fun showPausedNotification(app: Context) {
        if (!canOpenReader(app)) return   // automatic mode needs the overlay permission anyway
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Clipboard", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            app, 6, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        nm.notify(
            PAUSED_NOTIFICATION_ID,
            android.app.Notification.Builder(app, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("Automatic clipboard is paused")
                .setContentText("Tap to turn it back on, then tap Allow.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        )
    }

    private fun cancelPausedNotification(app: Context) {
        app.getSystemService(NotificationManager::class.java).cancel(PAUSED_NOTIFICATION_ID)
    }

    /**
     * Checks that the reader works: a background clipboard read is denied by
     * the system, which logs a line we should see. Call when Tellora is
     * not in front (a focused app's read is allowed and logs nothing).
     */
    fun probe(context: Context) {
        val s = scope ?: return
        if (!isRunning || _logAccess.value == true) return
        val app = context.applicationContext
        probeJob?.cancel()
        probeJob = s.launch(Dispatchers.IO) {
            delay(1_000)
            runCatching { app.getSystemService(ClipboardManager::class.java).primaryClip }
            delay(2_500)
            if (_logAccess.value != true) {
                _logAccess.value = false
                Log.w(TAG, "Clipboard watcher: no log access (device-logs prompt not allowed)")
                if (!appResumed) showPausedNotification(app)
            }
        }
    }

    /** The "Allow log access" button: restart the reader while the app is on screen, so Android asks. */
    fun restart(context: Context) {
        stopReader()
        startReader(context.applicationContext)
    }

    private fun stopReader() {
        process?.destroy()
        process = null
        job?.cancel()
        job = null
    }

    fun stop(context: Context) {
        probeJob?.cancel()
        retryJob?.cancel()
        stopReader()
        listener?.let { l ->
            val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java)
            Handler(Looper.getMainLooper()).post { clipboard.removePrimaryClipChangedListener(l) }
        }
        listener = null
    }

    private fun onClipboardChanged(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastOwnWrite < 2_000) return      // our own write (text from the Mac)
        if (now - lastTrigger < 800) return         // one copy can log several lines
        lastTrigger = now
        if (BridgeClient.state.value !is BridgeClient.State.Connected) return
        if (!canOpenReader(context)) {
            Log.i(TAG, "Copy detected, but 'Display over other apps' is off")
            return
        }
        Log.i(TAG, "Copy detected; reading clipboard")
        context.startActivity(
            Intent(context, ClipboardSendActivity::class.java)
                .setAction(ClipboardSendActivity.ACTION_SEND_CLIPBOARD_AUTO)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }
}
