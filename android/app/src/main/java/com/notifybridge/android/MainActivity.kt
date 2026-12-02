
package com.notifybridge.android
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import androidx.activity.compose.rememberLauncherForActivityResult
import com.notifybridge.android.calls.CallMonitor
import com.notifybridge.android.clipboard.ClipboardSync
import com.notifybridge.android.clipboard.ClipboardWatcher
import com.notifybridge.android.files.FileTransfers
import com.notifybridge.android.files.FileTransfers.isFinished
import android.net.Uri
import android.provider.Settings
import com.notifybridge.android.networking.BridgeClient
import com.notifybridge.android.networking.Protocol
import com.notifybridge.android.notifications.NotifyListener
import kotlinx.coroutines.delay
import com.notifybridge.android.pairing.PairingOffer
import com.notifybridge.android.pairing.PairingStore

private val Background = Color(0xFF101114)
private val CardColor = Color(0xFF1C1E23)
private val Accent = Color(0xFF79A9FF)
private val Muted = Color(0xFF9A9DA7)

class MainActivity : ComponentActivity() {

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Start the bridge whatever the user chose; it reports what's missing.
        startBridge()
        BridgeClient.sendIfConnected(Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PairingStore.init(this)

        val missing = BridgeClient.requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionRequest.launch(missing.toTypedArray())
        } else {
            startBridge()
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Background,
                    surface = CardColor,
                    primary = Accent
                )
            ) {
                NotifyBridgeApp()
            }
        }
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

@Composable
fun NotifyBridgeApp() {
    var selectedTab by remember { mutableStateOf("Home") }

    Scaffold(
        containerColor = Background,
        bottomBar = {
            NavigationBar(
                containerColor = CardColor
            ) {
                listOf(
                    "Home", "Devices", "Calls", "Settings"
                ).forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Text(
                                when (tab) {
                                    "Home" -> "⌂"
                                    "Devices" -> "▣"
                                    "Calls" -> "☎"
                                    else -> "⚙"
                                },
                                fontSize = 20.sp
                            )
                        },
                        label = { Text(tab) }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Background)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            when (selectedTab) {
                "Home" -> HomeScreen()
                "Devices" -> SimpleScreen(
                    "Devices",
                    "Connect your MacBook to NotifyBridge."
                )
                "Calls" -> SimpleScreen(
                    "CallBridge",
                    "Manage cellular calls from your Mac."
                )
                "Settings" -> SimpleScreen(
                    "Settings",
                    "Configure your NotifyBridge experience."
                )
            }
        }
    }
}

/** Opens Google's QR scanner (no camera permission needed) and starts pairing. */
fun scanPairingCode(context: Context) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()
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

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val bridge by BridgeClient.state.collectAsState()
    val paired by PairingStore.paired.collectAsState()
    val connected = bridge as? BridgeClient.State.Connected
    val connectionText = when (bridge) {
        is BridgeClient.State.Connected -> "Connected"
        is BridgeClient.State.Connecting -> "Connecting…"
        BridgeClient.State.Searching -> "Searching…"
        is BridgeClient.State.Waiting -> "Not connected"
        is BridgeClient.State.NotPaired -> "Not paired"
        BridgeClient.State.Stopped -> "Stopped"
    }
    val macStatus = when (val b = bridge) {
        is BridgeClient.State.Connected -> "Connected · encrypted · ${b.host}"
        is BridgeClient.State.Connecting -> if (b.pairing) "Pairing at ${b.host}…" else "Connecting to ${b.host}"
        BridgeClient.State.Searching -> "Looking for your Mac on the hotspot"
        is BridgeClient.State.Waiting -> b.reason
        is BridgeClient.State.NotPaired -> b.reason ?: "Not paired"
        BridgeClient.State.Stopped -> "Not running"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "NotifyBridge",
                fontSize = 29.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                "Your devices, connected.",
                color = Muted,
                fontSize = 14.sp
            )
        }

        SetupCard()

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusCard(
                "Connection",
                connectionText,
                "◉",
                Modifier.weight(1f)
            )
            CallBridgeStatusCard(Modifier.weight(1f))
        }

        Text(
            "YOUR MAC",
            color = Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )

        val mac = paired
        if (mac == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardColor, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Pair with your Mac", color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    if (bridge is BridgeClient.State.Connecting) macStatus
                    else (bridge as? BridgeClient.State.NotPaired)?.reason
                        ?: "On the Mac, open NotifyBridge → Devices → Pair Phone, then scan the QR code.",
                    color = Muted,
                    fontSize = 12.sp
                )
                Button(onClick = { scanPairingCode(context) }) {
                    Text("Scan QR code")
                }
            }
        } else {
            DeviceCard(
                connected?.macName ?: mac.name,
                "Paired Mac",
                macStatus,
                if (connected != null) "✓" else "○"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { scanPairingCode(context) }) { Text("Pair again") }
                TextButton(onClick = {
                    PairingStore.forget()
                    BridgeClient.restart()
                }) { Text("Forget this Mac") }
            }
        }

        Text(
            "FEATURES",
            color = Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )

        NotificationAccessCard()
        FeatureCard("CallBridge", "Control supported cellular calls")
        ClipboardCard()
        FileTransferCard()
    }
}

