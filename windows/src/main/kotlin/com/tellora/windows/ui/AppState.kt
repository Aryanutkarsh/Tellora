package com.tellora.windows.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.isTraySupported
import com.tellora.windows.core.TelloraCore
import com.tellora.windows.core.services.Banner
import com.tellora.windows.core.services.BannerSink
import com.tellora.windows.platform.ToastHost
import com.tellora.windows.platform.toastsSupported
import java.io.File

enum class Section(val title: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Outlined.GridView),
    NOTIFICATIONS("Notifications", Icons.Outlined.Notifications),
    CALLS("CallBridge", Icons.Outlined.Phone),
    DEVICES("Devices", Icons.Outlined.Devices),
    CLIPBOARD("Clipboard", Icons.Outlined.ContentPaste),
    FILES("File Transfer", Icons.Outlined.Folder),
    SETTINGS("Settings", Icons.Outlined.Settings),
}

/**
 * Shows core banners. On Windows they're real toasts ([ToastHost]), shown
 * under Tellora's own AppUserModelID; legacy tray balloons are often silent
 * on Windows 10/11, so they're only the fallback (PowerShell missing or the
 * toast API failing), and the only way elsewhere (a dev Mac).
 *
 * [dataDir] holds the icon files for toasts; null means balloons only (tests).
 */
class TrayBanners(dataDir: File? = null) : BannerSink {
    val trayState = TrayState()
    private val toasts: ToastHost? = dataDir?.takeIf { toastsSupported }?.let { ToastHost(it, ::showBalloon) }

    override fun show(banner: Banner) {
        if (toasts != null) toasts.show(banner) else showBalloon(banner)
    }

    /** The tray icon's balloon. Windows truncates long text, so it's trimmed here first. */
    private fun showBalloon(banner: Banner) {
        if (!isTraySupported) return
        trayState.sendNotification(Notification(banner.title.take(63), banner.body.take(250), Notification.Type.None))
    }

    fun close() {
        toasts?.close()
    }
}

/** UI state that outlives a window: which screen is showing, and whether the window is open. */
class AppState(val core: TelloraCore, startVisible: Boolean) {
    var section by mutableStateOf(Section.OVERVIEW)
    var windowVisible by mutableStateOf(startVisible)
    /** Bumped to bring the window to the front. */
    var focusRequest by mutableIntStateOf(0)
        private set

    fun showWindow(section: Section? = null) {
        section?.let { this.section = it }
        windowVisible = true
        focusRequest++
    }

    /**
     * Queues files for the phone and confirms with a banner. Files queued
     * while the phone is away are sent when it reconnects.
     */
    fun sendFiles(files: List<File>) {
        val usable = files.filter { it.isFile }
        if (usable.isEmpty()) {
            core.notifications.showBanner("Nothing to send", "Folders can't be sent. Choose files instead.")
            return
        }
        core.files.send(usable)
        val what = if (usable.size == 1) "“${usable[0].name}”" else "${usable.size} files"
        val phone = core.connection.phone.value?.deviceName ?: core.pairing.deviceList.firstOrNull()?.name ?: "your phone"
        if (core.connection.isConnected) {
            core.notifications.showBanner("Sending to $phone", what)
        } else {
            core.notifications.showBanner("Waiting for $phone", "$what will be sent when the phone connects.")
        }
    }
}
