package com.notifybridge.windows.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhonelinkErase
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.notifybridge.windows.core.PhoneCall
import com.notifybridge.windows.core.services.CallService
import kotlinx.coroutines.delay
import java.awt.GraphicsEnvironment

@Composable
fun CallBridgeScreen(app: AppState) {
    val core = app.core
    val calls = core.calls
    val access by calls.access.collectAsState()
    val current by calls.current.collectAsState()
    val history by calls.history.collectAsState()
    val state by core.connection.state.collectAsState()
    val lastError by calls.lastError.collectAsState()

    Screen("CallBridge", "See and control your phone's cellular calls. Audio stays on the phone.") {
        access?.let { a ->
            val missing = listOfNotNull(
                "see calls".takeIf { !a.callState },
                "show numbers".takeIf { !a.callerNumber },
                "show contact names".takeIf { !a.callerName },
                "answer and end calls".takeIf { !a.control },
            )
            if (missing.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(10.dp), color = NbColors.orange.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Warning, null, tint = NbColors.orange)
                        Spacer(Modifier.width(10.dp))
                        Text("The phone can't ${listText(missing)} yet. On the phone, open NotifyBridge and tap the CallBridge card to allow it.")
                    }
                }
            }
        }

        val call = current
        Panel {
            if (call != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CallerAvatar(call, calls.photo(call), 56)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(call.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        call.secondaryText?.let { Secondary(it) }
                        CallTimer(calls, call, green = NbColors.green)
                    }
                    CallControls(calls, call)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (state.isConnected) Icons.Outlined.Phone else Icons.Outlined.PhonelinkErase, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Secondary(if (state.isConnected) "No call in progress." else "Connect your phone to use CallBridge.")
                }
            }
        }

        if (history.isNotEmpty()) {
            SectionTitle("Recent")
            Panel(padding = 4) {
                history.forEachIndexed { index, entry ->
                    HistoryRow(entry, calls.photo(entry.call))
                    if (index < history.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp))
                }
            }
        }
    }

    lastError?.let { message ->
        AlertDialog(
            onDismissRequest = { calls.clearError() },
            confirmButton = { TextButton(onClick = { calls.clearError() }) { Text("OK") } },
            title = { Text("Couldn't complete that on the phone") },
            text = { Text(message) },
        )
    }
}

private fun listText(items: List<String>) = when (items.size) {
    1 -> items[0]
    2 -> "${items[0]} and ${items[1]}"
    else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
}

/** "Ringing" / "Calling…" / the call timer, ticking every second. */
@Composable
private fun CallTimer(calls: CallService, call: PhoneCall, green: Color) {
    val since by calls.activeSince.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(call.callId, call.state) {
        while (true) { now = System.currentTimeMillis(); delay(1_000) }
    }
    val start = since
    when {
        call.state == PhoneCall.State.RINGING || call.state == PhoneCall.State.DIALING ->
            Secondary(if (call.direction == PhoneCall.Direction.INCOMING) "Ringing" else "Calling…")
        start != null -> Text(formatDuration((now - start).coerceAtLeast(0) / 1000), color = green)
    }
}

@Composable
private fun CallControls(calls: CallService, call: PhoneCall, size: Int = 40) {
    val pending by calls.pendingAction.collectAsState()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (call.state == PhoneCall.State.RINGING && call.direction == PhoneCall.Direction.INCOMING) {
            CallButton(Icons.Filled.CallEnd, NbColors.red, "Decline", pending == "decline", size) { calls.decline() }
            CallButton(Icons.Filled.Call, NbColors.green, "Answer on phone", pending == "answer", size) { calls.answer() }
        } else {
            CallButton(Icons.Filled.CallEnd, NbColors.red, "End call", pending == "end", size) { calls.end() }
        }
    }
}

@Composable
private fun HistoryRow(entry: CallService.HistoryEntry, photo: ByteArray?) {
    val call = entry.call
    val direction = if (call.direction == PhoneCall.Direction.INCOMING) "Incoming" else "Outgoing"
    val detail = when (call.endedReason) {
        PhoneCall.EndedReason.MISSED -> "Missed"
        PhoneCall.EndedReason.DECLINED -> "Declined"
        PhoneCall.EndedReason.NO_ANSWER -> "Outgoing · No answer"
        else -> entry.durationSeconds?.let { "$direction · ${formatDuration(it)}" } ?: direction
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CallerAvatar(call, photo, 32)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(call.displayName, color = if (call.endedReason == PhoneCall.EndedReason.MISSED) NbColors.red else Color.Unspecified)
            Secondary(detail, small = true)
        }
        Secondary(formatTime(entry.endedAt), small = true)
    }
}

// MARK: - Floating call panel

private val panelSize = DpSize(360.dp, 112.dp)

/**
 * A small always-on-top window at the bottom right (above the taskbar), like
 * a Windows notification, for ringing, dialing and active calls. It doesn't
 * take focus; clicking it opens CallBridge.
 */
@Composable
fun ApplicationScope.CallPanelWindow(app: AppState) {
    val calls = app.core.calls
    val call by calls.current.collectAsState()
    val prefs by app.core.prefs.state.collectAsState()
    val current = call ?: return
    if (!prefs.callPanelEnabled) return

    val position = remember {
        // The usable screen area excludes the taskbar.
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        WindowPosition((bounds.x + bounds.width - panelSize.width.value - 16).dp, (bounds.y + bounds.height - panelSize.height.value - 16).dp)
    }
    val state = rememberWindowState(size = panelSize, position = position)

    Window(
        onCloseRequest = {},
        state = state,
        title = "NotifyBridge call",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(
                Modifier.fillMaxSize()
                    .border(0.5.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(16.dp))
                    .clickable { app.showWindow(Section.CALLS) },
                shape = RoundedCornerShape(16.dp),
                color = Color(0xF2202124),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val icon = remember { loadResourceImage("tray.png") }
                        Image(icon, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("NOTIFYBRIDGE · PHONE", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.weight(1f))
                        Text(panelStatus(current), fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CallerAvatar(current, calls.photo(current), 42)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(current.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                            PanelSubtitle(calls, current)
                        }
                        CallControls(calls, current)
                    }
                }
            }
        }
    }
}

private fun panelStatus(call: PhoneCall) = when (call.state) {
    PhoneCall.State.RINGING -> if (call.direction == PhoneCall.Direction.INCOMING) "Incoming call" else "Calling…"
    PhoneCall.State.DIALING -> "Outgoing call"
    PhoneCall.State.ACTIVE -> "On call"
    PhoneCall.State.ENDED -> "Ended"
}

@Composable
private fun PanelSubtitle(calls: CallService, call: PhoneCall) {
    val since by calls.activeSince.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(call.callId, call.state) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val start = since
    val text = when {
        call.state == PhoneCall.State.ACTIVE && start != null ->
            listOfNotNull(formatDuration((now - start).coerceAtLeast(0) / 1000), call.secondaryText).joinToString(" · ")
        call.state == PhoneCall.State.DIALING -> listOfNotNull("Calling…", call.secondaryText).joinToString(" · ")
        else -> call.secondaryText ?: if (call.direction == PhoneCall.Direction.INCOMING) "Mobile" else "Outgoing call"
    }
    Text(text, fontSize = 12.sp, maxLines = 1, color = if (call.state == PhoneCall.State.ACTIVE) NbColors.green else Color.White.copy(alpha = 0.65f))
}
