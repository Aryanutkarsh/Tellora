package com.tellora.windows

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.tellora.windows.core.bestEffort
import com.tellora.windows.core.AppPaths
import com.tellora.windows.core.CallMessage
import com.tellora.windows.core.ClipboardMessage
import com.tellora.windows.core.ClipboardUpdatePayload
import com.tellora.windows.core.ConnectionState
import com.tellora.windows.core.DeviceStatus
import com.tellora.windows.core.FileSecretStore
import com.tellora.windows.core.MessageCodec
import com.tellora.windows.core.MessageType
import com.tellora.windows.core.NotificationListPayload
import com.tellora.windows.core.NotificationMessage
import com.tellora.windows.core.TelloraCore
import com.tellora.windows.core.PhoneCall
import com.tellora.windows.core.PhoneNotification
import com.tellora.windows.core.services.ClipboardAccess
import com.tellora.windows.ui.AppState
import com.tellora.windows.ui.MainContent
import com.tellora.windows.ui.TelloraTheme
import com.tellora.windows.ui.Section
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders every screen offscreen with a connected (test) phone, so UI code
 * runs in CI without a display. The PNGs land in build/screens for a look.
 */
class ScreensRenderTest {

    @Test
    fun rendersEveryScreen() = runBlocking {
        val dir = Files.createTempDirectory("nb-ui").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val core = TelloraCore(
            paths = AppPaths(File(dir, "data"), File(dir, "Downloads")),
            port = port,
            secrets = FileSecretStore(File(dir, "keys")),
            clipboardAccess = object : ClipboardAccess {
                override fun readText(): String? = null
                override fun writeText(text: String) {}
            },
            banners = {},
        )
        core.start()
        eventually("listening") { core.connection.state.value == ConnectionState.WaitingForPhone }
        val offer = core.pairing.startPairing("127.0.0.1")
        val phone = TestPhone(port, deviceName = "Galaxy S24")
        try {
            phone.connect(offer.secret, "pair", core.pairing.pcId)
            eventually("connected") { core.connection.state.value.isConnected }
            phone.send(MessageType.DEVICE_STATUS, MessageCodec.toJson(DeviceStatus(82, charging = true, plugged = true, network = "5G")))
            phone.send(NotificationMessage.LIST, MessageCodec.toJson(NotificationListPayload(true, listOf(
                PhoneNotification("k1", "com.whatsapp", "WhatsApp", "Alex", "Are we still on for 7?", System.currentTimeMillis() - 120_000,
                    actions = listOf(PhoneNotification.Action(0, "Reply", true), PhoneNotification.Action(1, "Mark as read"))),
                PhoneNotification("k2", "com.google.android.gm", "Gmail", "Your order shipped", "Arriving Thursday.", System.currentTimeMillis() - 3_600_000),
            ))))
            phone.send(CallMessage.STATE, MessageCodec.toJson(PhoneCall("c1", PhoneCall.Direction.INCOMING, "+91 98765 43210", "Alex",
                state = PhoneCall.State.ENDED, endedReason = PhoneCall.EndedReason.MISSED)))
            phone.send(ClipboardMessage.UPDATE, MessageCodec.toJson(ClipboardUpdatePayload("A note from the phone")))
            eventually("state arrived") { core.notifications.items.value.size == 2 && core.calls.history.value.isNotEmpty() }

            val app = AppState(core, startVisible = true)
            val out = File("build/screens").apply { mkdirs() }
            for (section in Section.entries) {
                app.section = section
                ImageComposeScene(1000, 680, Density(1f)) {
                    TelloraTheme { MainContent(app) }
                }.use { scene ->
                    scene.render(0)
                    scene.render(500_000_000)   // let first-frame effects settle
                    val image = scene.render(1_000_000_000)
                    val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
                    File(out, "${section.name.lowercase()}.png").writeBytes(png)
                    assertTrue(png.size > 1_000)
                }
            }
        } finally {
            bestEffort { phone.disconnect() }
            phone.shutdown()
            core.shutdown()
            dir.deleteRecursively()
        }
    }
}
