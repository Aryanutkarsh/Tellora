package com.notifybridge.windows.core

import java.io.File
import java.net.InetAddress
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Facts about this computer and where NotifyBridge keeps its files. */
object Platform {
    const val APP_VERSION = "1.0.10"

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /** The computer name shown on the phone: COMPUTERNAME on Windows, else the host name. */
    val computerName: String by lazy {
        System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
            ?: System.getenv("HOSTNAME")?.takeIf { it.isNotBlank() }
            ?: runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "PC"
    }

    /** "Windows 11" and so on; the phone shows it as the model. */
    val model: String = System.getProperty("os.name").orEmpty().ifBlank { "PC" }

    /**
     * The port to serve on. Always 8765 for real use (the phone only scans
     * that port). `NB_PORT` / `-Dnb.port` exist for development, so a test copy
     * can run next to the real Mac app.
     */
    val port: Int by lazy {
        (System.getProperty("nb.port") ?: System.getenv("NB_PORT"))?.toIntOrNull() ?: ProtocolInfo.PORT
    }

    /** Loopback port for the single-instance check and Explorer "Send to". */
    val instancePort: Int by lazy {
        (System.getProperty("nb.instancePort") ?: System.getenv("NB_INSTANCE_PORT"))?.toIntOrNull() ?: 8766
    }
}

/** Where settings, keys and partial downloads live, and where received files go. */
data class AppPaths(val dataDir: File, val downloadsDir: File) {
    val partialDir: File get() = File(dataDir, "Partial")

    companion object {
        /**
         * Windows: %APPDATA%\NotifyBridge and %USERPROFILE%\Downloads\NotifyBridge.
         * Elsewhere (development on a Mac): separate folders, so a dev copy never
         * touches the real Mac app's data or downloads.
         */
        fun default(): AppPaths {
            val home = File(System.getProperty("user.home"))
            val override = System.getProperty("nb.dataDir") ?: System.getenv("NB_DATA_DIR")
            return if (Platform.isWindows) {
                val appData = System.getenv("APPDATA")?.let(::File) ?: File(home, "AppData/Roaming")
                val profile = System.getenv("USERPROFILE")?.let(::File) ?: home
                AppPaths(override?.let(::File) ?: File(appData, "NotifyBridge"), File(profile, "Downloads/NotifyBridge"))
            } else {
                AppPaths(
                    override?.let(::File) ?: File(home, "Library/Application Support/NotifyBridge-Windows-dev"),
                    File(home, "Downloads/NotifyBridge-Windows-dev"),
                )
            }
        }
    }
}

/** A tiny logger: stderr, plus a log file in the data folder (javaw has no console). */
object Log {
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    @Volatile private var file: File? = null

    fun toFile(file: File) {
        bestEffort {
            file.parentFile?.mkdirs()
            // Keep the log small: start over when it gets big.
            if (file.length() > 2_000_000) file.delete()
            this.file = file
        }
    }

    fun i(tag: String, message: String) = write("I", tag, message)
    fun w(tag: String, message: String) = write("W", tag, message)
    fun e(tag: String, message: String, error: Throwable? = null) =
        write("E", tag, message + (error?.let { ": ${it.javaClass.simpleName}: ${it.message}" } ?: ""))

    @Synchronized
    private fun write(level: String, tag: String, message: String) {
        val line = "${LocalDateTime.now().format(format)} $level/$tag: $message"
        System.err.println(line)
        file?.let { bestEffort { it.appendText(line + System.lineSeparator()) } }
    }
}

/**
 * Runs [block] and ignores any failure, for best-effort work such as error
 * replies to a connection that may already be gone, or closing files.
 * Cancellation still propagates.
 */
inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // ignored on purpose
    }
}
