package com.notifybridge.windows

import com.notifybridge.windows.core.bestEffort
import com.notifybridge.windows.core.AppPaths
import com.notifybridge.windows.core.CallMessage
import com.notifybridge.windows.core.ClipboardAckPayload
import com.notifybridge.windows.core.ClipboardMessage
import com.notifybridge.windows.core.ClipboardUpdatePayload
import com.notifybridge.windows.core.ConnectionState
import com.notifybridge.windows.core.DeviceStatus
import com.notifybridge.windows.core.ErrorCode
import com.notifybridge.windows.core.FileAcceptPayload
import com.notifybridge.windows.core.FileChunkHeader
import com.notifybridge.windows.core.FileCompletePayload
import com.notifybridge.windows.core.FileDonePayload
import com.notifybridge.windows.core.FileMessage
import com.notifybridge.windows.core.FileOfferPayload
import com.notifybridge.windows.core.FileProgressPayload
import com.notifybridge.windows.core.FileSecretStore
import com.notifybridge.windows.core.FindPhoneRingPayload
import com.notifybridge.windows.core.FindPhoneStatePayload
import com.notifybridge.windows.core.HelloPayload
import com.notifybridge.windows.core.MessageCodec
import com.notifybridge.windows.core.MessageType
import com.notifybridge.windows.core.NotificationKeyPayload
import com.notifybridge.windows.core.NotificationListPayload
import com.notifybridge.windows.core.NotificationMessage
import com.notifybridge.windows.core.NotificationPostedPayload
import com.notifybridge.windows.core.NotifyBridgeCore
import com.notifybridge.windows.core.PhoneCall
import com.notifybridge.windows.core.PhoneNotification
import com.notifybridge.windows.core.Timing
import com.notifybridge.windows.core.WireJson
import com.notifybridge.windows.core.services.Banner
import com.notifybridge.windows.core.services.ClipboardAccess
import com.notifybridge.windows.core.services.ClipboardService
import com.notifybridge.windows.core.services.FileTransferService
import com.notifybridge.windows.core.services.FileTransferService.Transfer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Starts the headless core on a free port with a temporary data folder and
 * plays the phone against it, through the real WebSocket server, handshake
 * and encryption.
 */
class EndToEndTest {

    private class FakeClipboard : ClipboardAccess {
        @Volatile var text: String? = null
        override fun readText() = text
        override fun writeText(text: String) { this.text = text }
    }

    private lateinit var dir: File
    private lateinit var core: NotifyBridgeCore
    private val clipboard = FakeClipboard()
    private val banners = CopyOnWriteArrayList<Banner>()
    private val phones = mutableListOf<TestPhone>()
    private var port = 0

    private fun startCore(timing: Timing = Timing()) {
        port = ServerSocket(0).use { it.localPort }
        core = NotifyBridgeCore(
            paths = AppPaths(File(dir, "data"), File(dir, "Downloads/NotifyBridge")),
            port = port,
            secrets = FileSecretStore(File(dir, "data/Keys")),
            clipboardAccess = clipboard,
            banners = { banners += it },
            timing = timing,
        )
        core.start()
        runBlocking { eventually("server listening") { core.connection.state.value == ConnectionState.WaitingForPhone } }
    }

    @BeforeTest
    fun setUp() {
        dir = Files.createTempDirectory("nb-e2e").toFile()
    }

    @AfterTest
    fun tearDown() {
        runBlocking {
            phones.forEach { bestEffort { withTimeoutOrNull(2_000) { it.disconnect() } } }
            phones.forEach { it.shutdown() }
            if (::core.isInitialized) core.shutdown()
        }
        dir.deleteRecursively()
    }

    private fun phone(id: String? = null, name: String = "Test Phone") =
        (if (id != null) TestPhone(port, id, name) else TestPhone(port, deviceName = name)).also { phones += it }

    private data class ParsedOffer(val host: String, val port: Int, val pcId: String, val name: String, val secret: ByteArray)

