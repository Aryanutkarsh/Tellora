package com.notifybridge.windows.core

import com.notifybridge.windows.core.services.BannerSink
import com.notifybridge.windows.core.services.CallService
import com.notifybridge.windows.core.services.ClipboardAccess
import com.notifybridge.windows.core.services.ClipboardService
import com.notifybridge.windows.core.services.FileTransferService
import com.notifybridge.windows.core.services.NotificationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Everything except the UI: the server, pairing, and the features. It runs
 * headless, so the tests drive it exactly as the app does.
 */
class NotifyBridgeCore(
    val paths: AppPaths,
    val port: Int = Platform.port,
    secrets: SecretStore = SecretStore.forPlatform(File(paths.dataDir, "Keys")),
    clipboardAccess: ClipboardAccess,
    banners: BannerSink,
    timing: Timing = Timing(),
) {
    /**
     * One logical thread for all core state, like the Mac's main actor.
     * Suspending work (network, file hashing) doesn't hold it.
     */
    val dispatcher = Dispatchers.Default.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + dispatcher)

    val prefs = Prefs(File(paths.dataDir, "settings.json"))
    val pairing = PairingStore(prefs, secrets, port, Platform.computerName)
    val connection = ConnectionManager(pairing, port, scope, dispatcher, timing)
    val notifications = NotificationService(prefs, connection, banners, scope, dispatcher)
    val calls = CallService(prefs, connection, scope, dispatcher)
    val clipboard = ClipboardService(prefs, connection, clipboardAccess, scope, dispatcher)
    val files = FileTransferService(paths, connection, scope, dispatcher, notifications)

    init {
        paths.dataDir.mkdirs()
        connection.features = listOf(notifications, calls, clipboard, files)
        connection.onDeviceStatus = { status, name -> notifications.phoneStatusChanged(status, name) }
        calls.onMissedCall = { notifications.showMissedCall(it) }
    }

    fun start() {
        connection.start()
    }

    /** Runs [block] on the core thread (for UI actions that touch core state). */
    fun post(block: () -> Unit) {
        scope.launch(dispatcher) { block() }
    }

    suspend fun shutdown() {
        connection.stopAndWait()
        scope.cancel()
    }
}
