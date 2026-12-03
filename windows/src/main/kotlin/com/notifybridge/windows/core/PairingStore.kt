package com.notifybridge.windows.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.net.URLEncoder
import java.util.Base64

/** A pairing invitation shown as a QR code. Single use, expires. */
data class PairingOffer(
    val secret: ByteArray,
    val host: String,
    val port: Int,
    val pcId: String,
    val pcName: String,
    /** Epoch ms. */
    val expiresAt: Long,
) {
    val isExpired: Boolean get() = System.currentTimeMillis() >= expiresAt

    /** notifybridge://pair?v=1&host=…&port=…&id=…&name=…&secret=… (secret: base64url, no padding). */
    val url: String
        get() {
            fun q(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
            val secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secret)
            return "notifybridge://pair?v=${ProtocolInfo.VERSION}&host=${q(host)}&port=$port" +
                "&id=${q(pcId)}&name=${q(pcName)}&secret=$secret"
        }

    override fun equals(other: Any?) = other is PairingOffer && other.secret.contentEquals(secret) &&
        other.host == host && other.expiresAt == expiresAt

    override fun hashCode() = secret.contentHashCode()
}

/** Paired phones, their keys, and the current pairing offer. */
class PairingStore(
    private val prefs: Prefs,
    private val secrets: SecretStore,
    private val port: Int,
    private val pcName: String,
) {
    val pcId: String get() = prefs.value.deviceId

    val devices = prefs.state.map { it.pairedDevices }
    val deviceList: List<PairedDevice> get() = prefs.value.pairedDevices

    private val _offer = MutableStateFlow<PairingOffer?>(null)
    val offer: StateFlow<PairingOffer?> = _offer.asStateFlow()

    /** Set when a phone pairs while an offer is showing; the pairing dialog uses it. */
    private val _lastPairedDeviceId = MutableStateFlow<String?>(null)
    val lastPairedDeviceId: StateFlow<String?> = _lastPairedDeviceId.asStateFlow()

    // MARK: Pairing offers

    /** Creates a new QR offer for the given address, replacing any previous one. */
    fun startPairing(host: String): PairingOffer {
        val offer = PairingOffer(
            secret = SecureChannel.randomBytes(32),
            host = host,
            port = port,
            pcId = pcId,
            pcName = pcName,
            expiresAt = System.currentTimeMillis() + OFFER_LIFETIME_MS,
        )
        _offer.value = offer
        _lastPairedDeviceId.value = null
        return offer
    }

    fun cancelPairing(clearPaired: Boolean = false) {
        _offer.value = null
        if (clearPaired) _lastPairedDeviceId.value = null
    }

    /** The secret a phone may pair with right now, if any. */
    val activePairingSecret: ByteArray?
        get() = _offer.value?.takeIf { !it.isExpired }?.secret

    // MARK: Devices

    fun key(deviceId: String): ByteArray? {
        if (deviceList.none { it.id == deviceId }) return null
        return secrets.load(deviceId)
    }

    /** Completes pairing: saves the phone and its key, and uses up the offer. */
    fun completePairing(hello: HelloPayload, key: ByteArray) {
        secrets.save(hello.deviceId, key)
        val now = System.currentTimeMillis()
        val device = PairedDevice(hello.deviceId, hello.deviceName, hello.model, pairedAt = now, lastSeen = now)
        prefs.update { p -> p.copy(pairedDevices = p.pairedDevices.filter { it.id != hello.deviceId } + device) }
        _offer.value = null
        _lastPairedDeviceId.value = hello.deviceId
    }

    /** Records that a paired phone connected, and picks up a new name or model. */
    fun touch(hello: HelloPayload) {
        prefs.update { p ->
            p.copy(pairedDevices = p.pairedDevices.map {
                if (it.id == hello.deviceId) it.copy(name = hello.deviceName, model = hello.model, lastSeen = System.currentTimeMillis())
                else it
            })
        }
    }

    fun remove(deviceId: String) {
        secrets.delete(deviceId)
        prefs.update { p -> p.copy(pairedDevices = p.pairedDevices.filter { it.id != deviceId }) }
    }

    companion object {
        const val OFFER_LIFETIME_MS = 5 * 60 * 1000L
    }
}