    /** Parses the QR code the PC shows, like Android's PairingOffer.parse. */
    private fun parseQr(url: String): ParsedOffer {
        val uri = URI(url)
        assertEquals("notifybridge", uri.scheme)
        assertEquals("pair", uri.host)
        val query = uri.rawQuery.split('&').associate {
            val (k, v) = it.split('=', limit = 2)
            k to URLDecoder.decode(v, Charsets.UTF_8)
        }
        assertEquals("1", query["v"])
        val secretText = query.getValue("secret")
        assertFalse('=' in secretText || '+' in secretText || '/' in secretText, "secret must be base64url without padding")
        val secret = Base64.getUrlDecoder().decode(secretText)
        assertEquals(32, secret.size)
        return ParsedOffer(query.getValue("host"), query.getValue("port").toInt(), query.getValue("id"), query.getValue("name"), secret)
    }

    /** Pairs a new phone through the QR code; returns it connected, and its key. */
    private suspend fun pairedPhone(name: String = "Test Phone"): Pair<TestPhone, ByteArray> {
        val offer = parseQr(core.pairing.startPairing("127.0.0.1").url)
        val phone = phone(name = name)
        val result = phone.connect(offer.secret, "pair", offer.pcId)
        assertTrue(result is TestPhone.AuthResult.Ok, "pairing failed: $result")
        eventually("connected") { core.connection.state.value.isConnected }
        return phone to offer.secret
    }

    // MARK: - Pairing and authentication

    @Test
    fun pairsDisconnectsAndReconnects() = runBlocking {
        startCore()
        val offer = parseQr(core.pairing.startPairing("127.0.0.1").url)
        assertEquals("127.0.0.1", offer.host)
        assertEquals(port, offer.port)
        assertEquals(core.pairing.pcId, offer.pcId)

        val phone = phone(name = "Pixel Test")
        val result = phone.connect(offer.secret, "pair", offer.pcId)
        assertTrue(result is TestPhone.AuthResult.Ok, "pairing failed: $result")
        assertEquals("windows", result.pcHello.platform)
        assertEquals(core.pairing.pcId, result.pcHello.deviceId)

        eventually("connected") { core.connection.state.value is ConnectionState.Connected }
        assertEquals("Pixel Test", core.connection.phone.value?.deviceName)
        assertEquals(listOf(phone.phoneId), core.pairing.deviceList.map { it.id })
        assertNull(core.pairing.offer.value, "the QR code is single use")
        assertEquals(phone.phoneId, core.pairing.lastPairedDeviceId.value)

        phone.disconnect()
        eventually("disconnected") { core.connection.state.value == ConnectionState.WaitingForPhone }
        assertNull(core.connection.phone.value)

        // Reconnect with the stored key.
        val again = phone(phone.phoneId, "Pixel Test")
        assertTrue(again.connect(offer.secret, "reconnect", offer.pcId) is TestPhone.AuthResult.Ok)
        eventually("reconnected") { core.connection.state.value.isConnected }

        // The used QR code can't pair again.
        val third = phone()
        val reuse = third.connect(offer.secret, "pair", offer.pcId)
        assertEquals(ErrorCode.NOT_PAIRING, (reuse as TestPhone.AuthResult.Error).code)
        // ...and the failed attempt didn't disturb the working session.
        assertTrue(core.connection.state.value.isConnected)
        assertEquals(again.phoneId, core.connection.phone.value?.deviceId)
    }

