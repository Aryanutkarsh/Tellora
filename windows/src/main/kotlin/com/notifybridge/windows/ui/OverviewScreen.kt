package com.notifybridge.windows.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.notifybridge.windows.core.ConnectionState
import com.notifybridge.windows.core.NetworkAddress
import com.notifybridge.windows.core.NetworkInfo
import com.notifybridge.windows.core.PhoneCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** This PC's addresses, refreshed every 5 s: they change when the PC joins another network. */
@Composable
fun rememberAddresses(): List<NetworkAddress> {
    var addresses by remember { mutableStateOf(emptyList<NetworkAddress>()) }
    LaunchedEffect(Unit) {
        while (true) {
            addresses = withContext(Dispatchers.IO) { NetworkInfo.candidates() }
            delay(5_000)
        }
    }
    return addresses
}

/** The address for the QR code: the user's pick if it's still there, else the best guess. */
fun List<NetworkAddress>.preferred(choice: String?): NetworkAddress? = firstOrNull { it.address == choice } ?: firstOrNull()

@Composable
fun OverviewScreen(app: AppState) {
    val core = app.core
    val prefs by core.prefs.state.collectAsState()
    val addresses = rememberAddresses()
    val address = addresses.preferred(prefs.preferredHost)

    Screen("Overview", "Your phone, on your PC.") {
        PhoneCard(app)

        val notifications by core.notifications.items.collectAsState()
        val access by core.notifications.accessGranted.collectAsState()
        val call by core.calls.current.collectAsState()
        val history by core.calls.history.collectAsState()
        val transfers by core.files.transfers.collectAsState()

        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tile(
                title = "Notifications", icon = Icons.Outlined.Notifications,
                value = when {
                    access == false -> "Access off"
                    notifications.isEmpty() -> "None"
                    else -> "${notifications.size}"
                },
                detail = when {
                    access == false -> "Allow notification access on the phone"
                    notifications.isEmpty() -> "You're all caught up"
                    else -> "Latest: ${notifications.first().appName}"
                },
                tint = if (notifications.isEmpty()) null else NbColors.blue,
                modifier = Modifier.weight(1f),
            ) { app.section = Section.NOTIFICATIONS }

            val missed = history.count { it.call.endedReason == PhoneCall.EndedReason.MISSED }
            Tile(
                title = "CallBridge", icon = Icons.Outlined.Phone,
                value = when (call?.state) {
                    null -> "No call"
                    PhoneCall.State.RINGING -> "Ringing"
                    PhoneCall.State.DIALING -> "Calling…"
                    else -> "On call"
                },
                detail = call?.displayName ?: when (missed) {
                    0 -> "Answer and decline from the PC"
                    1 -> "1 missed call"
                    else -> "$missed missed calls"
                },
                tint = if (call != null) NbColors.green else null,
                modifier = Modifier.weight(1f),
            ) { app.section = Section.CALLS }

            val active = transfers.count { !it.status.isFinished }
            Tile(
                title = "Files", icon = Icons.Outlined.Folder,
                value = when (active) {
                    0 -> "Idle"
                    1 -> "1 transfer"
                    else -> "$active transfers"
                },
                detail = "Drop files to send to the phone",
                tint = null,
                modifier = Modifier.weight(1f),
            ) { app.section = Section.FILES }
        }

        // This PC's address, for troubleshooting. Restart lives in Settings.
        SelectionContainer {
            Secondary(
                if (address != null) "This PC · ${address.address} · port ${core.port}"
                else "This PC isn't on a network. Join your phone's hotspot or Wi-Fi.",
                small = true,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

/** The connected phone: name, connection, battery gauge and network. */
@Composable
private fun PhoneCard(app: AppState) {
    val core = app.core
    val state by core.connection.state.collectAsState()
    val phone by core.connection.phone.collectAsState()
    val since by core.connection.connectedSince.collectAsState()
    val status by core.connection.phoneStatus.collectAsState()
    val devices by core.pairing.devices.collectAsState(core.pairing.deviceList)

    Panel(padding = 20) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(64.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Smartphone, null, Modifier.size(32.dp),
                        tint = if (state.isConnected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(phone?.deviceName ?: devices.firstOrNull()?.name ?: "No phone connected",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ConnectionDot(state)
                    Secondary(statusLine(state, phone?.model, since, devices.isEmpty()), maxLines = 2)
                }
                val failed = state as? ConnectionState.Failed
                if (failed != null) {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(failed) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
                    Secondary("Retrying in ${((failed.retryAt - now) / 1000).coerceAtLeast(0)} s", small = true)
                }
            }
            val s = status
            if (state.isConnected && s != null) {
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RingButton(app)
                    BatteryGauge(s.battery, s.charging, s.plugged == true)
                    s.network?.let { Badge(it) }
                }
            }
        }
    }
}

private fun statusLine(state: ConnectionState, model: String?, since: Long?, noDevices: Boolean): String = when (state) {
    is ConnectionState.Connected -> buildList {
        model?.let(::add)
        add("Connected")
        add("encrypted")
        since?.let { add("since ${formatTime(it)}") }
    }.joinToString(" · ")
    is ConnectionState.Handshaking -> "Connecting…"
    ConnectionState.WaitingForPhone, ConnectionState.Starting ->
        if (noDevices) "No phone paired yet. Pair one in Devices."
        else "Waiting for the phone. Open NotifyBridge on it and join the same network."
    is ConnectionState.Failed -> state.reason
    ConnectionState.Idle -> "Stopped. Restart it in Settings."
}

/** "Ring Phone" / "Stop Ringing", for finding the phone. */
@Composable
fun RingButton(app: AppState) {
    val ringing by app.core.connection.phoneRinging.collectAsState()
    OutlinedButton(
        onClick = { app.core.connection.ringPhone(!ringing) },
        colors = if (ringing) ButtonDefaults.outlinedButtonColors(contentColor = NbColors.red) else ButtonDefaults.outlinedButtonColors(),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        Icon(if (ringing) Icons.AutoMirrored.Outlined.VolumeOff else Icons.Outlined.NotificationsActive, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (ringing) "Stop Ringing" else "Ring Phone")
    }
}

/** A clickable summary that opens its section. */
@Composable
private fun Tile(
    title: String,
    icon: ImageVector,
    value: String,
    detail: String,
    tint: Color?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovering by interaction.collectIsHoveredAsState()
    Surface(
        modifier = modifier.hoverable(interaction).clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (hovering) 0.8f else 0.55f),
    ) {
        Column(Modifier.fillMaxWidth().heightIn(min = 104.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(18.dp), tint = tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Secondary(title, Modifier.weight(1f))
                if (hovering) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Secondary(detail, small = true, maxLines = 2, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}
