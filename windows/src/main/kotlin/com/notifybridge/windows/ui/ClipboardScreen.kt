package com.notifybridge.windows.ui

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notifybridge.windows.core.services.ClipboardService

@Composable
fun ClipboardScreen(app: AppState) {
    val core = app.core
    val clipboard = core.clipboard
    val prefs by core.prefs.state.collectAsState()
    val history by clipboard.history.collectAsState()
    val state by core.connection.state.collectAsState()

    Screen("Clipboard", "Copy on one device, paste on the other. Text only.") {
        Panel {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Send PC clipboard to phone automatically")
                        Secondary("Items marked private by password managers are never sent.", small = true)
                    }
                    Switch(prefs.clipboardAutoSend, onCheckedChange = { clipboard.setAutoSend(it) })
                }
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("From the phone", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Secondary("Select text and tap Send to Mac, use Share → Send to Mac, tap Send clipboard to Mac in NotifyBridge's notification, or just open the NotifyBridge app. (The phone says “Mac”; it goes to this PC.)")
                }
                OutlinedButton(onClick = { clipboard.sendClipboard() }, enabled = state.isConnected) {
                    Icon(Icons.Outlined.ContentPaste, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Send PC Clipboard Now")
                }
            }
        }

        if (history.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Recent", Modifier.weight(1f))
                TextButton(onClick = { clipboard.clearHistory() }) { Text("Clear") }
            }
            Panel(padding = 4) {
                history.forEachIndexed { index, entry ->
                    ClipboardRow(entry) { clipboard.copyAgain(entry) }
                    if (index < history.lastIndex) HorizontalDivider(Modifier.padding(start = 44.dp))
                }
            }
        }
    }
}

@Composable
private fun ClipboardRow(entry: ClipboardService.Entry, copy: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovering by interaction.collectIsHoveredAsState()
    val toPhone = entry.direction == ClipboardService.Entry.Direction.TO_PHONE
    Row(Modifier.fillMaxWidth().hoverable(interaction).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(if (toPhone) Icons.AutoMirrored.Outlined.CallMade else Icons.AutoMirrored.Outlined.CallReceived, null, Modifier.size(20.dp).padding(top = 2.dp),
            tint = if (toPhone) NbColors.blue else NbColors.green)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SelectionContainer { Text(entry.text, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            val status = when (val s = entry.status) {
                ClipboardService.Entry.Status.Sending -> " · sending…"
                ClipboardService.Entry.Status.Delivered -> ""
                is ClipboardService.Entry.Status.Failed -> " · failed: ${s.reason}"
            }
            Secondary((if (toPhone) "To phone" else "From phone") + " · " + formatTime(entry.date) + status, small = true,
                color = if (entry.status is ClipboardService.Entry.Status.Failed) NbColors.red else null)
        }
        IconButton(onClick = copy, modifier = Modifier.size(28.dp).alpha(if (hovering) 1f else 0f)) {
            Icon(Icons.Outlined.ContentCopy, "Copy again", Modifier.size(16.dp))
        }
    }
}
