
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
import com.notifybridge.android.networking.BridgeClient

private val Background = Color(0xFF101114)
private val CardColor = Color(0xFF1C1E23)
private val Accent = Color(0xFF79A9FF)
private val Muted = Color(0xFF9A9DA7)

class MainActivity : ComponentActivity() {

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { startBridge() }   // start the bridge whatever the user chose; it reports what's missing

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

@Composable
fun HomeScreen() {
    val bridge by BridgeClient.state.collectAsState()
    val connected = bridge as? BridgeClient.State.Connected
    val connectionText = when (val b = bridge) {
        is BridgeClient.State.Connected -> "Connected"
        is BridgeClient.State.Connecting -> "Connecting…"
        BridgeClient.State.Searching -> "Searching…"
        is BridgeClient.State.Waiting -> "Not connected"
        BridgeClient.State.Stopped -> "Stopped"
    }
    val macStatus = when (val b = bridge) {
        is BridgeClient.State.Connected -> "Connected · ${b.host}"
        is BridgeClient.State.Connecting -> "Connecting to ${b.host}"
        BridgeClient.State.Searching -> "Looking for your Mac on the hotspot"
        is BridgeClient.State.Waiting -> b.reason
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

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusCard(
                "Connection",
                connectionText,
                "◉",
                Modifier.weight(1f)
            )
            StatusCard(
                "CallBridge",
                "Inactive",
                "☎",
                Modifier.weight(1f)
            )
        }

        Text(
            "YOUR DEVICES",
            color = Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )

        DeviceCard(
            "Samsung Galaxy S24",
            "This Android device",
            "This device",
            "✓"
        )

        DeviceCard(
            connected?.macName ?: "MacBook Air",
            "macOS companion",
            macStatus,
            if (connected != null) "✓" else "○"
        )

        Text(
            "FEATURES",
            color = Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )

        FeatureCard("Notifications", "Sync Android notifications")
        FeatureCard("CallBridge", "Control supported cellular calls")
        FeatureCard("Clipboard", "Share copied content")
        FeatureCard("File Transfer", "Send files between devices")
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
