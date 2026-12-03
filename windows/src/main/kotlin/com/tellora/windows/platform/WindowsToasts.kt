package com.tellora.windows.platform

import com.tellora.windows.core.Log
import com.tellora.windows.core.Platform
import com.tellora.windows.core.bestEffort
import com.tellora.windows.core.services.Banner
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.BufferedWriter
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** The toast XML (ToastGeneric template). Pure, so it's unit-tested on any OS. */
object ToastXml {
    /**
     * Escapes text for XML content and attribute values. Also drops characters
     * XML 1.0 doesn't allow at all (most control characters, lone surrogates),
     * because LoadXml rejects the whole toast for one of them.
     */
    fun escape(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c == '\t' || c == '\n' || c == '\r' -> append(c)
                c < ' ' || c == '\uFFFE' || c == '\uFFFF' -> {}
                c.isHighSurrogate() -> {
                    if (i + 1 < text.length && text[i + 1].isLowSurrogate()) { append(c); append(text[i + 1]); i++ }
                }
                c.isLowSurrogate() -> {}
                else -> append(c)
            }
            i++
        }
    }

    /** file:///C:/path/to/icon.png for an image's src. */
    fun fileUri(file: File): String = file.toURI().toASCIIString().replaceFirst(Regex("^file:/+"), "file:///")

    /**
     * [logo] is an image URI shown as the app logo; [launch] a protocol URI
     * opened when the toast is clicked (null: clicking only dismisses it).
     */
    fun build(title: String, body: String, logo: String? = null, launch: String? = null): String = buildString {
        append("<toast")
        if (launch != null) append(" activationType=\"protocol\" launch=\"").append(escape(launch)).append('"')
        append("><visual><binding template=\"ToastGeneric\">")
        if (logo != null) append("<image placement=\"appLogoOverride\" src=\"").append(escape(logo)).append("\"/>")
        append("<text>").append(escape(title.take(MAX_TITLE))).append("</text>")
        if (body.isNotBlank()) append("<text>").append(escape(body.take(MAX_BODY))).append("</text>")
        append("</binding></visual></toast>")
    }

    private const val MAX_TITLE = 200
    private const val MAX_BODY = 1000
}

/**
 * The AppUserModelID that toasts are shown under. Unpackaged apps register it
 * in HKCU\Software\Classes\AppUserModelId\<id>, with the name and icon that
 * Windows shows on the toast and in Settings → System → Notifications.
 */
object AumidRegistration {
    const val AUMID = "Tellora"
    const val KEY_PATH = "Software\\Classes\\AppUserModelId\\$AUMID"

    /** The registry values under [KEY_PATH]. */
    fun values(iconPath: String?): Map<String, String> = buildMap {
        put("DisplayName", "Tellora")
        if (iconPath != null) put("IconUri", iconPath)
    }

    /** Writes the key with JNA (like the Run key). Returns false if it failed. */
    fun register(iconPath: String?): Boolean = try {
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, KEY_PATH)
        for ((name, value) in values(iconPath)) {
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY_PATH, name, value)
        }
        true
    } catch (e: Exception) {
        Log.e("Toasts", "Couldn't register the AppUserModelId", e)
        false
    }
}

/**
 * Shows real Windows toasts through one long-lived, hidden Windows PowerShell
 * process. It loads the WinRT toast API once, then reads one line per toast
 * from stdin ("<seq> <tag> <base64 UTF-8 toast XML>") and answers "ok <seq>"
 * or "error <seq> <message>". Starting PowerShell per banner would take about
 * a second each time.
 *
 * Anything that can't be shown as a toast goes to [fallback] (the tray
 * balloon): PowerShell missing, the WinRT API failing, or the process dying.
 * The process is restarted on the next banner; after [MAX_FAILURES] failed
 * starts in a row it gives up and only uses the fallback.
 */
