package com.notifybridge.windows.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PhonelinkErase
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notifybridge.windows.core.PhoneNotification

@Composable
fun NotificationsScreen(app: AppState) {
    val core = app.core
    val service = core.notifications
    val items by service.items.collectAsState()
    val stale by service.isStale.collectAsState()
    val access by service.accessGranted.collectAsState()
    val state by core.connection.state.collectAsState()
    val prefs by core.prefs.state.collectAsState()
    val lastError by service.lastError.collectAsState()
    var choosingApps by remember { mutableStateOf(false) }

    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Notifications", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Secondary(if (items.isEmpty()) "Your phone's notifications, on your PC." else "${items.size} on your phone")
            }
            OutlinedButton(onClick = { choosingApps = true }) { Text("Apps") }
            FilterChip(
                selected = prefs.bannersEnabled,
                onClick = { service.setBannersEnabled(!prefs.bannersEnabled) },
                label = { Text("Banners") },
                leadingIcon = {
                    Icon(if (prefs.bannersEnabled) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff, null, Modifier.size(18.dp))
                },
            )
            OutlinedButton(
                onClick = { service.dismissAll() },
                enabled = state.isConnected && items.any { it.clearable },
            ) { Text("Clear All") }
        }
        Spacer(Modifier.size(16.dp))

        if (items.isEmpty()) {
            when {
                !state.isConnected -> EmptyState(Icons.Outlined.PhonelinkErase, "Phone not connected",
                    "Notifications appear here when your phone is connected.")
                access == false -> EmptyState(Icons.Outlined.NotificationsOff, "Notification access is off",
                    "On your phone, open NotifyBridge and tap Allow notification access.")
                else -> EmptyState(Icons.Outlined.Notifications, "No notifications", "You're all caught up.")
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (stale) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Secondary("Phone disconnected. Showing the last notifications it sent.")
                        }
                    }
                }
                items(items, key = { it.key }) { n ->
                    NotificationCard(app, n, interactive = state.isConnected)
                }
                item { Spacer(Modifier.size(20.dp)) }
            }
        }
    }

    if (choosingApps) NotificationAppsDialog(app) { choosingApps = false }

    lastError?.let { message ->
        AlertDialog(
            onDismissRequest = { service.clearError() },
            confirmButton = { TextButton(onClick = { service.clearError() }) { Text("OK") } },
            title = { Text("Couldn't complete that on the phone") },
            text = { Text(message) },
        )
    }
}

@Composable
private fun NotificationCard(app: AppState, notification: PhoneNotification, interactive: Boolean) {
    val service = app.core.notifications
    val icon = rememberImage(service.icon(notification.packageName))
    var replying by remember { mutableStateOf(false) }
    var replyText by remember { mutableStateOf("") }
    val interaction = remember { MutableInteractionSource() }
    val hovering by interaction.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }

    fun sendReply() {
        service.reply(replyText, notification)
        replyText = ""
        replying = false
    }

    ContextMenuArea(items = {
        buildList {
            add(ContextMenuItem("Mute ${notification.appName} on the PC") { service.setMuted(notification.packageName, true) })
            if (notification.clearable && interactive) add(ContextMenuItem("Dismiss on Phone") { service.dismiss(notification) })
        }
    }) {
        Surface(
            Modifier.fillMaxWidth().hoverable(interaction),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (hovering) 0.75f else 0.55f),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        if (icon != null) Image(icon, null, Modifier.size(36.dp))
                        else Icon(Icons.Outlined.Apps, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Secondary("${notification.appName} · ${relativeTime(notification.postedAt)}", small = true)
                        if (notification.title.isNotEmpty()) {
                            Text(notification.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        if (notification.text.isNotEmpty()) {
                            SelectionContainer {
                                Text(notification.text, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 8,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (notification.clearable && interactive) {
                        IconButton(onClick = { service.dismiss(notification) }, modifier = Modifier.size(28.dp).alpha(if (hovering) 1f else 0.45f)) {
                            Icon(Icons.Outlined.Close, "Dismiss on phone", Modifier.size(16.dp))
                        }
                    }
                }

                if (interactive && notification.actions.isNotEmpty()) {
                    Row(Modifier.padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (notification.replyAction != null && !replying) {
                            OutlinedButton(onClick = { replying = true }) {
                                Icon(Icons.AutoMirrored.Outlined.Reply, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reply")
                            }
                        }
                        for (action in notification.buttonActions) {
                            OutlinedButton(onClick = { service.perform(action, notification) }) { Text(action.title) }
                        }
                    }
                }

                if (replying) {
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Row(Modifier.padding(start = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = replyText,
                            onValueChange = { replyText = it },
                            placeholder = { Text("Reply") },
                            maxLines = 4,
                            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent {
                                // Enter sends; Shift+Enter adds a line.
                                if (it.type == KeyEventType.KeyDown && it.key == Key.Enter && !it.isShiftPressed) {
                                    if (replyText.isNotBlank()) sendReply()
                                    true
                                } else false
                            },
                            keyboardActions = KeyboardActions(onSend = { sendReply() }),
                        )
                        Button(onClick = ::sendReply, enabled = replyText.isNotBlank()) { Text("Send") }
                        TextButton(onClick = { replying = false; replyText = "" }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

/** Choose which phone apps show notifications on the PC. */
@Composable
private fun NotificationAppsDialog(app: AppState, onDismiss: () -> Unit) {
    val service = app.core.notifications
    val prefs by app.core.prefs.state.collectAsState()
    var search by remember { mutableStateOf("") }
    val apps = prefs.knownApps.entries
        .filter { search.isBlank() || it.value.contains(search, ignoreCase = true) }
        .sortedBy { it.value.lowercase() }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { Button(onClick = onDismiss) { Text("Done") } },
        dismissButton = { Secondary("${prefs.mutedApps.size} muted", small = true, modifier = Modifier.padding(top = 12.dp)) },
        title = { Text("Apps on the PC") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Secondary("Turn off apps whose notifications you don't want on the PC. They still appear on your phone.")
                OutlinedTextField(search, { search = it }, placeholder = { Text("Search apps") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth())
                if (prefs.knownApps.isEmpty()) {
                    EmptyState(Icons.Outlined.Apps, "No apps yet", "Apps appear here after they send a notification.")
                } else {
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(apps, key = { it.key }) { (pkg, name) ->
                            val icon = rememberImage(service.icon(pkg))
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                    if (icon != null) Image(icon, null, Modifier.size(24.dp))
                                    else Icon(Icons.Outlined.Apps, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(name, Modifier.weight(1f))
                                Switch(checked = pkg !in prefs.mutedApps, onCheckedChange = { service.setMuted(pkg, !it) })
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
    )
}
