package com.notifybridge.windows.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.serializer
import java.util.UUID

/**
 * NotifyBridge wire protocol v1. Keep in sync with protocol/PROTOCOL.md, the
 * Mac's Protocol/Envelope.swift and Android's Protocol.kt.
 *
 * Every message is a JSON envelope:
 * {"v":1,"id":"<uuid>","type":"<type>","ts":<epoch ms>,"re":"<id>"?,"payload":{...}}
 */
object ProtocolInfo {
    const val VERSION = 1
    /** The phone only ever scans this port (MacLocator), so it can't change in production. */
    const val PORT = 8765
    /** The phone connects to ws://<pc-address>:8765/notifybridge; the PC accepts any path. */
    const val PATH = "/notifybridge"
    const val MAX_FRAME = 16L * 1024 * 1024
}

/** Message types of the connection itself. Features define their own (see the services). */
object MessageType {
    const val HELLO = "hello"
    const val AUTH = "auth"
    const val AUTH_OK = "auth_ok"
    const val SEALED = "sealed"
    const val PING = "ping"
    const val PONG = "pong"
    const val ERROR = "error"
    const val DEVICE_STATUS = "device_status"
    const val FIND_PHONE = "find_phone"
    const val FIND_PHONE_STATE = "find_phone_state"
}

object ErrorCode {
    const val BAD_MESSAGE = "bad_message"
    const val UNSUPPORTED_VERSION = "unsupported_version"
    const val UNKNOWN_TYPE = "unknown_type"
    const val NOT_PAIRING = "not_pairing"
    const val NOT_PAIRED = "not_paired"
    const val AUTH_FAILED = "auth_failed"
    const val NOT_A_PHONE = "not_a_phone"
}

/** JSON settings shared by the whole app: lenient on input, compact on output. */
val WireJson = Json {
    ignoreUnknownKeys = true      // newer phones may add fields
    explicitNulls = false         // omit nulls, like Swift's Codable
    encodeDefaults = true
    coerceInputValues = true
}

data class Envelope(
    val v: Int,
    val id: String,
    val type: String,
    val ts: Long,
    val re: String?,
    val payload: JsonObject,
) {
    inline fun <reified T> decode(): T = WireJson.decodeFromJsonElement(serializer<T>(), payload)

    companion object {
        fun create(type: String, payload: JsonObject = JsonObject(emptyMap()), re: String? = null) = Envelope(
            v = ProtocolInfo.VERSION,
            id = UUID.randomUUID().toString().uppercase(),
            type = type,
            ts = System.currentTimeMillis(),
            re = re,
            payload = payload,
        )
    }
}

class MalformedMessage(detail: String) : Exception("Malformed message: $detail")
class UnsupportedVersion(val version: Int) :
    Exception("The phone uses protocol version $version; this PC supports version ${ProtocolInfo.VERSION}. Update both apps.")

object MessageCodec {

    fun encode(envelope: Envelope): String = buildJsonObject {
        put("v", JsonPrimitive(envelope.v))
        put("id", JsonPrimitive(envelope.id))
        put("type", JsonPrimitive(envelope.type))
        put("ts", JsonPrimitive(envelope.ts))
        envelope.re?.let { put("re", JsonPrimitive(it)) }
        put("payload", envelope.payload)
    }.toString()

    fun encode(type: String, payload: JsonObject = JsonObject(emptyMap()), re: String? = null): String =
        encode(Envelope.create(type, payload, re))