    @Test
    fun rejectsWrongKeyAndUnknownPhone() = runBlocking {
        startCore()
        val (phone, key) = pairedPhone()
        phone.disconnect()
        eventually("disconnected") { !core.connection.state.value.isConnected }

        // Paired phone, wrong key.
        val wrong = phone(phone.phoneId)
        val wrongKey = key.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertEquals(ErrorCode.AUTH_FAILED, (wrong.connect(wrongKey, "reconnect", core.pairing.pcId) as TestPhone.AuthResult.Error).code)

        // A phone the PC doesn't know.
        val stranger = phone()
        assertEquals(ErrorCode.NOT_PAIRED, (stranger.connect(key, "reconnect", core.pairing.pcId) as TestPhone.AuthResult.Error).code)

        // Pairing with the wrong secret while a QR code is showing.
        core.pairing.startPairing("127.0.0.1")
        val guesser = phone()
        assertEquals(ErrorCode.AUTH_FAILED, (guesser.connect(wrongKey, "pair", core.pairing.pcId) as TestPhone.AuthResult.Error).code)
        assertEquals(1, core.pairing.deviceList.size)
        assertFalse(core.connection.state.value.isConnected)

        // A phone the PC forgot is told it's no longer paired.
        core.connection.forget(phone.phoneId).join()
        val forgotten = phone(phone.phoneId)
        assertEquals(ErrorCode.NOT_PAIRED, (forgotten.connect(key, "reconnect", core.pairing.pcId) as TestPhone.AuthResult.Error).code)
    }

    @Test
    fun answersPingsAndDropsSilentPhones() = runBlocking {
        startCore(Timing(authTimeout = 1.seconds, pingInterval = 300.milliseconds, pongTimeout = 700.milliseconds))
        val (phone, key) = pairedPhone()
        eventually("pings answered") { phone.pingsAnswered.get() >= 3 }
        assertTrue(core.connection.state.value.isConnected)

        // The phone answers the PC's pings; the PC must answer the phone's too.
        val pingId = phone.send(MessageType.PING)
        assertEquals(pingId, phone.expect(MessageType.PONG).re)

        // A phone that stops answering is dropped.
        phone.answerPings = false
        eventually("silent phone dropped", 5_000) { !core.connection.state.value.isConnected }
        phone.disconnect()

        // ...and can come back.
        val again = phone(phone.phoneId)
        assertTrue(again.connect(key, "reconnect", core.pairing.pcId) is TestPhone.AuthResult.Ok)
        eventually("reconnected") { core.connection.state.value.isConnected }
    }

    @Test
    fun portProbeDoesNotDisturbSession() = runBlocking {
        startCore(Timing(authTimeout = 1.seconds))
        val (phone, _) = pairedPhone()

        // What the phone's scanner does: TCP connect, then close without a word.
        repeat(3) {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
        }
        // A WebSocket that never says hello, and one that says hello but never authenticates.
        val probeScope = CoroutineScope(Dispatchers.IO)
        probeScope.launch { openWebSocket(port, sayHello = false) }
        probeScope.launch { openWebSocket(port, sayHello = true) }
        delay(1_500)   // past the auth timeout
        probeScope.cancel()

        assertTrue(core.connection.state.value.isConnected)
        assertEquals(phone.phoneId, core.connection.phone.value?.deviceId)
        // The session still works both ways.
        phone.send(MessageType.DEVICE_STATUS, MessageCodec.toJson(DeviceStatus(57, charging = false, plugged = false, network = "5G")))
        eventually("status arrives") { core.connection.phoneStatus.value?.battery == 57 }
        val pingId = phone.send(MessageType.PING)
        assertEquals(pingId, phone.expect(MessageType.PONG).re)
        assertFalse(phone.isClosed)
    }

    @Test
    fun newerConnectionReplacesOlderOnlyAfterAuth() = runBlocking {
        startCore()
        val (first, key) = pairedPhone()
        val second = phone(first.phoneId)
        assertTrue(second.connect(key, "reconnect", core.pairing.pcId) is TestPhone.AuthResult.Ok)
        eventually("old connection closed") { first.isClosed }
        assertTrue(core.connection.state.value.isConnected)
        val pingId = second.send(MessageType.PING)
        assertEquals(pingId, second.expect(MessageType.PONG).re)
    }

    // MARK: - Features

    private fun notification(key: String, app: String = "com.whatsapp", title: String = "Alex", text: String = "Hi",
                             postedAt: Long = System.currentTimeMillis(), alert: Boolean? = true) =
        PhoneNotification(key = key, packageName = app, appName = app.substringAfterLast('.').replaceFirstChar { it.uppercase() },
            title = title, text = text, postedAt = postedAt, clearable = true, icon = null,
            actions = listOf(PhoneNotification.Action(0, "Reply", true), PhoneNotification.Action(1, "Mark as read", false)),
            alert = alert, latestMessage = null)

