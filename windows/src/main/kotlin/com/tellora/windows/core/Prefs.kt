package com.tellora.windows.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

/** Everything Tellora remembers between runs, except pairing keys. Saved as settings.json. */
@Serializable
data class PrefsData(
    /** This PC's stable id, sent in `hello` and in the pairing QR code. */
    val deviceId: String = UUID.randomUUID().toString().uppercase(),
    val pairedDevices: List<PairedDevice> = emptyList(),
    /** Show toasts for new phone notifications. */
    val bannersEnabled: Boolean = true,
    /** Toasts when the phone's battery is low or full. */
    val batteryAlerts: Boolean = true,
    /** Apps whose notifications the PC hides (package names). */
    val mutedApps: Set<String> = emptySet(),
    /** Every app that has sent a notification: package name → app name. */
    val knownApps: Map<String, String> = emptyMap(),
    val callPanelEnabled: Boolean = true,
    val clipboardAutoSend: Boolean = true,
    /** Closing the window keeps Tellora running in the notification area. */
    val keepInTray: Boolean = true,
    /** The address put in the QR code when the user picked one; null = automatic. */
    val preferredHost: String? = null,
    /** Start Menu and Send To shortcuts were created once (Windows). */
    val shortcutsCreated: Boolean = false,
    /** The install folder whose Mark of the Web was removed (Windows); null = not yet. */
    val unblockedPath: String? = null,
)

/** A phone this PC has paired with. Its key lives in the [SecretStore]. */
@Serializable
data class PairedDevice(
    /** The phone's deviceId. */
    val id: String,
    val name: String,
    val model: String,
    /** Epoch ms. */
    val pairedAt: Long,
    val lastSeen: Long? = null,
)

class Prefs(private val file: File) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<PrefsData> = _state.asStateFlow()
    val value: PrefsData get() = _state.value

    init {
        if (!file.exists()) save(_state.value)   // keeps the new deviceId
    }

    fun update(change: (PrefsData) -> PrefsData) {
        _state.update(change)
        save(_state.value)
    }

    private fun load(): PrefsData = try {
        if (file.exists()) WireJson.decodeFromString(PrefsData.serializer(), file.readText()) else PrefsData()
    } catch (e: Exception) {
        Log.e("Prefs", "Couldn't read ${file.name}; starting fresh", e)
        file.renameTo(File(file.parentFile, file.name + ".broken"))
        PrefsData()
    }

    @Synchronized
    private fun save(data: PrefsData) {
        try {
            file.parentFile?.mkdirs()
            // Write then rename, so a crash never leaves half a file.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(PrettyJson.encodeToString(PrefsData.serializer(), data))
            replaceFile(tmp, file)
        } catch (e: Exception) {
            Log.e("Prefs", "Couldn't save settings", e)
        }
    }

    private companion object {
        val PrettyJson = kotlinx.serialization.json.Json(WireJson) { prettyPrint = true }
    }
}
