package com.notifybridge.windows.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notifybridge.windows.core.services.FileTransferService.Transfer
import com.notifybridge.windows.core.services.formatBytes
import com.notifybridge.windows.platform.WindowsIntegration
import java.awt.FileDialog
import java.io.File

@Composable
fun FilesScreen(app: AppState) {
    val core = app.core
    val transfers by core.files.transfers.collectAsState()
    val state by core.connection.state.collectAsState()

    Screen("File Transfer", "Files from the phone are saved to Downloads › NotifyBridge.") {
        // Drop zone. Drops work anywhere on the window; this says so.
        Column(
            Modifier.fillMaxWidth()
                .border(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.UploadFile, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (state.isConnected) "Drop files here to send them to your phone" else "Connect your phone to send files",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Secondary("Or right-click files in Explorer → Send to → NotifyBridge. From the phone: Share → Send file to Mac.", small = true)
            Button(onClick = { chooseFiles()?.let(app::sendFiles) }) { Text("Send Files…") }
        }

        if (transfers.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Transfers", Modifier.weight(1f))
                TextButton(onClick = { WindowsIntegration.openFolder(core.paths.downloadsDir) }) { Text("Open Folder") }
                if (transfers.any { it.status.isFinished }) {
                    TextButton(onClick = { core.files.clearFinished() }) { Text("Clear Finished") }
                }
            }
            Panel(padding = 4) {
                transfers.forEachIndexed { index, transfer ->
                    TransferRow(app, transfer)
                    if (index < transfers.lastIndex) HorizontalDivider(Modifier.padding(start = 52.dp))
                }
            }
        }
    }
}

/** The native Windows file picker, several files at once. */
private fun chooseFiles(): List<File>? {
    val dialog = FileDialog(CompositionWindow.current, "Send Files to Phone", FileDialog.LOAD).apply {
        isMultipleMode = true
        isVisible = true   // blocks until closed
    }
    return dialog.files?.toList()?.takeIf { it.isNotEmpty() }
}

@Composable
private fun TransferRow(app: AppState, transfer: Transfer) {
    val toPhone = transfer.direction == Transfer.Direction.TO_PHONE
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Description, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (toPhone) Icons.AutoMirrored.Outlined.CallMade else Icons.AutoMirrored.Outlined.CallReceived, null, Modifier.size(14.dp),
                    tint = if (toPhone) NbColors.blue else NbColors.green)
                Spacer(Modifier.width(6.dp))
                Text(transfer.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (!transfer.status.isFinished && transfer.status != Transfer.Status.Queued) {
                LinearProgressIndicator(progress = { transfer.fraction }, modifier = Modifier.fillMaxWidth())
            }
            Secondary(detail(transfer), small = true, maxLines = 1, color = if (transfer.status is Transfer.Status.Failed) NbColors.red else null)
        }
        Spacer(Modifier.width(8.dp))
        if (transfer.status == Transfer.Status.Completed && !toPhone && transfer.file != null) {
            IconButton(onClick = { WindowsIntegration.reveal(transfer.file) }) { Icon(Icons.Outlined.FolderOpen, "Show in Explorer") }
        } else if (!transfer.status.isFinished) {
            IconButton(onClick = { app.core.files.cancelFromUi(transfer.id) }) {
                Icon(Icons.Outlined.Cancel, "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun detail(transfer: Transfer): String {
    val size = formatBytes(transfer.size)
    val done = formatBytes(transfer.transferred)
    return when (val status = transfer.status) {
        Transfer.Status.Queued -> "$size · Waiting to send"
        Transfer.Status.Preparing -> "$size · Preparing…"
        Transfer.Status.Transferring -> {
            val speed = if (transfer.speed > 0) " · ${formatBytes(transfer.speed.toLong())}/s" else ""
            "$done of $size$speed"
        }
        Transfer.Status.Verifying -> "$size · Verifying…"
        Transfer.Status.Completed -> "$size · " + if (transfer.direction == Transfer.Direction.TO_PHONE) "Sent" else "Saved to Downloads › NotifyBridge"
        is Transfer.Status.Waiting -> "$done of $size · ${status.reason}"
        is Transfer.Status.Failed -> "Failed: ${status.reason}"
        Transfer.Status.Cancelled -> "Cancelled"
    }
}
