package com.tellora.windows

import androidx.compose.ui.window.application
import com.tellora.windows.core.AppPaths
import com.tellora.windows.core.Log
import com.tellora.windows.core.TelloraCore
import com.tellora.windows.core.Platform
import com.tellora.windows.platform.AwtClipboard
import com.tellora.windows.platform.SingleInstance
import com.tellora.windows.platform.WindowsIntegration
import com.tellora.windows.ui.AppState
import com.tellora.windows.ui.TelloraApp
import com.tellora.windows.ui.TrayBanners
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Arguments: file paths to send (Explorer "Send to"), `--background`
 * (start at login: no window, just the tray icon), and `--open` (a click on
 * a toast, through the tellora-pc: protocol: just show the window).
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
    Log.toFile(File(appPaths.dataDir, "tellora.log"))
    Log.i("App", "Tellora ${Platform.APP_VERSION} on ${Platform.model}, port ${Platform.port}, data ${appPaths.dataDir}")

    val banners = TrayBanners(appPaths.dataDir)
    val core = TelloraCore(appPaths, clipboardAccess = AwtClipboard(), banners = banners)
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

    // Files unpacked from a downloaded zip carry the Mark of the Web, so
    // SmartScreen / Smart App Control checks them on every start. Clear it
    // once per install folder (again if the folder moves).
    val installRoot = WindowsIntegration.installRoot
    if (WindowsIntegration.isPackaged && installRoot != null && core.prefs.value.unblockedPath != installRoot.absolutePath) {
        thread(name = "unblock", isDaemon = true) {
            val error = WindowsIntegration.unblockInstallFolder(installRoot)
            if (error == null) {
                Log.i("App", "Removed the Mark of the Web from $installRoot")
                core.prefs.update { it.copy(unblockedPath = installRoot.absolutePath) }
            } else {
                Log.w("App", error)
            }
        }
    }

    application(exitProcessOnExit = false) {
        TelloraApp(app, banners)
    }

    // The last window closed or Quit was chosen.
    instance.close()
    banners.close()
    runBlocking { withTimeoutOrNull(3_000) { core.shutdown() } }
    exitProcess(0)
}