/** Send files to the Mac and see recent transfers. */
@Composable
fun FileTransferCard() {
    val context = LocalContext.current
    val transfers by FileTransfers.transfers.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            // Keep read access while the transfer runs (and resumes).
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        FileTransfers.enqueue(uris)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("File Transfer", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(
            "Files from the Mac are saved to Download/NotifyBridge. From any app: Share → Send file to Mac.",
            color = Muted,
            fontSize = 12.sp
        )
        Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Send files to Mac") }

        transfers.take(5).forEach { t ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    (if (t.toMac) "↑ " else "↓ ") + t.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1
                )
                if (!t.status.isFinished && t.status != FileTransfers.Status.Queued) {
                    LinearProgressIndicator(progress = { t.fraction }, modifier = Modifier.fillMaxWidth())
                }
                Text(transferStatus(context, t), color = Muted, fontSize = 11.sp)
            }
        }
        if (transfers.any { it.status.isFinished }) {
            TextButton(onClick = { FileTransfers.clearFinished() }) { Text("Clear finished") }
        }
    }
}

private fun transferStatus(context: Context, t: FileTransfers.Transfer): String {
    val size = android.text.format.Formatter.formatShortFileSize(context, t.size)
    val done = android.text.format.Formatter.formatShortFileSize(context, t.transferred)
    return when (val s = t.status) {
        FileTransfers.Status.Queued -> "$size · waiting to send"
        FileTransfers.Status.Preparing -> "$size · preparing…"
        FileTransfers.Status.Transferring -> "$done of $size"
        FileTransfers.Status.Verifying -> "$size · verifying…"
        FileTransfers.Status.Completed -> "$size · ${if (t.toMac) "sent" else "saved to Download/NotifyBridge"}"
        FileTransfers.Status.Cancelled -> "cancelled"
        is FileTransfers.Status.Waiting -> "$done of $size · ${s.reason}"
        is FileTransfers.Status.Failed -> "failed: ${s.reason}"
    }
}

/** How clipboard sync works, with a button to send the phone's clipboard now. */
@Composable
fun ClipboardCard() {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val logAccess by ClipboardWatcher.logAccess.collectAsState()
        var canReadLogs by remember { mutableStateOf(ClipboardWatcher.canReadLogs(context)) }
        var canOverlay by remember { mutableStateOf(ClipboardWatcher.canOpenReader(context)) }
        LaunchedEffect(Unit) {
            while (true) {
                canReadLogs = ClipboardWatcher.canReadLogs(context)
                canOverlay = ClipboardWatcher.canOpenReader(context)
                delay(2_000)
            }
        }

        Text("Clipboard", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(
            when {
                canReadLogs && canOverlay && logAccess == false ->
                    "Automatic phone → Mac copying is paused: Android didn't allow NotifyBridge to read device logs. " +
                        "Tap below, then choose Allow."
                canReadLogs && canOverlay ->
                    "Automatic both ways: copy on either device, paste on the other."
                canReadLogs ->
                    "Turn on Display over other apps to send phone copies to the Mac automatically."
                else ->
                    "Mac copies arrive here automatically. To send from the phone, select text and tap " +
                        "Send to Mac, or use the button below. (Automatic sending needs a one-time setup " +
                        "from the Mac over USB.)"
            },
            color = Muted,
            fontSize = 12.sp
        )
        if (canReadLogs && canOverlay && logAccess == false) {
            Button(onClick = { ClipboardWatcher.restart(context) }) { Text("Allow log access") }
        }
        if (canReadLogs && !canOverlay) {
            Button(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            }) { Text("Allow display over other apps") }
        }
        Button(onClick = {
            val text = ClipboardSync.readClipboard(context)
            val message = if (text != null) ClipboardSync.send(text) else "The clipboard is empty."
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }) {
            Text("Send clipboard to Mac")
        }
    }
}

/** CallBridge status; tapping asks for the call permissions if any are missing. */
@Composable
fun CallBridgeStatusCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    fun missing() = CallMonitor.permissions.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }
    var missingCount by remember { mutableIntStateOf(missing().size) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missingCount = missing().size
        BridgeClient.sendIfConnected(Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
    }
    Column(
        modifier = modifier
            .background(CardColor, RoundedCornerShape(16.dp))
            .clickable(enabled = missingCount > 0) { launcher.launch(missing().toTypedArray()) }
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("☎", color = Accent, fontSize = 23.sp)
        Text("CallBridge", color = Muted, fontSize = 12.sp)
        Text(
            if (missingCount == 0) "Ready" else "Tap to allow calls",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
    }
}

/** Shows whether notification access is on, with a shortcut to turn it on. */
@Composable
fun NotificationAccessCard() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(NotifyListener.isEnabled(context)) }
    // Re-check while visible: the user grants access in system Settings.
    LaunchedEffect(Unit) {
        while (true) {
            enabled = NotifyListener.isEnabled(context)
            delay(2_000)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Notifications", color = Color.White, fontWeight = FontWeight.SemiBold)
        if (enabled) {
            Text("Sending your notifications to the Mac", color = Muted, fontSize = 12.sp)
        } else {
            Text(
                "Turn on Notification access so NotifyBridge can show your notifications on the Mac.",
                color = Muted,
                fontSize = 12.sp
            )
            Button(onClick = { context.startActivity(NotifyListener.accessSettingsIntent(context)) }) {
                Text("Allow notification access")
            }
        }
    }
}

@Composable
fun StatusCard(
    title: String,
    value: String,
    symbol: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(CardColor, RoundedCornerShape(16.dp))
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(symbol, color = Accent, fontSize = 23.sp)
        Text(title, color = Muted, fontSize = 12.sp)
        Text(
            value,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
    }
}

@Composable
fun DeviceCard(
    name: String,
    subtitle: String,
    status: String,
    symbol: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(symbol, color = Accent, fontSize = 27.sp)

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(name, color = Color.White, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Muted, fontSize = 12.sp)
            Text(status, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
fun FeatureCard(title: String, description: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(description, color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun SimpleScreen(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title,
            color = Color.White,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold
        )
        Text(description, color = Muted)
    }
}
