package com.notifybridge.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.notifybridge.android.calls.CallMonitor
import com.notifybridge.android.clipboard.ClipboardSync
import com.notifybridge.android.clipboard.ClipboardWatcher
import com.notifybridge.android.files.FileTransfers
import com.notifybridge.android.findphone.FindPhone
import com.notifybridge.android.files.FileTransfers.isFinished
import com.notifybridge.android.networking.BridgeClient
import com.notifybridge.android.networking.Protocol
import com.notifybridge.android.pairing.PairedMac
import com.notifybridge.android.pairing.PairingOffer
import com.notifybridge.android.pairing.PairingStore
import com.notifybridge.android.ui.Card
import com.notifybridge.android.ui.NB
import com.notifybridge.android.ui.SectionTitle
import com.notifybridge.android.ui.StatusDot

class MainActivity : ComponentActivity() {

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Start the bridge whatever the user chose; the setup card shows what's missing.
        startBridge()
        BridgeClient.sendIfConnected(Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PairingStore.init(this)

        val missing = BridgeClient.requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionRequest.launch(missing.toTypedArray()) else startBridge()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = NB.Background,
                    surface = NB.Card,
                    primary = NB.Accent,
                    secondaryContainer = NB.Divider,
                    onSecondaryContainer = NB.Text,
                )
            ) {
                NotifyBridgeApp()
            }
        }
    }

    /** Found it: opening NotifyBridge stops a "Ring Phone". */
    override fun onResume() {
        super.onResume()
        if (FindPhone.isRinging) FindPhone.stop()
    }

    /** Leaving the app is the moment to check the clipboard watcher can see copies. */
    override fun onStop() {
        super.onStop()
        ClipboardWatcher.probe(this)
    }

    /** While the app is open it may read the clipboard: send anything new to the Mac. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val text = ClipboardSync.readClipboard(this) ?: return
        val result = ClipboardSync.send(text, onlyIfNew = true)
        if (result == "Sent to Mac") Toast.makeText(this, "Clipboard sent to Mac", Toast.LENGTH_SHORT).show()
    }

    private fun startBridge() {
        ContextCompat.startForegroundService(this, Intent(this, BridgeService::class.java))
    }
}

/** Opens Google's QR scanner (no camera permission needed) and starts pairing. */
fun scanPairingCode(context: Context) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { barcode ->
            val offer = barcode.rawValue?.let(PairingOffer::parse)
            if (offer == null) {
                Toast.makeText(context, "That isn't a NotifyBridge pairing code.", Toast.LENGTH_LONG).show()
            } else {
                PairingStore.setPending(offer)
                BridgeClient.restart()
                Toast.makeText(context, "Pairing with ${offer.name}…", Toast.LENGTH_SHORT).show()
            }
        }
        .addOnFailureListener { e ->
            Toast.makeText(context, "Couldn't scan: ${e.message}", Toast.LENGTH_LONG).show()
        }
}

private enum class Screen { Home, Settings }

@Composable
fun NotifyBridgeApp() {
    var screen by remember { mutableStateOf(Screen.Home) }
    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

    Surface(color = NB.Background, modifier = Modifier.fillMaxSize()) {
        AnimatedContent(targetState = screen, label = "screen") { current ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (current) {
                    Screen.Home -> HomeScreen(openSettings = { screen = Screen.Settings })
                    Screen.Settings -> SettingsScreen(back = { screen = Screen.Home })
                }
            }
        }
    }
}

// MARK: - Home

