package com.notifybridge.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.notifybridge.android.calls.CallMonitor
import com.notifybridge.android.clipboard.ClipboardWatcher
import com.notifybridge.android.networking.BridgeClient
import com.notifybridge.android.networking.Protocol
import com.notifybridge.android.notifications.NotifyListener
import kotlinx.coroutines.delay

private val SetupCardColor = Color(0xFF1C1E23)
private val SetupMuted = Color(0xFF9A9DA7)
private val SetupGood = Color(0xFF5BD68A)

/**
 * First-run checklist: everything NotifyBridge needs, each with a button.
 * Hidden once the required steps are done.
 */
@Composable
fun SetupCard() {
    val context = LocalContext.current
    var state by remember { mutableStateOf(SetupState.read(context)) }
    // Most steps are granted in system Settings, so re-check while visible.
    LaunchedEffect(Unit) {
        while (true) {
            state = SetupState.read(context)
            delay(1_500)
        }
    }
    val requestPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        state = SetupState.read(context)
        BridgeClient.wakeUp()
        BridgeClient.sendIfConnected(Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
    }

    if (state.requiredDone && state.clipboardAuto) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SetupCardColor, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (state.requiredDone) "Optional setup" else "Finish setting up",
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp
        )

        SetupRow(
            "Find your Mac on the network", "Nearby devices permission", state.localNetwork
        ) { requestPermissions.launch(SetupState.localNetworkPermissions().toTypedArray()) }

        SetupRow("Show NotifyBridge's status", "Notifications permission", state.postNotifications) {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }

        SetupRow("Mirror notifications on the Mac", "Notification access", state.notificationAccess) {
            context.startActivity(NotifyListener.accessSettingsIntent(context))
        }

        SetupRow("CallBridge: see and control calls", "Phone, call log and contacts", state.calls) {
            requestPermissions.launch(CallMonitor.permissions.toTypedArray())
        }

        SetupRow("Keep working in the background", "Allow unrestricted battery use", state.battery) {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            )
        }

        if (state.requiredDone) {
            HorizontalDivider(color = Color(0xFF2A2D33))
            Text("Automatic phone → Mac clipboard (advanced)", color = Color.White, fontSize = 14.sp)
            if (!state.readLogs) {
                Text(
                    "Android only lets apps read the clipboard while open. To send copies automatically, " +
                        "connect the phone to a computer with USB debugging on and run once:\n" +
                        "adb shell pm grant ${context.packageName} android.permission.READ_LOGS\n" +
                        "Without it, use \"Send to Mac\" when you select text.",
                    color = SetupMuted, fontSize = 12.sp
                )
            } else {
                SetupRow("Read copies in the background", "Display over other apps", state.overlay) {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupRow(title: String, detail: String, done: Boolean, action: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (done) "✓" else "○", color = if (done) SetupGood else SetupMuted, fontSize = 18.sp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(detail, color = SetupMuted, fontSize = 12.sp)
        }
        if (!done) {
            TextButton(onClick = action) { Text("Allow") }
        }
    }
}

private data class SetupState(
    val localNetwork: Boolean,
    val postNotifications: Boolean,
    val notificationAccess: Boolean,
    val calls: Boolean,
    val battery: Boolean,
    val readLogs: Boolean,
    val overlay: Boolean,
) {
    val requiredDone get() = localNetwork && postNotifications && notificationAccess && calls && battery
    val clipboardAuto get() = readLogs && overlay

    companion object {
        fun localNetworkPermissions() =
            if (Build.VERSION.SDK_INT >= 37) listOf(BridgeClient.ACCESS_LOCAL_NETWORK) else emptyList()

        fun read(context: Context): SetupState {
            fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
            return SetupState(
                localNetwork = localNetworkPermissions().all(::granted),
                postNotifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
                notificationAccess = NotifyListener.isEnabled(context),
                calls = CallMonitor.permissions.all(::granted),
                battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
                readLogs = ClipboardWatcher.canReadLogs(context),
                overlay = ClipboardWatcher.canOpenReader(context),
            )
        }
    }
}
