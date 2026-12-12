package com.tellora.android.calls

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.tellora.android.networking.BridgeClient
import com.tellora.android.networking.Protocol
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Watches cellular (SIM) calls and reports them to the Mac; answers, declines
 * and ends calls on the Mac's request. Calls made through apps such as
 * WhatsApp are left alone (see [isSimCall]).
 *
 * Uses the phone-state broadcast (state + number with READ_CALL_LOG) and
 * TelecomManager.acceptRingingCall/endCall (ANSWER_PHONE_CALLS). Both are
 * deprecated in favour of InCallService / CallScreeningService, which
 * would need Tellora to replace the phone app or the spam filter.
 */
object CallMonitor {

    private const val TAG = "Tellora"

    /** The call in progress, as last reported to the Mac. */
    data class Call(
        val id: String,
        val direction: String,          // "incoming" | "outgoing"
        val number: String?,
        val name: String?,
        val photo: String?,             // base64 JPEG thumbnail
        var state: String,              // "ringing" | "dialing" | "active" | "ended"
        var startedAt: Long? = null,    // when an incoming call was answered, epoch ms
        var endedReason: String? = null, // "missed" | "declined" | "no_answer" | "completed"
        var talkSeconds: Long? = null,  // from the call log, once ended
        val createdAt: Long = System.currentTimeMillis(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("callId", id)
            .put("direction", direction)
            .put("number", number ?: JSONObject.NULL)
            .put("name", name ?: JSONObject.NULL)
            .put("photo", photo ?: JSONObject.NULL)
            .put("state", state)
            .put("startedAt", startedAt ?: JSONObject.NULL)
            .put("endedReason", endedReason ?: JSONObject.NULL)
            .put("talkSeconds", talkSeconds ?: JSONObject.NULL)
    }

    @Volatile
    var current: Call? = null
        private set
    private var declinedByUser = false
    private var lastState: String? = null
    private var receiver: BroadcastReceiver? = null
    private lateinit var appContext: Context

    val permissions = listOf(
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.READ_CONTACTS,
    )

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    /** Payload for `call_access`: what the Mac can expect to work. */
    fun accessJson(): JSONObject = JSONObject()
        .put("callState", granted(Manifest.permission.READ_PHONE_STATE))
        .put("callerNumber", granted(Manifest.permission.READ_CALL_LOG))
        .put("callerName", granted(Manifest.permission.READ_CONTACTS))
        .put("control", granted(Manifest.permission.ANSWER_PHONE_CALLS))

    fun start(context: Context) {
        appContext = context.applicationContext
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onPhoneState(intent)
        }
        ContextCompat.registerReceiver(
            appContext, r, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED // sent by the system
        )
        receiver = r
        Log.i(TAG, "Call monitor started")
    }

    fun stop() {
        receiver?.let { appContext.unregisterReceiver(it) }
        receiver = null
    }

    // MARK: State machine

    @Suppress("DEPRECATION")
    private fun onPhoneState(intent: Intent) {
        // With READ_CALL_LOG the system sends each change twice, once with the
        // number; use that one. Without it, there is only the number-less one.
        val hasNumberAccess = granted(Manifest.permission.READ_CALL_LOG)
        if (hasNumberAccess && !intent.hasExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)) return
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.takeIf { it.isNotBlank() }
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        if (state == lastState) return
        lastState = state
        Log.i(TAG, "Phone state: $state")

