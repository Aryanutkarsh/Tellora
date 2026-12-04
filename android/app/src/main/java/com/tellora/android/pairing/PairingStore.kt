package com.tellora.android.pairing

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.tellora.android.networking.HostMemory
import com.tellora.android.networking.Subnet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The Mac this phone is paired with. */
data class PairedMac(
    val macId: String,
    val name: String,
    val lastHost: String?,
)

/** A pairing invitation scanned from the Mac's QR code, not yet completed. */
data class PairingOffer(
    val macId: String,
    val name: String,
    val host: String,
    val port: Int,
    val secret: ByteArray,
) {
    companion object {
        /** Parses tellora://pair?v=1&host=…&port=…&id=…&name=…&secret=… */
        fun parse(text: String): PairingOffer? {
            val uri = try { Uri.parse(text) } catch (e: Exception) { return null }
            if (uri.scheme != "tellora" || uri.host != "pair") return null
            if (uri.getQueryParameter("v") != "1") return null
            val secret = try {
                Base64.decode(uri.getQueryParameter("secret") ?: return null, Base64.URL_SAFE or Base64.NO_PADDING)
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (secret.size != 32) return null
            return PairingOffer(
                macId = uri.getQueryParameter("id") ?: return null,
                name = uri.getQueryParameter("name") ?: "Computer",
                host = uri.getQueryParameter("host") ?: return null,
                port = uri.getQueryParameter("port")?.toIntOrNull() ?: 8765,
                secret = secret,
            )
        }
    }
}

/**
 * This phone's identity, its paired Mac and the shared key. The key is
 * stored encrypted with a non-exportable Android Keystore key.
 */
object PairingStore {

    private const val PREFS = "pairing"
    private const val KEY_PHONE_ID = "phoneId"
    private const val KEY_MAC_ID = "macId"
    private const val KEY_MAC_NAME = "macName"
    private const val KEY_MAC_HOST = "macHost"
    /** network key → the computer's last address there ([HostMemory.encode]). */
    private const val KEY_MAC_HOSTS = "macHostsByNetwork"
    private const val KEY_SECRET = "pairingKey"
    private const val KEYSTORE_ALIAS = "tellora_pairing_wrap"

    private lateinit var prefs: SharedPreferences

    private val _paired = MutableStateFlow<PairedMac?>(null)
    val paired: StateFlow<PairedMac?> = _paired.asStateFlow()

    private val _pending = MutableStateFlow<PairingOffer?>(null)
    /** A scanned QR code waiting to be completed by BridgeClient. Kept in memory only. */
    val pending: StateFlow<PairingOffer?> = _pending.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _paired.value = readPaired()
    }

    val phoneId: String
        @Synchronized get() = prefs.getString(KEY_PHONE_ID, null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_PHONE_ID, it).apply() }

    fun setPending(offer: PairingOffer) {
        _pending.value = offer
    }

    fun clearPending() {
        _pending.value = null
    }

    /** The shared key for the paired Mac, or null if not paired. */
    fun key(): ByteArray? {
        val stored = prefs.getString(KEY_SECRET, null) ?: return null
        return try { unwrap(Base64.decode(stored, Base64.NO_WRAP)) } catch (e: Exception) { null }
    }

    /** Pairing succeeded: remember the Mac and the key, replacing any earlier pairing. */
    fun completePairing(offer: PairingOffer, macName: String) {
        prefs.edit()
            .putString(KEY_MAC_ID, offer.macId)
            .putString(KEY_MAC_NAME, macName)
            .putString(KEY_MAC_HOST, offer.host)
            .putString(KEY_MAC_HOSTS, "")   // a new computer: forget the old one's addresses
            .putString(KEY_SECRET, Base64.encodeToString(wrap(offer.secret), Base64.NO_WRAP))
            .apply()
        _pending.value = null
        _paired.value = readPaired()
    }

    /**
     * Connected to the computer at [host]; [networkKey] ([Subnet.key]) is the
     * network the connection used, if known.
     */
    @Synchronized
    fun updateMac(name: String, host: String, networkKey: String?) {
        val edit = prefs.edit().putString(KEY_MAC_NAME, name).putString(KEY_MAC_HOST, host)
        if (networkKey != null) {
            val memory = hostMemory()
            memory.remember(networkKey, host)
            edit.putString(KEY_MAC_HOSTS, memory.encode())
        }
        edit.apply()
        _paired.value = readPaired()
    }

    /** The computer's last address on each network (empty if none yet). */
    @Synchronized
    fun hostMemory(): HostMemory = HostMemory.decode(prefs.getString(KEY_MAC_HOSTS, null))

    /**
     * Upgrading from 2.0.4 or earlier, which kept one last host: files it
     * under the current network that contains it ([HostMemory.migrate]).
     * Does nothing once the per-network memory exists.
     */
    @Synchronized
    fun migrateLegacyHost(current: List<Subnet>): String? {
        if (prefs.contains(KEY_MAC_HOSTS)) return null
        val legacy = prefs.getString(KEY_MAC_HOST, null)
        val migrated = HostMemory.migrate(legacy, current) ?: return null
        prefs.edit { putString(KEY_MAC_HOSTS, migrated.encode()) }
        return migrated.entries.firstOrNull()?.let { "${it.second} for ${it.first}" }
    }

    fun forget() {
        prefs.edit().remove(KEY_MAC_ID).remove(KEY_MAC_NAME).remove(KEY_MAC_HOST).remove(KEY_MAC_HOSTS)
            .remove(KEY_SECRET).apply()
        _paired.value = null
    }

    private fun readPaired(): PairedMac? {
        val macId = prefs.getString(KEY_MAC_ID, null) ?: return null
        if (!prefs.contains(KEY_SECRET)) return null
        return PairedMac(macId, prefs.getString(KEY_MAC_NAME, null) ?: "Computer", prefs.getString(KEY_MAC_HOST, null))
    }

    // MARK: Keystore wrapping

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    /** iv (12 bytes) || ciphertext || tag */
    private fun wrap(secret: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        return cipher.iv + cipher.doFinal(secret)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return cipher.doFinal(blob.copyOfRange(12, blob.size))
    }
}
