package com.tellora.android.status

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper
import com.tellora.android.networking.BridgeClient
import com.tellora.android.networking.MacLocator
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reports the phone's battery, mobile network and local networks (Wi-Fi
 * and hotspot address ranges, so the Mac can say when it's on a different
 * one) to the Mac (`device_status`).
 */
object DeviceStatus {

    const val TYPE = "device_status"

    private lateinit var app: Context
    private var receiver: BroadcastReceiver? = null
    private data class Status(
        val battery: Int,
        val charging: Boolean,
        val plugged: Boolean,
        val network: String?,
        val localNetworks: List<String>,
    )
    private val main = Handler(Looper.getMainLooper())

    private var lastSent: Status? = null
    /** The latest ACTION_BATTERY_CHANGED, which is current the moment a charger goes in or out. */
    private var lastBatteryIntent: Intent? = null

    fun start(context: Context) {
        app = context.applicationContext
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) lastBatteryIntent = intent
                sendIfChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        // The sticky battery intent comes back straight away: the state right now.
        lastBatteryIntent = ContextCompat.registerReceiver(app, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = r
    }

    fun stop() {
        receiver?.let { app.unregisterReceiver(it) }
        receiver = null
    }

    /** The current status, for sending right after connecting. */
    fun snapshot(): JSONObject {
        val now = read()
        lastSent = now
        return JSONObject()
            .put("battery", now.battery)
            .put("charging", now.charging)
            .put("plugged", now.plugged)
            .put("network", now.network ?: JSONObject.NULL)
            .put("localNetworks", JSONArray(now.localNetworks))
    }

    /**
     * The phone's networks changed: send the new ranges. Checked again a
     * little later, since a hotspot or Wi-Fi gets its address after the event.
     */
    fun networksChanged() {
        if (!::app.isInitialized) return
        main.post { sendIfChanged() }
        main.postDelayed({ sendIfChanged() }, 3_000)
    }

    private fun sendIfChanged() {
        val now = read()
        if (now == lastSent) return
        BridgeClient.sendIfConnected(TYPE, snapshot())
    }

    private fun read(): Status {
        val manager = app.getSystemService(BatteryManager::class.java)
        val intent = lastBatteryIntent
        val level = intent?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0 && s > 0) l * 100 / s else null
        } ?: manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val plugged = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        // "Charging" means power is going into the battery; plugged in at full or
        // with battery protection is "not charging".
        val charging = if (status >= 0) status == BatteryManager.BATTERY_STATUS_CHARGING else manager.isCharging
        val local = MacLocator.localSubnets().map { it.subnet.key }.distinct().sorted()
        return Status(level.coerceIn(0, 100), charging, plugged, networkType(), local)
    }

    @SuppressLint("MissingPermission")
    private fun networkType(): String? {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return try {
            when (app.getSystemService(TelephonyManager::class.java).dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G"
                TelephonyManager.NETWORK_TYPE_LTE -> "4G"
                TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
                TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
                TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
                TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi calling"
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}
