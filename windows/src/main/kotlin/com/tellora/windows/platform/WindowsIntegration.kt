package com.tellora.windows.platform

import com.tellora.windows.core.Log
import com.tellora.windows.core.Platform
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
    private const val RUN_VALUE = "Tellora"

    /** The packaged app: <root>\app\Tellora.jar. Null when run from Gradle. */
    val appJar: File? by lazy {
        runCatching { File(WindowsIntegration::class.java.protectionDomain.codeSource.location.toURI()) }
            .getOrNull()?.takeIf { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
    }

    /** javaw.exe of the bundled runtime (no console window). */
    private val javaw: File
        get() = File(System.getProperty("java.home"), "bin/javaw.exe")

    /** <root>\Tellora.ico, next to the launcher. */
    private val icon: File?
        get() = appJar?.parentFile?.parentFile?.let { File(it, "Tellora.ico") }?.takeIf { it.isFile }

    val isPackaged: Boolean get() = Platform.isWindows && appJar != null

    // MARK: Start at login

    /**
     * HKCU\…\Run\Tellora. Written with the registry API (JNA) rather than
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
     * Start Menu\Programs\Tellora.lnk, a Desktop shortcut, and SendTo\Tellora.lnk so
     * Explorer's right-click → Send to → Tellora sends files to the
     * phone. Both start javaw with the jar; Send to adds the selected paths
     * as arguments, which a running copy receives through [SingleInstance].
     * Returns an error message, or null on success.
     */
    fun createShortcuts(): String? {
        val jar = appJar
        if (!Platform.isWindows || jar == null) return "Shortcuts are created by the installed app on Windows."
        val appData = System.getenv("APPDATA") ?: return "APPDATA isn't set."
        fun ps(text: String) = psQuote(text)
        // PowerShell expressions for each shortcut's path. The Desktop comes from
        // GetFolderPath because OneDrive often moves it.
        val targets = listOf(
            ps(File(appData, "Microsoft\\Windows\\Start Menu\\Programs\\Tellora.lnk").absolutePath) to "Your Android phone on this PC",
            "(Join-Path ([Environment]::GetFolderPath('Desktop')) 'Tellora.lnk')" to "Your Android phone on this PC",
            ps(File(appData, "Microsoft\\Windows\\SendTo\\Tellora.lnk").absolutePath) to "Send to your phone with Tellora",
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
        return runPowerShell(script, "create the shortcuts")
    }

    // MARK: Mark of the Web

    /** The unpacked folder: <root>\Tellora.cmd, <root>\app\Tellora.jar, <root>\runtime. */
    val installRoot: File?
        get() = appJar?.parentFile?.parentFile

    /**
     * Files extracted from a downloaded zip carry the Mark of the Web (a
     * Zone.Identifier stream), so SmartScreen / Smart App Control checks the
     * launcher and javaw.exe on every start. Removes it from the whole install
     * folder, then checks that no file still has it. Returns an error message,
     * or null on success.
     */
    fun unblockInstallFolder(root: File): String? {
        if (!Platform.isWindows) return "Only needed on Windows."
        return runPowerShell(unblockScript(root.absolutePath), "unblock the Tellora folder")
    }

    /** The PowerShell for [unblockInstallFolder]. */
    internal fun unblockScript(root: String): String = buildString {
        appendLine("\$root = ${psQuote(root)}")
        appendLine("Get-ChildItem -LiteralPath \$root -Recurse -Force | Unblock-File -ErrorAction SilentlyContinue")
        appendLine("Unblock-File -LiteralPath \$root -ErrorAction SilentlyContinue")
        // Anything still marked? Then report it, so the next start tries again.
        appendLine("\$left = @(Get-ChildItem -LiteralPath \$root -Recurse -Force -File | Where-Object {")
        appendLine("    Get-Item -LiteralPath \$_.FullName -Stream Zone.Identifier -ErrorAction SilentlyContinue })")
        appendLine("if (\$left.Count -gt 0) {")
        appendLine("    [Console]::Out.WriteLine(\"Still marked: \" + \$left.Count + \" file(s), e.g. \" + \$left[0].FullName)")
        appendLine("    exit 1")
        appendLine("}")
    }

    /** A PowerShell single-quoted string. */
    internal fun psQuote(text: String) = "'" + text.replace("'", "''") + "'"

    /**
     * Runs a script with -EncodedCommand (UTF-16LE base64), which avoids every
     * quoting problem. Returns an error message ("Couldn't [what]: …"), or null.
     */
    internal fun runPowerShell(script: String, what: String): String? = try {
        val process = ProcessBuilder(powerShellCommand(script))
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor() == 0) null else {
            Log.e(TAG, "PowerShell couldn't $what: $output")
            "Couldn't $what: ${output.lines().firstOrNull { it.isNotBlank() } ?: "unknown error"}"
        }
    } catch (e: Exception) {
        Log.e(TAG, "Couldn't run PowerShell to $what", e)
        "Couldn't $what: ${e.message}"
    }

    /** powershell.exe (Windows PowerShell 5.1, which has WinRT) running [script] hidden. */
    internal fun powerShellCommand(script: String): List<String> = listOf(
        "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
        "-EncodedCommand", Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE)),
    )

    // MARK: Toast clicks

    /**
     * Registers the tellora-pc: URL protocol (HKCU\Software\Classes\tellora-pc),
     * which toasts use as their launch target: clicking a banner starts
     * javaw with --open, and a running copy just shows its window
     * ([SingleInstance]). This needs no COM activator. Returns the URI to
     * put in toasts, or null when it couldn't be registered.
     */
    fun registerToastProtocol(): String? {
        val jar = appJar
        if (!isPackaged || jar == null) return null
        return try {
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, PROTOCOL_KEY)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, PROTOCOL_KEY, "", "URL:Tellora")
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, PROTOCOL_KEY, "URL Protocol", "")
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, "$PROTOCOL_KEY\\shell\\open\\command")
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, "$PROTOCOL_KEY\\shell\\open\\command", "",
                protocolCommand(javaw.absolutePath, jar.absolutePath))
            "$TOAST_PROTOCOL:open"
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't register the $TOAST_PROTOCOL: protocol; clicking a banner will only dismiss it", e)
            null
        }
    }

    /** The command a toast click runs. No %1: the URI itself carries nothing we need. */
    internal fun protocolCommand(javaw: String, jar: String) = "\"$javaw\" -jar \"$jar\" --open"

    const val TOAST_PROTOCOL = "tellora-pc"
    private const val PROTOCOL_KEY = "Software\\Classes\\$TOAST_PROTOCOL"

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
