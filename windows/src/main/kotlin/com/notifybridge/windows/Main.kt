package com.notifybridge.windows

import androidx.compose.ui.window.application
import com.notifybridge.windows.core.AppPaths
import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.NotifyBridgeCore
import com.notifybridge.windows.core.Platform
import com.notifybridge.windows.platform.AwtClipboard
import com.notifybridge.windows.platform.SingleInstance
import com.notifybridge.windows.platform.WindowsIntegration
import com.notifybridge.windows.ui.AppState
import com.notifybridge.windows.ui.NotifyBridgeApp
import com.notifybridge.windows.ui.TrayBanners
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Arguments: file paths to send (Explorer "Send to"), and `--background`
 * (start at login: no window, just the tray icon).
 */
fun main(args: Array<String>) {
    // Ktor logs through SLF4J; keep it to warnings.
    System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn")

    val background = "--background" in args
    val paths = args.filterNot { it.startsWith("--") }

    // One copy at a time: a second start hands over its files (or "open") and exits.
    val instance = SingleInstance(Platform.instancePort)
    if (instance.forwardToRunning(paths)) exitProcess(0)

    val appPaths = AppPaths.default()
    Log.toFile(File(appPaths.dataDir, "notifybridge.log"))
    Log.i("App", "NotifyBridge ${Platform.APP_VERSION} on ${Platform.model}, port ${Platform.port}, data ${appPaths.dataDir}")

    val banners = TrayBanners()
    val core = NotifyBridgeCore(appPaths, clipboardAccess = AwtClipboard(), banners = banners)
    core.start()

    val app = AppState(core, startVisible = !background)
    // Requests from other copies arrive on a socket thread; handle them on the UI thread.
    instance.listen(
        onOpen = { SwingUtilities.invokeLater { app.showWindow() } },
        onFiles = { files -> SwingUtilities.invokeLater { app.sendFiles(files) } },
    )
    if (paths.isNotEmpty()) app.sendFiles(paths.map(::File))

    // First run of the installed app: Start Menu, Desktop and Send To
    // shortcuts, and start at sign-in (it can be turned off in Settings).
    if (WindowsIntegration.isPackaged && !core.prefs.value.shortcutsCreated) {
        thread(name = "shortcuts", isDaemon = true) {
            WindowsIntegration.setStartAtLogin(true)?.let { Log.w("App", it) }
            val error = WindowsIntegration.createShortcuts()
            if (error == null) core.prefs.update { it.copy(shortcutsCreated = true) } else Log.w("App", error)
        }
    }

    application(exitProcessOnExit = false) {
        NotifyBridgeApp(app, banners)
    }

    // The last window closed or Quit was chosen.
    instance.close()
    runBlocking { withTimeoutOrNull(3_000) { core.shutdown() } }
    exitProcess(0)
}
