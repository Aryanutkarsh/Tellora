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
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.notifybridge.android.ui.Card
import com.notifybridge.android.ui.NB
import kotlinx.coroutines.delay

/** What NotifyBridge has been allowed to do. */
data class SetupState(
    val localNetwork: Boolean,
    val postNotifications: Boolean,
    val notificationAccess: Boolean,
    val calls: Boolean,
    val battery: Boolean,
    val readLogs: Boolean,
    val overlay: Boolean,
) {
    val requiredDone get() = localNetwork && postNotifications && notificationAccess && calls && battery
    val missingCount get() = listOf(localNetwork, postNotifications, notificationAccess, calls, battery).count { !it }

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

/** The setup state, re-read while visible (most steps are granted in system Settings). */
@Composable
fun rememberSetupState(): SetupState {
    val context = LocalContext.current
    var state by remember { mutableStateOf(SetupState.read(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            state = SetupState.read(context)
            delay(1_500)
        }
    }
    return state
}

/** Home-screen checklist. Shown only until the required steps are done. */
@Composable
fun SetupCard(state: SetupState) {
    if (state.requiredDone) return
    Card {
        Text("Finish setting up", color = NB.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(
            "${state.missingCount} step${if (state.missingCount == 1) "" else "s"} left so everything works.",
            color = NB.Muted, fontSize = 13.sp
        )
        PermissionRows(state, onlyMissing = true)
    }
}

/** One row per permission, with an Allow button for those not granted yet. */
@Composable
fun PermissionRows(state: SetupState, onlyMissing: Boolean = false) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        BridgeClient.wakeUp()
        BridgeClient.sendIfConnected(Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
    }

    @Composable
    fun row(title: String, detail: String, done: Boolean, action: () -> Unit) {
        if (onlyMissing && done) return
        PermissionRow(title, detail, done, action)
    }

    row("Find your Mac", "Nearby devices", state.localNetwork) {
        request.launch(SetupState.localNetworkPermissions().toTypedArray())
    }
    row("Status notification", "Notifications", state.postNotifications) {
        if (Build.VERSION.SDK_INT >= 33) request.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
    }
    row("Mirror notifications", "Notification access", state.notificationAccess) {
        context.startActivity(NotifyListener.accessSettingsIntent(context))
    }
    row("See and control calls", "Phone, call log, contacts", state.calls) {
        request.launch(CallMonitor.permissions.toTypedArray())
    }
    row("Run in the background", "Unrestricted battery", state.battery) {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        )
    }
}

@Composable
fun PermissionRow(title: String, detail: String, done: Boolean, action: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, color = NB.Text, fontSize = 15.sp)
            Text(detail, color = NB.Muted, fontSize = 12.sp)
        }
        if (done) {
            Text("✓", color = NB.Good, fontSize = 18.sp, modifier = Modifier.padding(end = 12.dp))
        } else {
            FilledTonalButton(onClick = action, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Allow") }
        }
    }
}
