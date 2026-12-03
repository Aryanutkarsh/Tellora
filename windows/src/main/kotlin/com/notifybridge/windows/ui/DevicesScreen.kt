package com.notifybridge.windows.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.PhonelinkErase
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.notifybridge.windows.core.NetworkAddress
import com.notifybridge.windows.core.PairedDevice
import com.notifybridge.windows.core.PairingOffer
import kotlinx.coroutines.delay

@Composable
fun DevicesScreen(app: AppState) {
    val core = app.core
    val devices by core.pairing.devices.collectAsState(core.pairing.deviceList)
    val state by core.connection.state.collectAsState()
    val phone by core.connection.phone.collectAsState()
    val prefs by core.prefs.state.collectAsState()
    val addresses = rememberAddresses()
    var pairing by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<PairedDevice?>(null) }

    Screen(
        "Devices",
        "Phones paired with this PC. Only paired phones can connect.",
        actions = {
            Button(onClick = { pairing = true }) {
                Icon(Icons.Outlined.QrCode2, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Pair Phone")
            }
        },
    ) {
        if (devices.isEmpty()) {
            EmptyState(Icons.Outlined.PhonelinkErase, "No paired phones",
                "Pair your phone by scanning a QR code with the NotifyBridge Android app.") {
                OutlinedButton(onClick = { pairing = true }) { Text("Pair Phone") }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (device in devices) {
                    val connected = state.isConnected && phone?.deviceId == device.id
                    PairedDeviceRow(device, connected, state.host) { toRemove = device }
                }
            }
        }

        // The phone must reach the address in the QR code. If the guess is
        // wrong (several adapters), the user picks the right one here.
        SectionTitle("This PC's address")
        Panel {
            Secondary("The QR code tells the phone where to find this PC. Pick the network the phone is on (its hotspot or your Wi-Fi).")
            Spacer(Modifier.size(10.dp))
            if (addresses.isEmpty()) {
                Secondary("This PC isn't on a network. Join your phone's hotspot or Wi-Fi.", color = NbColors.orange)
            } else {
                val chosen = addresses.preferred(prefs.preferredHost)
                AddressOption("Automatic (${addresses.first().address})", selected = prefs.preferredHost == null ||
                    addresses.none { it.address == prefs.preferredHost }) {
                    core.prefs.update { it.copy(preferredHost = null) }
                }
                for (a in addresses) {
                    AddressOption("${a.address} · ${a.kind.label} · ${a.displayName}",
                        selected = prefs.preferredHost == a.address && chosen?.address == a.address) {
                        core.prefs.update { it.copy(preferredHost = a.address) }
                    }
                }
            }
        }
    }

    if (pairing) PairingDialog(app, addresses) { pairing = false }

    toRemove?.let { device ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text("Remove ${device.name}?") },
            text = { Text("The phone will disconnect and must scan a new QR code to connect again.") },
            confirmButton = {
                Button(
                    onClick = { core.connection.forget(device.id); toRemove = null },
                    colors = ButtonDefaults.buttonColors(containerColor = NbColors.red),
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AddressOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onSelect).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = onSelect)
        Text(label, maxLines = 1)
    }
}

@Composable
private fun PairedDeviceRow(device: PairedDevice, connected: Boolean, host: String?, onRemove: () -> Unit) {
    Panel(padding = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(48.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Smartphone, null) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val parts = buildList {
                    add(device.model)
                    add("Paired ${formatDate(device.pairedAt)}")
                    if (connected && host != null) add(host)
                }
                Secondary(parts.joinToString(" · "), maxLines = 1)
            }
            if (connected) {
                Icon(Icons.Filled.Lock, "Connected and encrypted", Modifier.size(16.dp), tint = NbColors.green)
                Spacer(Modifier.width(4.dp))
                Text("Connected", color = NbColors.green)
            } else device.lastSeen?.let {
                Secondary("Last seen ${relativeTime(it)}", small = true)
            }
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = onRemove) { Text("Remove…") }
        }
    }
}

/** Shows a single-use QR code for the phone to scan. */
@Composable
private fun PairingDialog(app: AppState, addresses: List<NetworkAddress>, onClose: () -> Unit) {
    val core = app.core
    val pairing = core.pairing
    val offer by pairing.offer.collectAsState()
    val lastPaired by pairing.lastPairedDeviceId.collectAsState()
    val devices by pairing.devices.collectAsState(pairing.deviceList)
    val prefs by core.prefs.state.collectAsState()
    val host = addresses.preferred(prefs.preferredHost)?.address

    fun makeOffer() {
        host?.let { pairing.startPairing(it) }
    }

    // A new code when the dialog opens, and when the chosen address changes
    // before pairing; none once it closes.
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(host) {
        if (!opened) pairing.cancelPairing(clearPaired = true)
        if (!opened || pairing.lastPairedDeviceId.value == null) makeOffer()
        opened = true
    }
    DisposableEffect(Unit) { onDispose { pairing.cancelPairing() } }

    val paired = lastPaired?.let { id -> devices.firstOrNull { it.id == id } }
    val current = offer

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            when {
                paired != null -> Button(onClick = onClose) { Text("Done") }
                else -> TextButton(onClick = ::makeOffer, enabled = host != null) { Text("New Code") }
            }
        },
        dismissButton = { if (paired == null) TextButton(onClick = onClose) { Text("Cancel") } },
        title = null,
        text = {
            Column(Modifier.width(380.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when {
                    paired != null -> {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(52.dp), tint = NbColors.green)
                        Text("Paired with ${paired.name}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Secondary("Your phone will connect to this PC automatically, encrypted.")
                    }
                    host == null -> {
                        Icon(Icons.Outlined.WifiOff, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("No network", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Secondary("Join your phone's hotspot or Wi-Fi, then try again.")
                    }
                    current != null && !current.isExpired -> QrCodeContent(current, ::makeOffer)
                    else -> {
                        Text("The code expired.", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = ::makeOffer) { Text("New Code") }
                    }
                }
            }
        },
    )
}

@Composable
private fun QrCodeContent(offer: PairingOffer, onExpired: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(offer) {
        while (System.currentTimeMillis() < offer.expiresAt) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
        onExpired()   // refresh when the code expires
    }
    val matrix = remember(offer) { qrMatrix(offer.url) }
    val remaining = ((offer.expiresAt - now) / 1000).coerceAtLeast(0)

    Text("Pair Your Phone", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Secondary("Open NotifyBridge on your phone, tap Pair with Mac, and scan this code.", modifier = Modifier.fillMaxWidth())
    Box(Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp)) {
        QrImage(matrix, Modifier.size(240.dp))
    }
    Secondary("Expires in %d:%02d · %s".format(remaining / 60, remaining % 60, offer.host), small = true)
    Text("The code contains a one-time key. Don't share it.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), textAlign = TextAlign.Center)
}

private fun qrMatrix(text: String): BitMatrix =
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 0,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    ))

/** Draws the code as crisp black squares (no image scaling blur). */
@Composable
private fun QrImage(matrix: BitMatrix, modifier: Modifier) {
    Canvas(modifier) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