@Composable
private fun HomeScreen(openSettings: () -> Unit) {
    val bridge by BridgeClient.state.collectAsState()
    val paired by PairingStore.paired.collectAsState()
    val transfers by FileTransfers.transfers.collectAsState()
    val setup = rememberSetupState()

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("NotifyBridge", color = NB.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        TextButton(onClick = openSettings) { Text("Settings", color = NB.Muted) }
    }

    ConnectionCard(bridge, paired)
    SetupCard(setup)

    if (bridge is BridgeClient.State.Connected) {
        QuickActions()
        Text(
            "Notifications, calls and copied text from this phone show up on your Mac automatically.",
            color = NB.Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    if (transfers.isNotEmpty()) TransfersCard(transfers)
}

@Composable
private fun ConnectionCard(bridge: BridgeClient.State, paired: PairedMac?) {
    val context = LocalContext.current
    val (title, color) = when (bridge) {
        is BridgeClient.State.Connected -> "Connected" to NB.Good
        is BridgeClient.State.Connecting -> (if (bridge.pairing) "Pairing…" else "Connecting…") to NB.Warn
        BridgeClient.State.Searching -> "Looking for your Mac…" to NB.Warn
        is BridgeClient.State.Reconnecting -> "Reconnecting…" to NB.Warn
        is BridgeClient.State.Waiting -> "Not connected" to NB.Bad
        is BridgeClient.State.NotPaired -> "Not paired" to NB.Muted
        BridgeClient.State.Stopped -> "Stopped" to NB.Muted
    }
    val detail = when (bridge) {
        is BridgeClient.State.Connected -> "${bridge.macName}\nEncrypted · ${bridge.host}"
        is BridgeClient.State.Waiting -> listOfNotNull(paired?.name, bridge.reason).joinToString("\n")
        is BridgeClient.State.Reconnecting -> listOfNotNull(paired?.name, bridge.reason).joinToString("\n")
        is BridgeClient.State.NotPaired -> bridge.reason ?: "Pair once and it reconnects by itself."
        else -> paired?.name ?: ""
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color)
            Spacer(Modifier.width(10.dp))
            Text(title, color = NB.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        if (detail.isNotBlank()) Text(detail, color = NB.Muted, fontSize = 14.sp, lineHeight = 20.sp)
        if (paired == null && bridge !is BridgeClient.State.Connecting) {
            Button(onClick = { scanPairingCode(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Pair with Mac")
            }
            Text("On the Mac: NotifyBridge → Devices → Pair Phone, then scan the code.", color = NB.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun QuickActions() {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            // Keep read access while the transfer runs (and resumes).
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        FileTransfers.enqueue(uris)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f).height(52.dp)) {
            Text("Send files")
        }
        FilledTonalButton(
            onClick = {
                val text = ClipboardSync.readClipboard(context)
                Toast.makeText(context, if (text != null) ClipboardSync.send(text) else "The clipboard is empty.", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.weight(1f).height(52.dp)
        ) {
            Text("Send clipboard")
        }
    }
}

@Composable
private fun TransfersCard(transfers: List<FileTransfers.Transfer>) {
    val context = LocalContext.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Transfers", color = NB.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (transfers.any { it.status.isFinished }) {
                TextButton(onClick = { FileTransfers.clearFinished() }) { Text("Clear", color = NB.Muted) }
            }
        }
        transfers.take(6).forEach { t ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (t.toMac) "↑" else "↓", color = if (t.toMac) NB.Accent else NB.Good, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(t.name, color = NB.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.weight(1f))
                    if (!t.status.isFinished) {
                        TextButton(onClick = { FileTransfers.cancel(t.id) }) { Text("Cancel", color = NB.Muted, fontSize = 12.sp) }
                    }
                }
                if (!t.status.isFinished && t.status != FileTransfers.Status.Queued) {
                    LinearProgressIndicator(progress = { t.fraction }, modifier = Modifier.fillMaxWidth())
                }
                Text(transferStatus(context, t), color = NB.Muted, fontSize = 12.sp)
            }
        }
    }
}

private fun transferStatus(context: Context, t: FileTransfers.Transfer): String {
    val size = Formatter.formatShortFileSize(context, t.size)
    val done = Formatter.formatShortFileSize(context, t.transferred)
    return when (val s = t.status) {
        FileTransfers.Status.Queued -> "$size · waiting"
        FileTransfers.Status.Preparing -> "$size · preparing…"
        FileTransfers.Status.Transferring -> "$done of $size"
        FileTransfers.Status.Verifying -> "$size · checking…"
        FileTransfers.Status.Completed -> "$size · ${if (t.toMac) "sent" else "saved to Download/NotifyBridge"}"
        FileTransfers.Status.Cancelled -> "Cancelled"
        is FileTransfers.Status.Waiting -> "$done of $size · ${s.reason}"
        is FileTransfers.Status.Failed -> "Failed: ${s.reason}"
    }
}

// MARK: - Settings

@Composable
private fun SettingsScreen(back: () -> Unit) {
    val context = LocalContext.current
    val bridge by BridgeClient.state.collectAsState()
    val paired by PairingStore.paired.collectAsState()
    val logAccess by ClipboardWatcher.logAccess.collectAsState()
    val setup = rememberSetupState()
    var confirmForget by remember { mutableStateOf(false) }

    TextButton(onClick = back, contentPadding = PaddingValues(start = 0.dp, end = 12.dp)) {
        Text("‹ Back", color = NB.Accent, fontSize = 16.sp)
    }
    Text("Settings", color = NB.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)

    SectionTitle("Mac")
    Card {
        val mac = paired
        if (mac == null) {
            Text("No Mac paired", color = NB.Text, fontSize = 16.sp)
            Button(onClick = { scanPairingCode(context) }, modifier = Modifier.fillMaxWidth()) { Text("Pair with Mac") }
        } else {
            Text(mac.name, color = NB.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (bridge is BridgeClient.State.Connected) "Connected · encrypted" else "Not connected right now",
                color = NB.Muted, fontSize = 13.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { scanPairingCode(context) }) { Text("Pair again") }
                TextButton(onClick = { confirmForget = true }) { Text("Forget this Mac", color = NB.Bad) }
            }
        }
    }

    SectionTitle("Permissions")
    Card { PermissionRows(setup) }

    SectionTitle("Clipboard")
    Card {
        val (mode, explanation) = when {
            setup.readLogs && setup.overlay && logAccess == false ->
                "Paused" to "Android didn't allow NotifyBridge to read device logs, so copies here aren't sent automatically."
            setup.readLogs && setup.overlay ->
                "Automatic both ways" to "Copy on either device, paste on the other."
            setup.readLogs ->
                "Almost automatic" to "Allow \"Display over other apps\" to send copies from this phone automatically."
            else ->
                "Mac → phone automatic" to "From this phone: select text → Send to Mac, or open NotifyBridge. " +
                    "Automatic sending needs a one-time setup from a computer (see the install guide)."
        }
        Text(mode, color = NB.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(explanation, color = NB.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        if (setup.readLogs && setup.overlay && logAccess == false) {
            Button(onClick = { ClipboardWatcher.restart(context) }) { Text("Allow log access") }
        }
        if (setup.readLogs && !setup.overlay) {
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            }) { Text("Allow display over other apps") }
        }
    }

    SectionTitle("About")
    Card {
        Text("NotifyBridge ${appVersion(context)}", color = NB.Text, fontSize = 15.sp)
        Text(
            "Works over your Wi-Fi or this phone's hotspot. Nothing goes through the internet. " +
                "Files from the Mac are saved in Download/NotifyBridge.",
            color = NB.Muted, fontSize = 13.sp, lineHeight = 18.sp
        )
    }
    Spacer(Modifier.height(24.dp))

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget this Mac?") },
            text = { Text("The phone disconnects and you'll need to scan a new QR code to connect again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    PairingStore.forget()
                    BridgeClient.restart()
                }) { Text("Forget", color = NB.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
            containerColor = NB.Card,
        )
    }
}

private fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
