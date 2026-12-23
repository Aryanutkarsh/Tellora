package com.tellora.android.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.tellora.android.networking.BridgeClient
import org.json.JSONObject
import java.io.File

/**
 * Installs a Tellora update that the computer sends (see PROTOCOL.md, "Phone
 * app updates"). It arrives as a file transfer with `"purpose": "app_update"`.
 * The phone checks that it's Tellora, signed with the same key and not older,
 * then hands it to Android's package installer. Android asks the user to
 * confirm unless it lets Tellora update itself without asking (Android 12+,
 * once "Install unknown apps" is allowed for Tellora), and refuses an update
 * signed with another key whatever the computer sends.
 *
 * Installing replaces the running app: Android stops it, and
 * MY_PACKAGE_REPLACED (BootReceiver) starts it again, so success shows on the
 * computer as the phone reconnecting with the new version.
 */
object AppUpdate {

    private const val TAG = "Tellora"
    const val CAPABILITY = "app_update"
    const val PURPOSE = "app_update"
    /** phone → computer: `{"state": "installing" | "confirm" | "failed" | "cancelled", "message": …}` */
    const val STATE = "app_update_state"
    private const val ACTION_STATUS = "com.tellora.android.UPDATE_STATUS"
    private const val CHANNEL_ID = "app_update"
    private const val NOTIFICATION_ID = 43

    fun init(context: Context) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_HIGH)
        )
        // Left over from before an update that has now been installed.
        notifications.cancel(NOTIFICATION_ID)
        File(context.cacheDir, "update").deleteRecursively()
    }

    /** Where a received update is kept until it's handed to the installer. */
    fun apkFile(context: Context): File =
        File(context.cacheDir, "update/Tellora-update.apk").also { it.parentFile?.mkdirs() }

    /** Null if [apk] can update this app, otherwise why not. */
    fun check(context: Context, apk: File): String? {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val update = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "The file isn't an Android app."
        if (update.packageName != context.packageName) return "The file is a different app (${update.packageName})."

        val installed = pm.getPackageInfo(context.packageName, 0)
        if (PackageInfoCompat.getLongVersionCode(update) < PackageInfoCompat.getLongVersionCode(installed)) {
            return "The phone already has a newer Tellora (${installed.versionName})."
        }
        // Android refuses a different key anyway, but only after the user taps Update.
        if (!sameSigner(pm, context.packageName, update)) {
            return "This update is signed with a different key, so Android won't install it over this Tellora."
        }
        return null
    }

    private fun sameSigner(pm: PackageManager, packageName: String, update: PackageInfo): Boolean {
        val signers = update.signingInfo?.apkContentsSigners ?: return true   // unreadable: let Android decide
        return signers.isNotEmpty() && signers.all {
            pm.hasSigningCertificate(packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509)
        }
    }

    /**
     * Hands [apk] to Android's installer and reports the outcome to the
     * computer. The file is kept until the outcome is known, to try again.
     */
    fun install(context: Context, apk: File, mayRetry: Boolean = true) {
        val app = context.applicationContext
        @Suppress("DEPRECATION")
        val versionName = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.versionName
        // Not allowed to install apps yet: Android first asks to allow it, and
        // (seen on a Galaxy S24) cancels this attempt even when the user does.
        // Then onStatus tries once more.
        val retry = mayRetry && !app.packageManager.canRequestPackageInstalls()
        try {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                setSize(apk.length())
                // Updating itself: Android 12+ may then install without asking.
                if (Build.VERSION.SDK_INT >= 31) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("tellora.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val status = Intent(app, UpdateStatusReceiver::class.java).setAction(ACTION_STATUS)
                    .putExtra(EXTRA_VERSION, versionName)
                    .putExtra(EXTRA_RETRY, retry)
                // Mutable: the installer adds the outcome to it.
                val callback = PendingIntent.getBroadcast(app, sessionId, status,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                report("installing", null)
                session.commit(callback.intentSender)
            }
            Log.i(TAG, "Installing the update from the computer (${versionName ?: "unknown version"})")
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start installing the update: $e")
            apk.delete()
            report("failed", "The phone couldn't start installing the update: ${e.message}")
        }
    }

    /** Sessions whose outcome was handled: Android may deliver it twice. */
    private val handled = mutableSetOf<String>()

    /** The installer's answer (from [UpdateStatusReceiver]). */
    @Synchronized
    internal fun onStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (!handled.add("$session/$status")) return
        val notifications = context.getSystemService(NotificationManager::class.java)
        val apk = apkFile(context)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) notifications.cancel(NOTIFICATION_ID)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) {
                    apk.delete()
                    report("failed", "Android didn't ask to confirm the update.")
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Opens over other apps when Android allows it (Tellora can show
                // over other apps); the notification is there in case it doesn't.
                runCatching { context.startActivity(confirm) }
                val tap = PendingIntent.getActivity(context, NOTIFICATION_ID, confirm,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val version = intent.getStringExtra(EXTRA_VERSION)
                notifications.notify(NOTIFICATION_ID, android.app.Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Update Tellora" + (version?.let { " to $it" } ?: ""))
                    .setContentText("Tap to install the update from your computer.")
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build())
                report("confirm", null)
                Log.i(TAG, "Update: waiting for the user to confirm")
            }
            PackageInstaller.STATUS_SUCCESS -> {
                // Usually unseen: installing stops this app first.
                apk.delete()
                Log.i(TAG, "Update installed")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                if (intent.getBooleanExtra(EXTRA_RETRY, false) && apk.exists() &&
                    context.packageManager.canRequestPackageInstalls()
                ) {
                    Log.i(TAG, "Update: allowed to install apps now; trying again")
                    install(context, apk, mayRetry = false)
                    return
                }
                apk.delete()
                report("cancelled", "The update was cancelled on the phone.")
                Log.i(TAG, "Update cancelled on the phone")
            }
            else -> {
                apk.delete()
                val why = when (status) {
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "The phone blocked the update."
                    PackageInstaller.STATUS_FAILURE_CONFLICT ->
                        "The update conflicts with the installed Tellora (signed with a different key?)."
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "The update doesn't work on this phone."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "The phone doesn't have enough storage for the update."
                    PackageInstaller.STATUS_FAILURE_INVALID -> "The update file is damaged."
                    else -> "The phone couldn't install the update."
                }
                report("failed", if (message.isNullOrBlank()) why else "$why ($message)")
                Log.w(TAG, "Update failed: $status $message")
            }
        }
    }

    private const val EXTRA_VERSION = "version"
    private const val EXTRA_RETRY = "retry"

    private fun report(state: String, message: String?) {
        BridgeClient.sendIfConnected(STATE, JSONObject().put("state", state).put("message", message ?: JSONObject.NULL))
    }
}

/** Receives the package installer's outcome for an update session. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Off the main thread: trying again copies the update into a new session.
        val pending = goAsync()
        Thread {
            try {
                AppUpdate.onStatus(context, intent)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