    /**
     * Parses an envelope. Throws [MalformedMessage] if it isn't one, and
     * [UnsupportedVersion] if `v` isn't ours. Unknown types are returned as-is.
     */
    fun decode(text: String): Envelope {
        val root = try {
            WireJson.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw MalformedMessage(text.take(120))
        }
        fun field(name: String) = (root[name] as? JsonPrimitive)
        val v = field("v")?.intOrNull ?: throw MalformedMessage("no v")
        val id = field("id")?.takeIf { it.isString }?.content ?: throw MalformedMessage("no id")
        val type = field("type")?.takeIf { it.isString }?.content ?: throw MalformedMessage("no type")
        val ts = field("ts")?.longOrNull ?: throw MalformedMessage("no ts")
        if (v != ProtocolInfo.VERSION) throw UnsupportedVersion(v)
        val re = field("re")?.takeIf { it.isString }?.content
        val payload = root["payload"] as? JsonObject ?: JsonObject(emptyMap())
        return Envelope(v, id, type, ts, re, payload)
    }

    fun <T> toJson(serializer: KSerializer<T>, value: T): JsonObject =
        WireJson.encodeToJsonElement(serializer, value).jsonObject

    inline fun <reified T> toJson(value: T): JsonObject = toJson(serializer<T>(), value)
}

fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

// MARK: - Connection payloads

/** `hello`: sent by both sides right after the WebSocket opens (unencrypted). */
@Serializable
data class HelloPayload(
    val deviceId: String,
    val deviceName: String = "",
    val model: String = "",
    /** "android" | "macos" | "windows". The phone only reads deviceId, nonce, deviceName and model. */
    val platform: String = "",
    val appVersion: String = "",
    val capabilities: List<String> = emptyList(),
    /** 32 random bytes, base64. Fresh for every connection. */
    val nonce: String = "",
)

/** `auth`: phone → PC. Proves the phone holds the pairing key. */
@Serializable
data class AuthPayload(val deviceId: String, val mode: String, val proof: String)

/** `auth_ok`: PC → phone. Proves the PC holds the same key. */
@Serializable
data class AuthOkPayload(val proof: String)

/** `sealed`: an encrypted envelope. Everything after `auth_ok` is sealed. */
@Serializable
data class SealedPayload(val seq: Long, val box: String)

@Serializable
data class ErrorPayload(val code: String, val message: String = "")

// MARK: - Device status and find my phone

/** `device_status`: phone → PC, the phone's battery and network. */
@Serializable
data class DeviceStatus(
    val battery: Int,
    val charging: Boolean,
    /** A charger is connected (it may not be charging: full, or battery protection). Missing before 1.0.7. */
    val plugged: Boolean? = null,
    /** "5G", "4G", "3G", "2G", "Wi-Fi calling", or null. */
    val network: String? = null,
) {
    val chargeText: String
        get() = when {
            charging -> "Charging"
            plugged == true -> "Plugged in, not charging"
            else -> "Not charging"
        }
}

@Serializable
data class FindPhoneRingPayload(val ring: Boolean)

@Serializable
data class FindPhoneStatePayload(val ringing: Boolean)

// MARK: - Notifications

/** One Android notification, as the phone sends it (PROTOCOL.md, "Notifications"). */
@Serializable
data class PhoneNotification(
    val key: String,
    val packageName: String = "",
    val appName: String = "",
    val title: String = "",
    val text: String = "",
    /** Milliseconds since the Unix epoch. */
    val postedAt: Long = 0,
    val clearable: Boolean = true,
    /** The app's icon: a base64 PNG, or null. */
    val icon: String? = null,
    val actions: List<Action> = emptyList(),
    /** Whether this post alerts on the phone (null from older phones: treat as true). */
    val alert: Boolean? = null,
    /** For chats: the newest message, used as the banner text. */
    val latestMessage: String? = null,
) {
    @Serializable
    data class Action(val index: Int, val title: String = "", val reply: Boolean = false)

    val replyAction: Action? get() = actions.firstOrNull { it.reply }
    val buttonActions: List<Action> get() = actions.filter { !it.reply }
}

object NotificationMessage {
    const val LIST = "notification_list"
    const val POSTED = "notification_posted"
    const val REMOVED = "notification_removed"
    const val DISMISS = "notification_dismiss"
    const val ACTION = "notification_action"
    const val ACTION_RESULT = "notification_action_result"
}

@Serializable
data class NotificationListPayload(val access: Boolean = true, val notifications: List<PhoneNotification> = emptyList())

