package com.notifybridge.android.status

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
import com.notifybridge.android.networking.BridgeClient
import org.json.JSONObject

/** Reports the phone's battery and mobile network to the Mac (`device_status`). */
object DeviceStatus {

    const val TYPE = "device_status"

    private lateinit var app: Context
    private var receiver: BroadcastReceiver? = null
    private var lastSent: Triple<Int, Boolean, String?>? = null

    fun start(context: Context) {
        app = context.applicationContext
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = sendIfChanged()
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = r
    }

    fun stop() {
        receiver?.let { app.unregisterReceiver(it) }
        receiver = null
    }

    /** The current status, for sending right after connecting. */
    fun snapshot(): JSONObject {
        val (battery, charging, network) = read()
        lastSent = Triple(battery, charging, network)
        return JSONObject().put("battery", battery).put("charging", charging).put("network", network ?: JSONObject.NULL)
    }

    private fun sendIfChanged() {
        val now = read()
        if (now == lastSent) return
        BridgeClient.sendIfConnected(TYPE, snapshot())
    }

    private fun read(): Triple<Int, Boolean, String?> {
        val battery = app.getSystemService(BatteryManager::class.java)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        return Triple(level, battery.isCharging, networkType())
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
