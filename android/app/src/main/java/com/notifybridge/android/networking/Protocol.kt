package com.notifybridge.android.networking

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * NotifyBridge wire protocol v1. Keep in sync with protocol/PROTOCOL.md
 * and the Mac's Protocol/Envelope.swift.
 *
 * Every message is a JSON envelope:
 * {"v":1,"id":"<uuid>","type":"<type>","ts":<epoch ms>,"re":"<id>"?,"payload":{...}}
 */
object Protocol {
    const val VERSION = NetworkConfig.PROTOCOL_VERSION

    object Type {
        const val HELLO = "hello"
        const val AUTH = "auth"
        const val AUTH_OK = "auth_ok"
        const val SEALED = "sealed"
        const val PING = "ping"
        const val PONG = "pong"
        const val ERROR = "error"

        // Notifications
        const val NOTIFICATION_LIST = "notification_list"
        const val NOTIFICATION_POSTED = "notification_posted"
        const val NOTIFICATION_REMOVED = "notification_removed"
        const val NOTIFICATION_DISMISS = "notification_dismiss"
        const val NOTIFICATION_ACTION = "notification_action"
        const val NOTIFICATION_ACTION_RESULT = "notification_action_result"

        // CallBridge
        const val CALL_ACCESS = "call_access"
        const val CALL_STATE = "call_state"
        const val CALL_ACTION = "call_action"
        const val CALL_ACTION_RESULT = "call_action_result"

        // Clipboard
        const val CLIPBOARD_UPDATE = "clipboard_update"
        const val CLIPBOARD_ACK = "clipboard_ack"
    }

    object ErrorCode {
        const val BAD_MESSAGE = "bad_message"
        const val UNSUPPORTED_VERSION = "unsupported_version"
        const val UNKNOWN_TYPE = "unknown_type"
        const val NOT_PAIRED = "not_paired"
        const val NOT_PAIRING = "not_pairing"
        const val AUTH_FAILED = "auth_failed"
    }

    data class Envelope(
        val v: Int,
        val id: String,
        val type: String,
        val ts: Long,
        val re: String?,
        val payload: JSONObject,
    )

    fun encode(type: String, payload: JSONObject = JSONObject(), re: String? = null): String =
        JSONObject().apply {
            put("v", VERSION)
            put("id", UUID.randomUUID().toString())
            put("type", type)
            put("ts", System.currentTimeMillis())
            if (re != null) put("re", re)
            put("payload", payload)
        }.toString()

    /** Throws [org.json.JSONException] if [text] is not a valid envelope. */
    fun decode(text: String): Envelope {
        val o = JSONObject(text)
        return Envelope(
            v = o.getInt("v"),
            id = o.getString("id"),
            type = o.getString("type"),
            ts = o.getLong("ts"),
            re = if (o.has("re") && !o.isNull("re")) o.getString("re") else null,
            payload = o.optJSONObject("payload") ?: JSONObject(),
        )
    }

    fun helloPayload(
        deviceId: String,
        deviceName: String,
        model: String,
        appVersion: String,
        nonce: String,
        capabilities: List<String> = emptyList(),
    ): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("model", model)
        put("platform", "android")
        put("appVersion", appVersion)
        put("capabilities", JSONArray(capabilities))
        put("nonce", nonce)
    }

    fun authPayload(deviceId: String, mode: String, proof: String): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("mode", mode)
        put("proof", proof)
    }

    fun sealedPayload(seq: Long, box: String): JSONObject = JSONObject().apply {
        put("seq", seq)
        put("box", box)
    }

    fun errorPayload(code: String, message: String): JSONObject = JSONObject().apply {
        put("code", code)
        put("message", message)
    }
}
