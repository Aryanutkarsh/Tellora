package com.tellora.android.notifications

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tellora.android.networking.BridgeClient
import com.tellora.android.networking.Protocol
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Reads the phone's notifications and forwards them to the Mac, and carries
 * out the Mac's dismiss / action / reply requests. Needs "Notification
 * access" (Settings → Notifications → Device & app notifications).
 *
 * All conversion work (reading extras, drawing and encoding icons) runs on one
 * background thread, never the main thread, and in the order Android
 * delivered the events, so a removal can't overtake the post it removes.
 */
class NotifyListener : NotificationListenerService() {

    companion object {
        private const val TAG = "Tellora"
        private const val ICON_SIZE = 96

        @Volatile
        var instance: NotifyListener? = null
            private set

        private val appNames = ConcurrentHashMap<String, String>()
        private val appIcons = ConcurrentHashMap<String, String>()

        /**
         * Apps whose icon the computer already got on this connection. The Mac
         * and PC keep one icon per app, so later notifications leave it out
         * (saves ~5–15 KB each). Reset by [snapshot], which starts every connection.
         */
        private val iconSent: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** One thread, so events keep their order. */
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "Tellora-notifications") }

        fun isEnabled(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** Opens the system screen where the user grants notification access. */
        fun accessSettingsIntent(context: Context): Intent =
            if (Build.VERSION.SDK_INT >= 30) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(context, NotifyListener::class.java).flattenToString()
                )
            } else {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }

        /** Payload for `notification_list`: every current notification. Called off the main thread. */
        fun snapshot(context: Context): JSONObject {
            iconSent.clear()   // a new connection: send each app's icon once more
            val listener = instance
            val list = JSONArray()
            if (listener != null) {
                val active = try { listener.activeNotifications } catch (e: Exception) { null }
                active?.sortedByDescending { it.postTime }?.forEach { sbn -> listener.toJson(sbn)?.let(list::put) }
            }
            return JSONObject()
                .put("access", listener != null && isEnabled(context))
                .put("notifications", list)
        }

        fun dismiss(key: String): String? {
            val listener = instance ?: return "Notification access is off on the phone."
            return try {
                listener.cancelNotification(key)
                null
            } catch (e: Exception) {
                e.message ?: "Couldn't dismiss the notification."
            }
        }

        /** Runs action [index] of notification [key]; with [text], fills its reply field. Returns an error or null. */
        fun perform(key: String, index: Int, text: String?): String? {
            val listener = instance ?: return "Notification access is off on the phone."
            val sbn = try {
                listener.activeNotifications.firstOrNull { it.key == key }
            } catch (e: Exception) {
                null
            } ?: return "The notification is no longer on the phone."
            val action = sbn.notification.actions?.getOrNull(index) ?: return "That action is no longer available."

            return try {
                val options = if (Build.VERSION.SDK_INT >= 34) {
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle()
                } else null

                if (text != null) {
                    val inputs = action.remoteInputs?.filter { it.allowFreeFormInput }.orEmpty()
                    if (inputs.isEmpty()) return "That action doesn't take a reply."
                    val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
                    val fillIn = Intent()
                    RemoteInput.addResultsToIntent(inputs.toTypedArray(), fillIn, results)
                    action.actionIntent.send(listener, 0, fillIn, null, null, null, options)
                } else {
                    action.actionIntent.send(listener, 0, null, null, null, null, options)
                }
                null
            } catch (e: Exception) {
                Log.w(TAG, "Action failed: $e")
                e.message ?: "The app refused the action."
            }
        }
    }

    override fun onListenerConnected() {
        instance = this
        Log.i(TAG, "Notification listener connected")
        worker.execute { BridgeClient.sendIfConnected(Protocol.Type.NOTIFICATION_LIST, snapshot(this)) }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        Log.i(TAG, "Notification listener disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (!BridgeClient.isConnected) return   // nothing would be sent; the next connection gets a snapshot
        worker.execute {
            val json = toJson(sbn, rankingMap, iconOncePerConnection = true) ?: return@execute
            BridgeClient.sendIfConnected(Protocol.Type.NOTIFICATION_POSTED, JSONObject().put("notification", json))
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || !BridgeClient.isConnected) return
        val key = sbn.key
        worker.execute {
            BridgeClient.sendIfConnected(Protocol.Type.NOTIFICATION_REMOVED, JSONObject().put("key", key))
        }
    }

    // MARK: Conversion

    /** Ongoing, foreground-service, group-summary and our own notifications stay on the phone. */
    private fun shouldForward(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == packageName) return false
        val flags = sbn.notification.flags
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return false
        if (flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return false
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        return true
    }

    /**
     * The notification as protocol JSON, or null if it stays on the phone.
     * With [iconOncePerConnection], the app icon is left out (null) when the
     * computer already has it for this connection.
     */
    fun toJson(sbn: StatusBarNotification, rankingMap: RankingMap? = null, iconOncePerConnection: Boolean = false): JSONObject? {
        if (!shouldForward(sbn)) return null
        val n = sbn.notification
        val extras = n.extras
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim()
        val messages = messagingLines(n)
        val text = (messages?.joinToString("\n")
            ?: (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString())?.trim()
        if (title.isNullOrEmpty() && text.isNullOrEmpty()) return null

        val actions = JSONArray()
        n.actions?.forEachIndexed { index, action ->
            val actionTitle = action.title?.toString()?.trim()
            if (!actionTitle.isNullOrEmpty()) {
                actions.put(
                    JSONObject()
                        .put("index", index)
                        .put("title", actionTitle)
                        .put("reply", action.remoteInputs?.any { it.allowFreeFormInput } == true)
                )
            }
        }

        return JSONObject()
            .put("key", sbn.key)
            .put("packageName", sbn.packageName)
            .put("appName", appName(sbn.packageName))
            .put("title", title ?: "")
            .put("text", text ?: "")
            .put("postedAt", sbn.postTime)
            .put("clearable", sbn.isClearable)
            .put("icon", iconFor(sbn, iconOncePerConnection) ?: JSONObject.NULL)
            .put("actions", actions)
            .put("alert", wouldAlert(sbn, rankingMap) && !newestMessageIsMine(n))
            .put("latestMessage", messages?.lastOrNull() ?: JSONObject.NULL)
    }

    /**
     * Whether this post makes the phone itself alert: not a quiet channel,
     * and not an update the app marked "alert once" (e.g. progress).
     */
    private fun wouldAlert(sbn: StatusBarNotification, rankingMap: RankingMap?): Boolean {
        if (sbn.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return false
        val map = rankingMap ?: try { currentRanking } catch (e: Exception) { null } ?: return true
        val ranking = Ranking()
        if (!map.getRanking(sbn.key, ranking)) return true
        return ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT
    }

    /** True when the chat's newest message was sent by this phone's user (e.g. a reply from the Mac). */
    private fun newestMessageIsMine(n: Notification): Boolean {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return false
        val last = style.messages.lastOrNull() ?: return false
        val sender = last.person ?: return true   // no sender = the user
        val me = style.user
        return (me.key != null && sender.key == me.key) || (me.key == null && sender.name == me.name)
    }

    /** For chat notifications: the last few messages, with senders in group chats. */
    private fun messagingLines(n: Notification): List<String>? {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return null
        val messages = style.messages.takeLast(5)
        if (messages.isEmpty()) return null
        return messages.map { m ->
            val sender = m.person?.name
            if (style.isGroupConversation && sender != null) "$sender: ${m.text}" else m.text.toString()
        }
    }

    private fun appName(pkg: String): String = appNames.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    private fun iconFor(sbn: StatusBarNotification, oncePerConnection: Boolean): String? {
        if (oncePerConnection && sbn.packageName in iconSent) return null
        val icon = appIcon(sbn) ?: return null
        iconSent += sbn.packageName
        return icon
    }

    /** The app's launcher icon as a 96 px PNG, base64. Cached per app. */
    private fun appIcon(sbn: StatusBarNotification): String? {
        appIcons[sbn.packageName]?.let { return it }
        val drawable = try {
            packageManager.getApplicationIcon(sbn.packageName)
        } catch (e: Exception) {
            try { sbn.notification.smallIcon?.loadDrawable(this) } catch (e2: Exception) { null }
        } ?: return null
        val encoded = encodePng(drawable)
        appIcons[sbn.packageName] = encoded
        return encoded
    }

    private fun encodePng(drawable: Drawable): String {
        val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
        drawable.draw(canvas)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
