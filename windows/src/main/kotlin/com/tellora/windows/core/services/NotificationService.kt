package com.tellora.windows.core.services

import com.tellora.windows.core.DeviceStatus
import com.tellora.windows.core.Envelope
import com.tellora.windows.core.Feature
import com.tellora.windows.core.Log
import com.tellora.windows.core.MessageCodec
import com.tellora.windows.core.NotificationActionPayload
import com.tellora.windows.core.NotificationActionResultPayload
import com.tellora.windows.core.NotificationKeyPayload
import com.tellora.windows.core.NotificationListPayload
import com.tellora.windows.core.NotificationMessage
import com.tellora.windows.core.NotificationPostedPayload
import com.tellora.windows.core.PhoneCall
import com.tellora.windows.core.PhoneLink
import com.tellora.windows.core.PhoneNotification
import com.tellora.windows.core.Prefs
import com.tellora.windows.core.newId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** A pop-up on the PC (a Windows toast from the tray icon). */
data class Banner(
    val id: String,
    val title: String,
    val body: String,
    /** The phone app's icon (base64 PNG), shown on the toast when there is one. */
    val icon: String? = null,
)

/** Shows banners. The UI implements it with the tray icon; tests record them. */
fun interface BannerSink {
    fun show(banner: Banner)
}

/**
 * The phone's notifications on the PC: keeps the list in sync, shows
 * banners for new ones, and sends dismiss / action / reply requests.
 */