class ToastHost(private val dataDir: File, private val fallback: (Banner) -> Unit) {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "toasts").apply { isDaemon = true } }
    private val pending = ConcurrentHashMap<Long, Banner>()
    private val seq = AtomicLong()
    private val iconDir = File(dataDir, "toast-icons")

    // Only touched on the executor thread.
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var appIcon: File? = null
    private var launchUri: String? = null
    private var registered = false

    @Volatile private var failures = 0
    @Volatile private var gaveUp = false

    init {
        executor.execute { setUp() }
    }

    fun show(banner: Banner) {
        // Rejected once closed (the app is quitting): the tray is gone too.
        runCatching { executor.execute { deliver(banner) } }
    }

    fun close() {
        executor.execute {
            bestEffort { writer?.close() }
            process?.let { p -> if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroy() }
            process = null
            writer = null
        }
        executor.shutdown()
    }

    private fun setUp() {
        appIcon = copyAppIcon()
        registered = AumidRegistration.register(appIcon?.absolutePath)
        launchUri = WindowsIntegration.registerToastProtocol()
        // Phone icons from earlier runs.
        bestEffort { iconDir.listFiles()?.forEach { it.delete() } }
        Log.i(TAG, "AppUserModelId ${if (registered) "registered" else "not registered"}, click opens the app: ${launchUri != null}")
        if (registered) ensureRunning()
    }

    private fun deliver(banner: Banner) {
        if (gaveUp || !registered) return fallback(banner)
        val out = ensureRunning() ?: return fallback(banner)
        val id = seq.incrementAndGet()
        try {
            val logo = phoneIcon(banner.icon) ?: appIcon
            val xml = ToastXml.build(banner.title, banner.body, logo?.let(ToastXml::fileUri), launchUri)
            val encoded = Base64.getEncoder().encodeToString(xml.toByteArray(Charsets.UTF_8))
            pending[id] = banner
            out.write("$id ${tag(banner.id)} $encoded\n")
            out.flush()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't hand the toast to PowerShell: $e")
            stop()
            pending.remove(id)?.let(fallback)
        }
    }

    private fun ensureRunning(): BufferedWriter? {
        process?.takeIf { it.isAlive }?.let { return writer }
        if (gaveUp) return null
        return try {
            val p = ProcessBuilder(WindowsIntegration.powerShellCommand(SCRIPT)).redirectErrorStream(true).start()
            process = p
            writer = p.outputStream.bufferedWriter(Charsets.US_ASCII)
            thread(name = "toasts-reader", isDaemon = true) { readReplies(p) }
            writer
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't start PowerShell for toasts; using tray balloons", e)
            failed()
            null
        }
    }

    private fun readReplies(p: Process) {
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                when {
                    line == "ready" -> Log.i(TAG, "Toast host ready")
                    line.startsWith("ok ") -> {
                        failures = 0
                        pending.remove(line.removePrefix("ok ").trim().toLongOrNull())
                    }
                    line.startsWith("error ") -> {
                        val rest = line.removePrefix("error ")
                        val id = rest.substringBefore(' ').toLongOrNull()
                        Log.w(TAG, "Toast failed: ${rest.substringAfter(' ')}")
                        id?.let { pending.remove(it) }?.let(fallback)
                    }
                    line.startsWith("fatal ") -> Log.e(TAG, "Toasts unavailable: ${line.removePrefix("fatal ")}")
                    line.isNotBlank() -> Log.w(TAG, "PowerShell: $line")
                }
            }
        } catch (e: Exception) {
            // The stream closes when the process ends.
        }
        val code = runCatching { p.waitFor() }.getOrNull()
        Log.w(TAG, "Toast host ended (exit code $code)")
        val cleanUp = Runnable {
            if (process === p) {
                process = null
                writer = null
            }
            failed()
            // Whatever it hadn't confirmed goes to the tray instead.
            val lost = pending.keys.toList().mapNotNull { pending.remove(it) }
            lost.forEach(fallback)
        }
        // After close() the executor is shut down; nothing is left to do then.
        runCatching { executor.execute(cleanUp) }
    }

    private fun failed() {
        failures++
        if (failures >= MAX_FAILURES && !gaveUp) {
            gaveUp = true
            Log.e(TAG, "Giving up on Windows toasts after $failures failures; using tray balloons")
        }
    }

    private fun stop() {
        bestEffort { writer?.close() }
        process?.destroy()
        process = null
        writer = null
    }

    /** The app icon in the data folder, for the AUMID's IconUri and as the default logo. */
    private fun copyAppIcon(): File? = try {
        val bytes = ToastHost::class.java.getResourceAsStream("/icon.png")?.use { it.readBytes() }
        bytes?.let {
            val file = File(dataDir, "tellora.png")
            if (!file.isFile || !file.readBytes().contentEquals(it)) {
                dataDir.mkdirs()
                file.writeBytes(it)
            }
            file
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't copy the app icon: $e")
        null
    }

    /** The phone's base64 PNG as a temp file (one per distinct icon). */
    private fun phoneIcon(base64: String?): File? {
        if (base64.isNullOrBlank()) return null
        return try {
            val bytes = Base64.getMimeDecoder().decode(base64)
            if (bytes.isEmpty()) return null
            val file = File(iconDir, hash(bytes) + ".png")
            if (!file.isFile) {
                iconDir.mkdirs()
                file.writeBytes(bytes)
            }
            file
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "Toasts"
        private const val MAX_FAILURES = 3

        /**
         * Same tag (≤ 16 characters, so it works on every Windows 10) for the
         * same banner id, so an updated phone notification replaces its toast.
         */
        fun tag(id: String): String = hash(id.toByteArray(Charsets.UTF_8)).take(16)

        private fun hash(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** The host script. Windows PowerShell 5.1 (powershell.exe) has WinRT; pwsh 7 doesn't. */
        val SCRIPT = """
            ${'$'}ErrorActionPreference = 'Stop'
            try {
                [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
                [Windows.UI.Notifications.ToastNotification, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
                [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
                ${'$'}notifier = [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('${AumidRegistration.AUMID}')
            } catch {
                [Console]::Out.WriteLine('fatal ' + ${'$'}_.Exception.Message)
                [Console]::Out.Flush()
                exit 1
            }
            [Console]::Out.WriteLine('ready')
            [Console]::Out.Flush()
            while ((${'$'}line = [Console]::In.ReadLine()) -ne ${'$'}null) {
                ${'$'}parts = ${'$'}line.Split(' ', 3)
                if (${'$'}parts.Length -lt 3) { continue }
                try {
                    ${'$'}xml = New-Object Windows.Data.Xml.Dom.XmlDocument
                    ${'$'}xml.LoadXml([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(${'$'}parts[2])))
                    ${'$'}toast = New-Object Windows.UI.Notifications.ToastNotification ${'$'}xml
                    ${'$'}toast.Tag = ${'$'}parts[1]
                    ${'$'}toast.Group = 'tellora'
                    ${'$'}notifier.Show(${'$'}toast)
                    [Console]::Out.WriteLine('ok ' + ${'$'}parts[0])
                } catch {
                    [Console]::Out.WriteLine('error ' + ${'$'}parts[0] + ' ' + (${'$'}_.Exception.Message -replace '\s+', ' '))
                }
                [Console]::Out.Flush()
            }
        """.trimIndent()
    }
}

/** Whether real toasts can be tried here: Windows only. */
val toastsSupported: Boolean get() = Platform.isWindows