        // Calls from apps (WhatsApp, Telegram, Meet…) that register with Android's
        // call system change the phone state too, but they have no phone number
        // and can't be answered from here, and the app usually has its own Mac
        // app showing the call. Only SIM calls go to the Mac.
        if (state != TelephonyManager.EXTRA_STATE_IDLE && current == null && number == null && !isSimCall()) {
            Log.i(TAG, "Not a SIM call (an app's call); not reporting it")
            return
        }

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                declinedByUser = false
                current = newCall("incoming", number, "ringing")
                report()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                val call = current
                if (call != null && call.state == "ringing") {
                    call.state = "active"
                    call.startedAt = System.currentTimeMillis()
                } else if (call == null) {
                    // Outgoing. Android doesn't tell ordinary apps when the other
                    // side answers (that needs the privileged
                    // READ_PRECISE_PHONE_STATE), so it stays "dialing" until it ends.
                    current = newCall("outgoing", number, "dialing")
                }
                report()
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                val call = current ?: return
                current = null
                val wasState = call.state
                call.state = "ended"
                call.endedReason = when {
                    wasState == "active" -> "completed"
                    wasState == "dialing" -> "completed" // refined from the call log below
                    declinedByUser -> "declined"
                    else -> "missed"
                }
                report(call)
                if (wasState == "ringing") return
                // The call log has the real talk time (from pickup), but it's
                // written just after the call ends: send a second "ended" with it.
                Thread {
                    Thread.sleep(1500)
                    call.talkSeconds = talkSeconds(call)
                    if (call.direction == "outgoing" && call.talkSeconds == 0L) call.endedReason = "no_answer"
                    report(call)
                }.start()
            }
        }
    }

    /** True while Android has a SIM (cellular) call ringing or in progress, not just an app's call. */
    @SuppressLint("MissingPermission")
    private fun isSimCall(): Boolean = try {
        appContext.getSystemService(TelecomManager::class.java).isInManagedCall
    } catch (e: SecurityException) {
        true   // can't tell: report it, as before
    }

    private fun report(call: Call? = current) {
        call?.let { BridgeClient.sendIfConnected(Protocol.Type.CALL_STATE, it.toJson()) }
    }

    /** Connected seconds for [call] from the call log, or null if unavailable. */
    private fun talkSeconds(call: Call): Long? {
        if (!granted(Manifest.permission.READ_CALL_LOG)) return null
        val type = if (call.direction == "outgoing") CallLog.Calls.OUTGOING_TYPE else CallLog.Calls.INCOMING_TYPE
        return try {
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.DURATION),
                "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.TYPE} = ?",
                arrayOf((call.createdAt - 10_000).toString(), type.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        } catch (e: Exception) {
            Log.w(TAG, "Call log lookup failed: $e")
            null
        }
    }

    private fun newCall(direction: String, number: String?, state: String): Call {
        val contact = number?.let { lookupContact(it) }
        return Call(UUID.randomUUID().toString(), direction, number, contact?.first, contact?.second, state)
    }

    /** Contact name and photo thumbnail for a number, if READ_CONTACTS is granted. */
    private fun lookupContact(number: String): Pair<String, String?>? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            appContext.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI),
                null, null, null
            )?.use { c ->
                if (!c.moveToFirst()) return null
                val name = c.getString(0) ?: return null
                val photo = c.getString(1)?.let { loadPhoto(Uri.parse(it)) }
                name to photo
            }
        } catch (e: Exception) {
            Log.w(TAG, "Contact lookup failed: $e")
            null
        }
    }

    private fun loadPhoto(uri: Uri): String? = try {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(appContext.contentResolver, uri))
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    // MARK: Control

    /** Runs "answer", "decline" or "end". Returns an error message or null. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun perform(action: String): String? {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return "Allow Tellora to manage calls on the phone (Phone permission)."
        }
        val telecom = appContext.getSystemService(TelecomManager::class.java)
        val call = current
        return try {
            when (action) {
                "answer" -> {
                    if (call?.state != "ringing") return "No call is ringing."
                    telecom.acceptRingingCall()
                    null
                }
                "decline", "end" -> {
                    if (call == null) return "There's no call to end."
                    if (call.state == "ringing") declinedByUser = true
                    if (telecom.endCall()) null else "The phone wouldn't end the call."
                }
                else -> "Unknown call action '$action'."
            }
        } catch (e: SecurityException) {
            "The phone refused: ${e.message}"
        }
    }
}
