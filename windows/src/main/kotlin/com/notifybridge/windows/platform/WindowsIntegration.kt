package com.notifybridge.windows.platform

import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.Platform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.awt.Desktop
import java.io.File
import java.util.Base64

/**
 * Windows shell integration: start at login, Start Menu and "Send to"
 * shortcuts, and showing files in Explorer. Everything is a no-op (or a
 * plain fallback) elsewhere, so the app also runs on a dev Mac.
 */
object WindowsIntegration {
    private const val TAG = "Windows"
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val RUN_VALUE = "NotifyBridge"

    /** The packaged app: <root>\app\NotifyBridge.jar. Null when run from Gradle. */
    val appJar: File? by lazy {
        runCatching { File(WindowsIntegration::class.java.protectionDomain.codeSource.location.toURI()) }
            .getOrNull()?.takeIf { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
    }

    /** javaw.exe of the bundled runtime (no console window). */
    private val javaw: File
        get() = File(System.getProperty("java.home"), "bin/javaw.exe")

    /** <root>\NotifyBridge.ico, next to the launcher. */
    private val icon: File?
        get() = appJar?.parentFile?.parentFile?.let { File(it, "NotifyBridge.ico") }?.takeIf { it.isFile }

    val isPackaged: Boolean get() = Platform.isWindows && appJar != null

    // MARK: Start at login

    /**
     * HKCU\…\Run\NotifyBridge. Written with the registry API (JNA) rather than
     * reg.exe: the value holds quoted paths, which don't survive Java's
     * command-line quoting for reg.exe reliably.
     */
    fun isStartAtLoginEnabled(): Boolean = Platform.isWindows && runCatching {
        Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE)
    }.getOrDefault(false)

    /** Returns an error message, or null on success. */
    fun setStartAtLogin(enabled: Boolean): String? {
        if (!isPackaged) return "Start at login works in the installed app on Windows."
        return try {
            if (enabled) {
                val command = "\"${javaw.absolutePath}\" -jar \"${appJar!!.absolutePath}\" --background"
                Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE, command)
            } else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE)) {
                Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE)
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't change the login item", e)
            "Couldn't change the login item: ${e.message}"
        }
    }

    // MARK: Shortcuts

    /**
     * Start Menu\Programs\NotifyBridge.lnk, a Desktop shortcut, and SendTo\NotifyBridge.lnk so
     * Explorer's right-click → Send to → NotifyBridge sends files to the
     * phone. Both start javaw with the jar; Send to adds the selected paths
     * as arguments, which a running copy receives through [SingleInstance].
     * Returns an error message, or null on success.
     */
    fun createShortcuts(): String? {
        val jar = appJar
        if (!Platform.isWindows || jar == null) return "Shortcuts are created by the installed app on Windows."
        val appData = System.getenv("APPDATA") ?: return "APPDATA isn't set."
        fun ps(text: String) = "'" + text.replace("'", "''") + "'"
        // PowerShell expressions for each shortcut's path. The Desktop comes from
        // GetFolderPath because OneDrive often moves it.
        val targets = listOf(
            ps(File(appData, "Microsoft\\Windows\\Start Menu\\Programs\\NotifyBridge.lnk").absolutePath) to "Your Android phone on this PC",
            "(Join-Path ([Environment]::GetFolderPath('Desktop')) 'NotifyBridge.lnk')" to "Your Android phone on this PC",
            ps(File(appData, "Microsoft\\Windows\\SendTo\\NotifyBridge.lnk").absolutePath) to "Send to your phone with NotifyBridge",
        )
        val script = buildString {
            appendLine("\$ErrorActionPreference = 'Stop'")
            appendLine("\$shell = New-Object -ComObject WScript.Shell")
            for ((lnk, description) in targets) {
                appendLine("\$path = $lnk")
                appendLine("New-Item -ItemType Directory -Force -Path (Split-Path \$path) | Out-Null")
                appendLine("\$s = \$shell.CreateShortcut(\$path)")
                appendLine("\$s.TargetPath = ${ps(javaw.absolutePath)}")
                appendLine("\$s.Arguments = ${ps("-jar \"${jar.absolutePath}\"")}")
                appendLine("\$s.WorkingDirectory = ${ps(jar.parentFile.parentFile.absolutePath)}")
                appendLine("\$s.Description = ${ps(description)}")
                icon?.let { appendLine("\$s.IconLocation = ${ps(it.absolutePath + ",0")}") }
                appendLine("\$s.Save()")
            }
        }
        return runPowerShell(script)
    }

    /** Runs a script with -EncodedCommand (UTF-16LE base64), which avoids every quoting problem. */
    private fun runPowerShell(script: String): String? = try {
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val process = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
            "-EncodedCommand", encoded)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor() == 0) null else {
            Log.e(TAG, "PowerShell failed: $output")
            "Couldn't create the shortcuts: ${output.lines().firstOrNull { it.isNotBlank() } ?: "unknown error"}"
        }
    } catch (e: Exception) {
        Log.e(TAG, "Couldn't run PowerShell", e)
        "Couldn't create the shortcuts: ${e.message}"
    }

    // MARK: Explorer

    /** Opens Explorer with the file selected. */
    fun reveal(file: File) {
        try {
            if (Platform.isWindows) {
                // Separate arguments: Java quotes the path itself if it has spaces,
                // giving `explorer.exe /select, "C:\…"`, which Explorer accepts.
                ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
            } else {
                Desktop.getDesktop().open(file.parentFile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't show the file", e)
        }
    }

    fun openFolder(folder: File) {
        try {
            folder.mkdirs()
            if (Platform.isWindows) ProcessBuilder("explorer.exe", folder.absolutePath).start()
            else Desktop.getDesktop().open(folder)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't open the folder", e)
        }
    }
}
