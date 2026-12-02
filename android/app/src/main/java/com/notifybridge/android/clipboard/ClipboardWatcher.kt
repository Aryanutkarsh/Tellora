package com.notifybridge.android.clipboard

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.notifybridge.android.networking.BridgeClient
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

    private const val TAG = "NotifyBridge"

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

    fun start(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        this.scope = scope
        if (isRunning) return
        _logAccess.value = null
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

        job = scope.launch(Dispatchers.IO) {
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
                        Log.i(TAG, "Clipboard watcher: log access confirmed")
                    }
                    if (line.contains(app.packageName)) onClipboardChanged(app)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Clipboard watcher stopped: $e")
            }
        }
    }

    /**
     * Checks that the reader works: a background clipboard read is denied by
     * the system, which logs a line we should see. Call when NotifyBridge is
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
            }
        }
    }

    /** Restarts the log reader so Android asks for log access again. Call while the app is on screen. */
    fun restart(context: Context) {
        val s = scope ?: return
        stop(context)
        start(context, s)
    }

    fun stop(context: Context) {
        probeJob?.cancel()
        process?.destroy()
        process = null
        job?.cancel()
        job = null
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
