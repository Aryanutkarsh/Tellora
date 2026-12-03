package com.notifybridge.windows.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.notifybridge.windows.core.Platform
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DropTargetDropEvent
import java.io.File

private val LightColors: ColorScheme = lightColorScheme(primary = Color(0xFF0A6CD6), secondary = Color(0xFF4C5F7A))
private val DarkColors: ColorScheme = darkColorScheme(primary = Color(0xFF7DB5FF), secondary = Color(0xFFB4C6E2))

@Composable
fun NotifyBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

/** The tray icon, the main window and the floating call panel. */
@Composable
fun ApplicationScope.NotifyBridgeApp(app: AppState, banners: TrayBanners) {
    val core = app.core
    val icon = remember { BitmapPainter(loadResourceImage("icon.png")) }
    val trayIcon = remember { BitmapPainter(loadResourceImage("tray.png")) }
    val state by core.connection.state.collectAsState()
    val phone by core.connection.phone.collectAsState()
    val ringing by core.connection.phoneRinging.collectAsState()
    val prefs by core.prefs.state.collectAsState()

    if (isTraySupported) {
        Tray(
            icon = trayIcon,
            state = banners.trayState,
            tooltip = "NotifyBridge · " + (phone?.deviceName?.let { "$it, ${state.title.lowercase()}" } ?: state.title),
            // Double-clicking the icon, or clicking a toast, opens the window.
            onAction = { app.showWindow() },
        ) {
            Item("Open NotifyBridge", onClick = { app.showWindow() })
            Item(if (ringing) "Stop Ringing" else "Ring Phone", enabled = state.isConnected, onClick = { core.connection.ringPhone(!ringing) })
            Separator()
            Item("Quit NotifyBridge", onClick = ::exitApplication)
        }
    }

    val windowState = rememberWindowState(size = DpSize(1000.dp, 680.dp))
    Window(
        onCloseRequest = {
            // With the tray icon, NotifyBridge keeps running when its window closes.
            if (prefs.keepInTray && isTraySupported) app.windowVisible = false else exitApplication()
        },
        visible = app.windowVisible,
        title = "NotifyBridge",
        icon = icon,
        state = windowState,
    ) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(850, 580) }
        LaunchedEffect(app.focusRequest) {
            if (app.focusRequest > 0) {
                window.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
        }
        val showCalls by core.calls.showCallBridgeRequest.collectAsState()
        LaunchedEffect(showCalls) { if (showCalls > 0) app.section = Section.CALLS }

        CompositionWindow.provide(window) {
            NotifyBridgeTheme { MainContent(app) }
        }
    }

    CallPanelWindow(app)
}

/** Lets screens open native dialogs (file picker) on the main window. */
object CompositionWindow {
    var current: java.awt.Frame? = null
        private set

    @Composable
    fun provide(window: java.awt.Frame, content: @Composable () -> Unit) {
        current = window
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun MainContent(app: AppState) {
    var dropTargeted by remember { mutableStateOf(false) }
    // Files dropped anywhere on the window go to the phone.
    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropTargeted = true }
            override fun onExited(event: DragAndDropEvent) { dropTargeted = false }
            override fun onEnded(event: DragAndDropEvent) { dropTargeted = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropTargeted = false
                val transferable = (event.nativeEvent as? DropTargetDropEvent)?.transferable ?: return false
                if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
                @Suppress("UNCHECKED_CAST")
                val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File> ?: return false
                app.sendFiles(files)
                app.section = Section.FILES
                return true
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = dropTarget)) {
            Row(Modifier.fillMaxSize()) {
                Sidebar(app)
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (app.section) {
                        Section.OVERVIEW -> OverviewScreen(app)
                        Section.NOTIFICATIONS -> NotificationsScreen(app)
                        Section.CALLS -> CallBridgeScreen(app)
                        Section.DEVICES -> DevicesScreen(app)
                        Section.CLIPBOARD -> ClipboardScreen(app)
                        Section.FILES -> FilesScreen(app)
                        Section.SETTINGS -> SettingsScreen(app)
                    }
                }
            }
            if (dropTargeted) {
                Box(
                    Modifier.fillMaxSize().padding(12.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Drop to send to your phone", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun Sidebar(app: AppState) {
    val core = app.core
    val notificationCount by core.notifications.items.collectAsState()
    Column(
        Modifier.width(230.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("NotifyBridge", Modifier.padding(start = 14.dp, top = 8.dp, bottom = 12.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        SidebarHeader("Workspace")
        for (section in Section.entries.filter { it != Section.SETTINGS }) {
            SidebarItem(app, section, badge = if (section == Section.NOTIFICATIONS) notificationCount.size else 0)
        }
        SidebarHeader("Preferences")
        SidebarItem(app, Section.SETTINGS, badge = 0)
        Box(Modifier.weight(1f))
        SidebarConnectionBadge(app)
    }
}

@Composable
private fun SidebarHeader(text: String) {
    Text(text, Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SidebarItem(app: AppState, section: Section, badge: Int) {
    NavigationDrawerItem(
        label = { Text(section.title) },
        icon = { Icon(section.icon, null) },
        selected = app.section == section,
        onClick = { app.section = section },
        badge = if (badge > 0) ({ Badge { Text("$badge") } }) else null,
        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Shows the connection state at the bottom of the sidebar. */
@Composable
private fun SidebarConnectionBadge(app: AppState) {
    val state by app.core.connection.state.collectAsState()
    val phone by app.core.connection.phone.collectAsState()
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnectionDot(state)
            Column {
                Text(phone?.deviceName ?: "Phone", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1)
                Secondary(state.title + if (Platform.port != 8765) " · port ${Platform.port}" else "", small = true, maxLines = 1)
            }
        }
    }
}