@Serializable
data class NotificationPostedPayload(val notification: PhoneNotification)

@Serializable
data class NotificationKeyPayload(val key: String)

@Serializable
data class NotificationActionPayload(val key: String, val actionIndex: Int, val text: String? = null)

@Serializable
data class NotificationActionResultPayload(
    val key: String = "",
    /** -1 for a dismiss. */
    val actionIndex: Int = -1,
    val ok: Boolean,
    val message: String? = null,
)

// MARK: - CallBridge

/** A cellular call on the phone (PROTOCOL.md, "CallBridge"). */
@Serializable
data class PhoneCall(
    val callId: String,
    val direction: Direction = Direction.INCOMING,
    val number: String? = null,
    val name: String? = null,
    /** Contact photo: base64 JPEG, or null. */
    val photo: String? = null,
    val state: State,
    /** When the call was answered (phone clock, epoch ms). The PC times calls with its own clock. */
    val startedAt: Long? = null,
    val endedReason: EndedReason? = null,
    /** Connected time from the phone's call log, sent with the second `ended`. */
    val talkSeconds: Int? = null,
) {
    /** Outgoing calls stay `dialing` until they end: Android doesn't tell apps when the other side answers. */
    @Serializable
    enum class State {
        @SerialName("ringing") RINGING,
        @SerialName("dialing") DIALING,
        @SerialName("active") ACTIVE,
        @SerialName("ended") ENDED,
    }

    @Serializable
    enum class Direction {
        @SerialName("incoming") INCOMING,
        @SerialName("outgoing") OUTGOING,
    }

    @Serializable
    enum class EndedReason {
        @SerialName("missed") MISSED,
        @SerialName("declined") DECLINED,
        @SerialName("completed") COMPLETED,
        @SerialName("no_answer") NO_ANSWER,
    }

    /** Contact name, else number, else "Unknown caller". */
    val displayName: String get() = name ?: number ?: "Unknown caller"
    /** The number, shown under the name when there is a name. */
    val secondaryText: String? get() = if (name != null) number else null
}

@Serializable
data class CallAccessPayload(
    val callState: Boolean = false,
    val callerNumber: Boolean = false,
    val callerName: Boolean = false,
    val control: Boolean = false,
)

@Serializable
data class CallActionPayload(val action: String)

@Serializable
data class CallActionResultPayload(val action: String = "", val ok: Boolean, val message: String? = null)

object CallMessage {
    const val ACCESS = "call_access"
    const val STATE = "call_state"
    const val ACTION = "call_action"
    const val ACTION_RESULT = "call_action_result"
}

// MARK: - Clipboard

@Serializable
data class ClipboardUpdatePayload(val text: String)

@Serializable
data class ClipboardAckPayload(val ok: Boolean, val message: String? = null)

object ClipboardMessage {
    const val UPDATE = "clipboard_update"
    const val ACK = "clipboard_ack"
}

// MARK: - File transfer

@Serializable
data class FileOfferPayload(val transferId: String, val name: String, val size: Long, val mimeType: String = "application/octet-stream")

@Serializable
data class FileAcceptPayload(val transferId: String, val offset: Long)

@Serializable
data class FileProgressPayload(val transferId: String, val received: Long)

@Serializable
data class FileCompletePayload(val transferId: String, val sha256: String)

@Serializable
data class FileDonePayload(val transferId: String, val ok: Boolean, val message: String? = null)

@Serializable
data class FileCancelPayload(val transferId: String, val reason: String = "")

@Serializable
data class FileChunkHeader(val type: String = "file_chunk", val transferId: String, val offset: Long)

object FileMessage {
    const val OFFER = "file_offer"
    const val ACCEPT = "file_accept"
    const val PROGRESS = "file_progress"
    const val COMPLETE = "file_complete"
    const val DONE = "file_done"
    const val CANCEL = "file_cancel"
    const val CHUNK = "file_chunk"
}
