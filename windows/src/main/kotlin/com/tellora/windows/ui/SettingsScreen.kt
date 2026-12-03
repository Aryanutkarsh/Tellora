package com.tellora.windows.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tellora.windows.core.Platform
import com.tellora.windows.core.ProtocolInfo
import com.tellora.windows.platform.WindowsIntegration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: AppState) {
    val core = app.core
    val prefs by core.prefs.state.collectAsState()
    val state by core.connection.state.collectAsState()
    val devices by core.pairing.devices.collectAsState(core.pairing.deviceList)
    val activity by core.connection.activity.collectAsState()
    val addresses = rememberAddresses()
    val scope = rememberCoroutineScope()

    var startAtLogin by remember { mutableStateOf(false) }
    var startAtLoginError by remember { mutableStateOf<String?>(null) }
    var shortcutMessage by remember { mutableStateOf<String?>(null) }
    var testBannerSent by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { startAtLogin = withContext(Dispatchers.IO) { WindowsIntegration.isStartAtLoginEnabled() } }

    Screen("Settings") {
        Group("General") {
            ToggleRow("Open Tellora when you sign in to Windows", startAtLogin) { enabled ->
                scope.launch {
                    val error = withContext(Dispatchers.IO) { WindowsIntegration.setStartAtLogin(enabled) }
                    startAtLoginError = error
                    startAtLogin = withContext(Dispatchers.IO) { WindowsIntegration.isStartAtLoginEnabled() }
                }
            }
            startAtLoginError?.let { Secondary(it, small = true, color = NbColors.red) }
            ToggleRow("Keep running in the tray", prefs.keepInTray) { v -> core.prefs.update { it.copy(keepInTray = v) } }
            Secondary("With the tray icon, Tellora keeps running when you close its window. Right-click the icon to quit.", small = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Explorer “Send to” menu", Modifier.weight(1f))
                OutlinedButton(onClick = {
                    scope.launch {
                        val error = withContext(Dispatchers.IO) { WindowsIntegration.createShortcuts() }
                        if (error == null) core.prefs.update { it.copy(shortcutsCreated = true) }
                        shortcutMessage = error ?: "Added. Right-click files → Send to → Tellora."
                    }
                }) { Text("Add to Send To menu again") }
            }
            shortcutMessage?.let { Secondary(it, small = true) }
        }

        Group("Connection") {
            Labeled("Status", state.title)
            Labeled("This PC", addresses.preferred(prefs.preferredHost)?.let { "${it.address}, port ${core.port}" } ?: "Not on a network")
            Labeled("Computer name", Platform.computerName)
            Labeled("Paired phones", "${devices.size}")
            OutlinedButton(onClick = { core.connection.restart() }) { Text("Restart Connection") }
            Secondary("If the phone can't find this PC, make sure Windows Firewall allows Tellora (Java) on both private and public networks.", small = true)
        }

        Group("Notifications") {
            ToggleRow("Show banners for phone notifications", prefs.bannersEnabled) { core.notifications.setBannersEnabled(it) }
            ToggleRow("Alert when the phone's battery is low or full", prefs.batteryAlerts) { core.notifications.setBatteryAlerts(it) }
            Secondary("Choose which apps show on the PC under Notifications → Apps.", small = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Check that banners appear", Modifier.weight(1f))
                OutlinedButton(onClick = {
                    core.notifications.showBanner("Test banner", "Banners from your phone will look like this.")
                    testBannerSent = true
                }) { Text("Send test banner") }
            }
            if (testBannerSent) {
                Secondary("Sent. Nothing appeared? In Windows Settings → System → Notifications, turn on notifications and Tellora, and turn off Do not disturb.", small = true)
            }
        }

        Group("CallBridge") {
            ToggleRow("Show the floating call panel", prefs.callPanelEnabled) { core.calls.setPanelEnabled(it) }
            Secondary("Missed calls appear as banners when notification banners are on.", small = true)
        }

        Group("Clipboard") {
            ToggleRow("Send PC clipboard to phone automatically", prefs.clipboardAutoSend) { core.clipboard.setAutoSend(it) }
        }

        Group("File Transfer") {
            Labeled("Received files", "Downloads › Tellora")
            OutlinedButton(onClick = { WindowsIntegration.openFolder(core.paths.downloadsDir) }) { Text("Open Folder") }
        }

        Group("About") {
            Labeled("Version", Platform.APP_VERSION)
            Labeled("Protocol", "v${ProtocolInfo.VERSION}, encrypted (AES-256-GCM)")
            Secondary("Tellora connects your Android phone to your PC over your local Wi-Fi or the phone's hotspot. Nothing goes through the internet or a cloud service.", small = true)
            OutlinedButton(onClick = { WindowsIntegration.openFolder(core.paths.dataDir) }) { Text("Open Log Folder") }
        }

        if (activity.isNotEmpty()) {
            Group("Recent activity") {
                for (entry in activity.takeLast(8).reversed()) {
                    Secondary("${formatTime(entry.time)}  ${entry.text}", small = true)
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Panel { Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Labeled(label: String, value: String) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(label, Modifier.weight(1f))
            Secondary(value)
        }
        HorizontalDivider(Modifier.padding(top = 6.dp))
    }
}