class NotificationService(
    private val prefs: Prefs,
    private val link: PhoneLink,
    private val banners: BannerSink,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : Feature {

    /** Every notification from the phone, newest first, including muted apps. */
    private val _allItems = MutableStateFlow<List<PhoneNotification>>(emptyList())
    val allItems: StateFlow<List<PhoneNotification>> = _allItems.asStateFlow()

    /** What the PC shows: newest first, without muted apps. */
    val items: StateFlow<List<PhoneNotification>> = combine(_allItems, prefs.state) { all, p ->
        all.filter { it.packageName !in p.mutedApps }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Whether Notification access is on, on the phone. Null until the phone says. */
    private val _accessGranted = MutableStateFlow<Boolean?>(null)
    val accessGranted: StateFlow<Boolean?> = _accessGranted.asStateFlow()

    /** True while the list is from an earlier connection. */
    private val _isStale = MutableStateFlow(false)
    val isStale: StateFlow<Boolean> = _isStale.asStateFlow()

    /** The last failure from the phone, for a short-lived message in the UI. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** App icons by package name, as PNG bytes, from this session's notifications. */
    private val icons = ConcurrentHashMap<String, ByteArray>()

    private var lowBatteryAlerted = false
    private var fullBatteryAlerted = false

    // MARK: - From the phone

    override fun handle(message: Envelope): Boolean {
        try {
            when (message.type) {
                NotificationMessage.LIST -> {
                    val list = message.decode<NotificationListPayload>()
                    _accessGranted.value = list.access
                    _allItems.value = list.notifications.sortedByDescending { it.postedAt }
                    remember(list.notifications)
                    _isStale.value = false
                    Log.i(TAG, "Received ${list.notifications.size} notifications")
                }

                NotificationMessage.POSTED -> {
                    val n = message.decode<NotificationPostedPayload>().notification
                    val previous = _allItems.value.firstOrNull { it.key == n.key }
                    _allItems.value = listOf(n) + _allItems.value.filter { it.key != n.key }
                    remember(listOf(n))
                    _accessGranted.value = true
                    // Banner like the phone alerts: new notifications, and updates
                    // with new content (chat apps add messages to one notification),
                    // unless the phone itself stays quiet for it.
                    val contentChanged = previous == null || previous.text != n.text || previous.title != n.title
                    val p = prefs.value
                    val showBanner = p.bannersEnabled && contentChanged && n.alert != false && n.packageName !in p.mutedApps
                    if (showBanner) showNotificationBanner(n)
                    Log.i(TAG, "Posted ${n.appName}: ${if (previous == null) "new" else "updated"}, banner: $showBanner")
                }

                NotificationMessage.REMOVED -> {
                    val key = message.decode<NotificationKeyPayload>().key
                    _allItems.value = _allItems.value.filter { it.key != key }
                    Log.i(TAG, "Removed a notification; ${_allItems.value.size} left")
                }

                NotificationMessage.ACTION_RESULT -> {
                    val result = message.decode<NotificationActionResultPayload>()
                    if (!result.ok) {
                        _lastError.value = result.message ?: "The phone couldn't do that."
                        Log.w(TAG, "Action failed on phone: ${_lastError.value}")
                    }
                }

                else -> return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bad ${message.type} message", e)
        }
        return true
    }

    override fun phoneDisconnected() {
        _isStale.value = _allItems.value.isNotEmpty()
    }

    // MARK: - Muting apps

    fun isMuted(packageName: String) = packageName in prefs.value.mutedApps

    fun setMuted(packageName: String, muted: Boolean) {
        prefs.update { p -> p.copy(mutedApps = if (muted) p.mutedApps + packageName else p.mutedApps - packageName) }
    }

    fun setBannersEnabled(enabled: Boolean) = prefs.update { it.copy(bannersEnabled = enabled) }
    fun setBatteryAlerts(enabled: Boolean) = prefs.update { it.copy(batteryAlerts = enabled) }

    /** Records app names so they can be muted later, even with no notification showing. */
    private fun remember(notifications: List<PhoneNotification>) {
        for (n in notifications) {
            n.icon?.let { base64 ->
                if (!icons.containsKey(n.packageName)) {
                    runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull()?.let { icons[n.packageName] = it }
                }
            }
        }
        val changed = notifications.filter { prefs.value.knownApps[it.packageName] != it.appName }
        if (changed.isNotEmpty()) {
            prefs.update { p -> p.copy(knownApps = p.knownApps + changed.associate { it.packageName to it.appName }) }
        }
    }

    /** The app's icon (PNG bytes), if any of its notifications carried one this session. */
    fun icon(packageName: String): ByteArray? = icons[packageName]

    // MARK: - Battery alerts

    /** Banner once when the phone runs low (≤ 15 %, not charging) and once when it's full. */
    fun phoneStatusChanged(status: DeviceStatus, phoneName: String) {
        if (status.charging || status.battery > 20) lowBatteryAlerted = false
        if (!status.charging || status.battery < 95) fullBatteryAlerted = false
        if (!prefs.value.batteryAlerts) return

        if (!status.charging && status.battery <= 15 && !lowBatteryAlerted) {
            lowBatteryAlerted = true
            banners.show(Banner("battery-low", "Phone battery low", "$phoneName is at ${status.battery}%. Plug it in soon."))
        }
        if (status.charging && status.battery >= 100 && !fullBatteryAlerted) {
            fullBatteryAlerted = true
            banners.show(Banner("battery-full", "Phone fully charged", "$phoneName is at 100%. You can unplug it."))
        }
    }

    // MARK: - To the phone

    fun dismiss(notification: PhoneNotification) {
        _allItems.value = _allItems.value.filter { it.key != notification.key }
        send(NotificationMessage.DISMISS, MessageCodec.toJson(NotificationKeyPayload(notification.key)))
    }

    fun dismissAll() {
        items.value.filter { it.clearable }.forEach(::dismiss)
    }

    fun perform(action: PhoneNotification.Action, notification: PhoneNotification) {
        send(NotificationMessage.ACTION, MessageCodec.toJson(NotificationActionPayload(notification.key, action.index, null)))
    }

    fun reply(text: String, notification: PhoneNotification) {
        val action = notification.replyAction ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        send(NotificationMessage.ACTION, MessageCodec.toJson(NotificationActionPayload(notification.key, action.index, trimmed)))
    }

    fun clearError() {
        _lastError.value = null
    }

    fun showFileReceived(name: String) {
        if (!prefs.value.bannersEnabled) return
        banners.show(Banner("file-${newId()}", "File received from phone", "$name · saved to Downloads › Tellora"))
    }

    /** A plain banner. */
    fun showBanner(title: String, body: String) = banners.show(Banner(newId(), title, body))

    fun showMissedCall(call: PhoneCall) {
        if (!prefs.value.bannersEnabled) return
        banners.show(Banner("call-${call.callId}", "Missed call", listOfNotNull(call.displayName, call.secondaryText).joinToString(" · ")))
    }

    private fun showNotificationBanner(n: PhoneNotification) {
        // Chats: just the newest message.
        val title = if (n.title.isEmpty()) n.appName else "${n.title} · ${n.appName}"
        // Phones send an app's icon once per connection; later posts use the saved one.
        val icon = n.icon ?: icons[n.packageName]?.let { Base64.getEncoder().encodeToString(it) }
        banners.show(Banner(n.key, title, n.latestMessage ?: n.text, icon))
    }

    private fun send(type: String, payload: JsonObject) {
        scope.launch(dispatcher) {
            try {
                link.send(type, payload)
            } catch (e: Exception) {
                _lastError.value = e.message
            }
        }
    }

    private companion object {
        const val TAG = "Notifications"
    }
}