    @Test
    fun notificationsStayInSync() = runBlocking {
        startCore()
        val (phone, _) = pairedPhone()

        phone.send(NotificationMessage.LIST, MessageCodec.toJson(NotificationListPayload(true, listOf(
            notification("a", postedAt = 1_000), notification("b", app = "com.google.gmail", title = "Mail", postedAt = 2_000),
        ))))
        eventually("list") { core.notifications.items.value.map { it.key } == listOf("b", "a") }
        assertEquals(true, core.notifications.accessGranted.value)
        assertTrue(banners.isEmpty(), "a snapshot doesn't pop banners")

        phone.send(NotificationMessage.POSTED, MessageCodec.toJson(NotificationPostedPayload(notification("c", text = "New!"))))
        eventually("posted") { core.notifications.items.value.firstOrNull()?.key == "c" }
        eventually("banner") { banners.any { it.id == "c" && it.body == "New!" } }

        // Same content again: no new banner. Changed content: banner. alert=false: none.
        phone.send(NotificationMessage.POSTED, MessageCodec.toJson(NotificationPostedPayload(notification("c", text = "New!"))))
        phone.send(NotificationMessage.POSTED, MessageCodec.toJson(NotificationPostedPayload(notification("c", text = "Newer"))))
        phone.send(NotificationMessage.POSTED, MessageCodec.toJson(NotificationPostedPayload(notification("d", text = "quiet", alert = false))))
        eventually("updates") { core.notifications.items.value.map { it.key } == listOf("d", "c", "b", "a") }
        assertEquals(listOf("New!", "Newer"), banners.filter { it.id == "c" }.map { it.body })
        assertTrue(banners.none { it.id == "d" })

        // Muted apps are hidden and silent.
        core.notifications.setMuted("com.google.gmail", true)
        eventually("muted hidden") { core.notifications.items.value.none { it.packageName == "com.google.gmail" } }
        phone.send(NotificationMessage.POSTED, MessageCodec.toJson(NotificationPostedPayload(notification("e", app = "com.google.gmail", text = "spam"))))
        eventually("muted stored") { core.notifications.allItems.value.any { it.key == "e" } }
        assertTrue(banners.none { it.id == "e" })

        phone.send(NotificationMessage.REMOVED, MessageCodec.toJson(NotificationKeyPayload("a")))
        eventually("removed") { core.notifications.allItems.value.none { it.key == "a" } }

        // Reply and dismiss go to the phone.
        val c = core.notifications.items.value.first { it.key == "c" }
        core.notifications.reply("  On my way  ", c)
        val action = phone.expect(NotificationMessage.ACTION)
        assertEquals("c", action.payload.stringField("key"))
        assertEquals("On my way", action.payload.stringField("text"))
        core.notifications.dismiss(c)
        assertEquals("c", phone.expect(NotificationMessage.DISMISS).payload.stringField("key"))

        // Unknown and mirror_* types are ignored; the connection stays up.
        phone.send("mirror_state", JsonObject(mapOf("state" to JsonPrimitive("active"))))
        phone.send("some_future_type", JsonObject(emptyMap()))
        val pingId = phone.send(MessageType.PING)
        assertEquals(pingId, phone.expect(MessageType.PONG).re)
        assertTrue(core.connection.state.value.isConnected)
    }

    private fun call(state: PhoneCall.State, id: String = "call-1", reason: PhoneCall.EndedReason? = null, talk: Int? = null) =
        PhoneCall(callId = id, direction = PhoneCall.Direction.INCOMING, number = "+91 98765 43210", name = "Alex",
            photo = null, state = state, startedAt = null, endedReason = reason, talkSeconds = talk)

    @Test
    fun callsAndHistory() = runBlocking {
        startCore()
        val (phone, _) = pairedPhone()
        phone.send(CallMessage.ACCESS, JsonObject(mapOf("callState" to JsonPrimitive(true), "callerNumber" to JsonPrimitive(true),
            "callerName" to JsonPrimitive(true), "control" to JsonPrimitive(true))))
        eventually("access") { core.calls.access.value?.control == true }

        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.RINGING)))
        eventually("ringing") { core.calls.current.value?.state == PhoneCall.State.RINGING }
        assertNull(core.calls.activeSince.value)

        core.calls.answer()
        assertEquals("answer", phone.expect(CallMessage.ACTION).payload.stringField("action"))
        assertEquals("answer", core.calls.pendingAction.value)
        phone.send(CallMessage.ACTION_RESULT, JsonObject(mapOf("action" to JsonPrimitive("answer"), "ok" to JsonPrimitive(true))))
        eventually("action done") { core.calls.pendingAction.value == null }

        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.ACTIVE)))
        eventually("active") { core.calls.activeSince.value != null }

        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.ENDED, reason = PhoneCall.EndedReason.COMPLETED)))
        eventually("ended") { core.calls.current.value == null && core.calls.history.value.size == 1 }

        // The second "ended" carries the call-log talk time and updates the same entry.
        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.ENDED, reason = PhoneCall.EndedReason.COMPLETED, talk = 42)))
        eventually("talk time") { core.calls.history.value.singleOrNull()?.durationSeconds == 42L }
        assertEquals(1, core.calls.history.value.size)

        // A missed call: history and a banner.
        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.RINGING, id = "call-2")))
        phone.send(CallMessage.STATE, MessageCodec.toJson(call(PhoneCall.State.ENDED, id = "call-2", reason = PhoneCall.EndedReason.MISSED)))
        eventually("missed") { core.calls.history.value.size == 2 }
        assertEquals("call-2", core.calls.history.value.first().id)
        assertNull(core.calls.history.value.first().durationSeconds)
        eventually("missed banner") { banners.any { it.title == "Missed call" && it.body == "Alex · +91 98765 43210" } }
    }

    @Test
    fun deviceStatusFindPhoneAndBatteryAlerts() = runBlocking {
        startCore()
        val (phone, _) = pairedPhone(name = "Galaxy")
        phone.send(MessageType.DEVICE_STATUS, MessageCodec.toJson(DeviceStatus(80, charging = false, plugged = true, network = "5G")))
        eventually("status") { core.connection.phoneStatus.value == DeviceStatus(80, false, true, "5G") }
        assertEquals("Plugged in, not charging", core.connection.phoneStatus.value?.chargeText)

        // Old phones don't send `plugged`.
        phone.send(MessageType.DEVICE_STATUS, JsonObject(mapOf("battery" to JsonPrimitive(14), "charging" to JsonPrimitive(false),
            "network" to JsonPrimitive("4G"))))
        eventually("low") { core.connection.phoneStatus.value?.battery == 14 }
        assertNull(core.connection.phoneStatus.value?.plugged)
        eventually("low banner") { banners.count { it.id == "battery-low" } == 1 }
        phone.send(MessageType.DEVICE_STATUS, MessageCodec.toJson(DeviceStatus(13, charging = false)))
        eventually("lower") { core.connection.phoneStatus.value?.battery == 13 }
        assertEquals(1, banners.count { it.id == "battery-low" }, "once per cycle")
        phone.send(MessageType.DEVICE_STATUS, MessageCodec.toJson(DeviceStatus(100, charging = true, plugged = true)))
        eventually("full banner") { banners.any { it.id == "battery-full" && "Galaxy" in it.body } }

        core.connection.ringPhone(true)
        assertEquals(true, phone.expect(MessageType.FIND_PHONE).decode<FindPhoneRingPayload>().ring)
        eventually("ringing") { core.connection.phoneRinging.value }
        phone.send(MessageType.FIND_PHONE_STATE, MessageCodec.toJson(FindPhoneStatePayload(false)))
        eventually("stopped") { !core.connection.phoneRinging.value }
    }

    @Test
    fun clipboardBothWays() = runBlocking {
        clipboard.text = "already there"
        startCore()
        val (phone, _) = pairedPhone()

        // Phone → PC: applied and acknowledged.
        val updateId = phone.send(ClipboardMessage.UPDATE, MessageCodec.toJson(ClipboardUpdatePayload("hello from phone")))
        val ack = phone.expect(ClipboardMessage.ACK)
        assertEquals(updateId, ack.re)
        assertTrue(ack.decode<ClipboardAckPayload>().ok)
        assertEquals("hello from phone", clipboard.text)

        // Text already on the clipboard at connect, and the phone's own text, aren't sent.
        assertFalse(phone.receivesWithin(ClipboardMessage.UPDATE, 1_500))

        // PC → phone: a new copy is sent.
        clipboard.text = "copied on the PC"
        val update = phone.expect(ClipboardMessage.UPDATE, 3_000)
        assertEquals("copied on the PC", update.decode<ClipboardUpdatePayload>().text)
        phone.send(ClipboardMessage.ACK, MessageCodec.toJson(ClipboardAckPayload(true)), re = update.id)
        eventually("delivered") {
            core.clipboard.history.value.firstOrNull()?.status == ClipboardService.Entry.Status.Delivered
        }

        // Turned off: nothing is sent.
        core.clipboard.setAutoSend(false)
        clipboard.text = "private"
        assertFalse(phone.receivesWithin(ClipboardMessage.UPDATE, 1_500))
    }

    // MARK: - Files

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Sends a file the way Android's FileTransfers does. */
    private suspend fun phoneSendsFile(phone: TestPhone, id: String, name: String, data: ByteArray) {
        phone.send(FileMessage.OFFER, MessageCodec.toJson(FileOfferPayload(id, name, data.size.toLong(), "application/octet-stream")))
        val accept = phone.expect(FileMessage.ACCEPT).decode<FileAcceptPayload>()
        assertEquals(id, accept.transferId)
        var offset = accept.offset
        while (offset < data.size) {
            val length = minOf(FileTransferService.CHUNK_SIZE, data.size - offset.toInt())
            val header = WireJson.encodeToString(FileChunkHeader.serializer(), FileChunkHeader(transferId = id, offset = offset))
            phone.sendBinary(header, data.copyOfRange(offset.toInt(), offset.toInt() + length))
            offset += length
        }
        phone.send(FileMessage.COMPLETE, MessageCodec.toJson(FileCompletePayload(id, sha256(data))))
    }

    @Test
    fun fileFromPhoneToPc() = runBlocking {
        startCore()
        val (phone, _) = pairedPhone()
        val data = Random(1).nextBytes(2_500_000)   // ~10 chunks, two progress acks

        phoneSendsFile(phone, "t-1", "holiday photo.jpg", data)
        val progress = mutableListOf<Long>()
        while (true) {
            val p = phone.expect(FileMessage.PROGRESS).decode<FileProgressPayload>()
            progress += p.received
            if (p.received == data.size.toLong()) break
        }
        assertTrue(progress.size >= 3, "acks every 1 MiB and at the end: $progress")
        val done = phone.expect(FileMessage.DONE).decode<FileDonePayload>()
        assertTrue(done.ok, done.message)

        val saved = File(dir, "Downloads/NotifyBridge/holiday photo.jpg")
        assertContentEquals(data, saved.readBytes())
        val transfer = core.files.transfers.value.single()
        assertEquals(Transfer.Status.Completed, transfer.status)
        assertEquals(saved.canonicalFile, transfer.file?.canonicalFile)
        eventually("banner") { banners.any { it.title == "File received from phone" } }
        assertTrue(File(dir, "data/Partial").listFiles().orEmpty().isEmpty(), "no partial file left")

        // Same name again gets " (2)".
        phoneSendsFile(phone, "t-2", "holiday photo.jpg", data.copyOf(1000))
        assertTrue(phone.expect(FileMessage.DONE).decode<FileDonePayload>().ok)
        assertContentEquals(data.copyOf(1000), File(dir, "Downloads/NotifyBridge/holiday photo (2).jpg").readBytes())

        // A damaged file is rejected and not saved.
        phone.send(FileMessage.OFFER, MessageCodec.toJson(FileOfferPayload("t-3", "bad.bin", 10, "application/octet-stream")))
        phone.expect(FileMessage.ACCEPT)
        phone.sendBinary(WireJson.encodeToString(FileChunkHeader.serializer(), FileChunkHeader(transferId = "t-3", offset = 0)), ByteArray(10))
        phone.send(FileMessage.COMPLETE, MessageCodec.toJson(FileCompletePayload("t-3", sha256(ByteArray(10) { 1 }))))
        val bad = phone.expect(FileMessage.DONE).decode<FileDonePayload>()
        assertFalse(bad.ok)
        assertFalse(File(dir, "Downloads/NotifyBridge/bad.bin").exists())
    }

    @Test
    fun fileFromPcToPhone() = runBlocking {
        startCore()
        val (phone, _) = pairedPhone()
        val data = Random(2).nextBytes(5_300_000)   // more than the 4 MiB window
        val source = File(dir, "report.pdf").apply { writeBytes(data) }

        assertEquals(1, core.files.send(listOf(source, File(dir, "missing.txt"), dir)))
        val offer = phone.expect(FileMessage.OFFER, 10_000).decode<FileOfferPayload>()
        assertEquals("report.pdf", offer.name)
        assertEquals(data.size.toLong(), offer.size)
        phone.send(FileMessage.ACCEPT, MessageCodec.toJson(FileAcceptPayload(offer.transferId, 0)))

        // Receive like the phone: append in order, ack every 1 MiB.
        val received = ByteArrayOutputStream()
        var lastAck = 0L
        while (received.size() < data.size) {
            val (headerJson, payload) = withTimeout(10_000) { phone.binaries.receive() }
            val header = WireJson.decodeFromString(FileChunkHeader.serializer(), headerJson)
            assertEquals("file_chunk", header.type)
            assertEquals(offer.transferId, header.transferId)
            assertEquals(received.size().toLong(), header.offset)
            received.write(payload)
            if (received.size() - lastAck >= 1024 * 1024) {
                lastAck = received.size().toLong()
                phone.send(FileMessage.PROGRESS, MessageCodec.toJson(FileProgressPayload(offer.transferId, lastAck)))
            }
        }
        phone.send(FileMessage.PROGRESS, MessageCodec.toJson(FileProgressPayload(offer.transferId, received.size().toLong())))
        val complete = phone.expect(FileMessage.COMPLETE).decode<FileCompletePayload>()
        assertEquals(sha256(received.toByteArray()), complete.sha256)
        assertContentEquals(data, received.toByteArray())
        eventually("verifying") { core.files.transfers.value.single().status == Transfer.Status.Verifying }
        phone.send(FileMessage.DONE, MessageCodec.toJson(FileDonePayload(offer.transferId, true)))
        eventually("completed") { core.files.transfers.value.single().status == Transfer.Status.Completed }
        assertEquals(1f, core.files.transfers.value.single().fraction)
    }

    @Test
    fun pcToPhoneTransferResumesAfterReconnect() = runBlocking {
        startCore()
        val (phone, key) = pairedPhone()
        val data = Random(3).nextBytes(1_000_000)
        val source = File(dir, "video.mp4").apply { writeBytes(data) }
        core.files.send(listOf(source))
        val offer = phone.expect(FileMessage.OFFER, 10_000).decode<FileOfferPayload>()
        phone.send(FileMessage.ACCEPT, MessageCodec.toJson(FileAcceptPayload(offer.transferId, 0)))
        val first = withTimeout(5_000) { phone.binaries.receive() }.second
        phone.disconnect()
        eventually("waiting") { core.files.transfers.value.single().status is Transfer.Status.Waiting }

        // The phone kept the first chunk; the PC offers the same transfer again.
        val again = phone(phone.phoneId)
        assertTrue(again.connect(key, "reconnect", core.pairing.pcId) is TestPhone.AuthResult.Ok)
        val reoffer = again.expect(FileMessage.OFFER, 10_000).decode<FileOfferPayload>()
        assertEquals(offer.transferId, reoffer.transferId)
        again.send(FileMessage.ACCEPT, MessageCodec.toJson(FileAcceptPayload(offer.transferId, first.size.toLong())))
        val rest = ByteArrayOutputStream().apply { write(first) }
        while (rest.size() < data.size) {
            val (headerJson, payload) = withTimeout(5_000) { again.binaries.receive() }
            assertEquals(rest.size().toLong(), WireJson.decodeFromString(FileChunkHeader.serializer(), headerJson).offset)
            rest.write(payload)
        }
        assertContentEquals(data, rest.toByteArray())
        assertEquals(sha256(data), again.expect(FileMessage.COMPLETE).decode<FileCompletePayload>().sha256)
        again.send(FileMessage.DONE, MessageCodec.toJson(FileDonePayload(offer.transferId, true)))
        eventually("completed") { core.files.transfers.value.single().status == Transfer.Status.Completed }
    }

    @Test
    fun acceptsAnyPath() = runBlocking {
        startCore()
        val offer = parseQr(core.pairing.startPairing("127.0.0.1").url)
        val phone = phone()
        assertTrue(phone.connect(offer.secret, "pair", offer.pcId, path = "/") is TestPhone.AuthResult.Ok)
        assertNotNull(core.connection.phone.value)
    }

    @Test
    fun reportsPortInUseAndRetries() = runBlocking {
        val blocker = ServerSocket()
        blocker.bind(InetSocketAddress("0.0.0.0", 0))
        port = blocker.localPort
        core = NotifyBridgeCore(
            paths = AppPaths(File(dir, "data"), File(dir, "Downloads/NotifyBridge")),
            port = port,
            secrets = FileSecretStore(File(dir, "data/Keys")),
            clipboardAccess = clipboard,
            banners = { banners += it },
            timing = Timing(listenerRetryDelay = 300.milliseconds),
        )
        core.start()
        eventually("failed") { core.connection.state.value is ConnectionState.Failed }
        assertTrue("in use" in (core.connection.state.value as ConnectionState.Failed).reason)
        blocker.close()
        eventually("listening after retry") { core.connection.state.value == ConnectionState.WaitingForPhone }
        val (phone, _) = pairedPhone()
        assertFalse(phone.isClosed)
    }

    @Test
    fun windowsSafeFileNames() {
        assertEquals("a-b-c.txt", FileTransferService.safeName("a/b\\c.txt"))
        assertEquals("_CON.txt", FileTransferService.safeName("CON.txt"))
        assertEquals("report", FileTransferService.safeName("report. . "))
        assertEquals("what- yes-.jpg", FileTransferService.safeName("what? yes*.jpg"))
    }
}

/** Polls until [condition] holds, or fails after [timeoutMs]. */
suspend fun eventually(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
        if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for: $what")
        delay(20)
    }
}

private fun JsonObject.stringField(name: String) = (this[name] as? JsonPrimitive)?.content

/** Opens a WebSocket that never authenticates (optionally saying hello first) and holds it open. */
private suspend fun openWebSocket(port: Int, sayHello: Boolean) {
    val client = HttpClient(CIO) { install(WebSockets) }
    try {
        val ws = client.webSocketSession(host = "127.0.0.1", port = port, path = "/notifybridge")
        if (sayHello) {
            ws.send(Frame.Text(MessageCodec.encode(MessageType.HELLO, MessageCodec.toJson(
                HelloPayload(deviceId = "probe", platform = "android", nonce = Base64.getEncoder().encodeToString(ByteArray(32)))))))
        }
        for (frame in ws.incoming) { /* the PC's hello, then the close after the auth timeout */ }
    } finally {
        client.close()
    }
}
