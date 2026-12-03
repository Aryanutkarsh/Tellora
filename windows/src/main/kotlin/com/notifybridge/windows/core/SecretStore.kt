package com.notifybridge.windows.core

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest

/** Stores pairing keys (32 bytes per phone). The Mac uses the Keychain. */
interface SecretStore {
    fun save(account: String, secret: ByteArray)
    fun load(account: String): ByteArray?
    fun delete(account: String)

    companion object {
        /** DPAPI on Windows; elsewhere (development only) a 0600 file. */
        fun forPlatform(dir: File): SecretStore = if (Platform.isWindows) DpapiSecretStore(dir) else FileSecretStore(dir)
    }
}

/**
 * Keeps each key in its own file under `dir`. Subclasses decide how the
 * bytes are protected on disk.
 */
abstract class FileBackedSecretStore(private val dir: File) : SecretStore {
    protected abstract fun protect(secret: ByteArray): ByteArray
    protected abstract fun unprotect(blob: ByteArray): ByteArray
    protected open fun restrict(file: File) {}

    override fun save(account: String, secret: ByteArray) {
        dir.mkdirs()
        val file = fileFor(account)
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeBytes(ByteArray(0))
        restrict(tmp)    // before the secret goes in
        tmp.writeBytes(protect(secret))
        replaceFile(tmp, file)
    }

    override fun load(account: String): ByteArray? {
        val file = fileFor(account)
        if (!file.exists()) return null
        return try {
            unprotect(file.readBytes())
        } catch (e: Exception) {
            Log.e("Secrets", "Couldn't read the key for $account", e)
            null
        }
    }

    override fun delete(account: String) {
        fileFor(account).delete()
    }

    /** Phone ids are UUIDs, but never trust them as file names. */
    private fun fileFor(account: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(account.toByteArray(Charsets.UTF_8))
        return File(dir, digest.joinToString("") { "%02x".format(it) }.take(32) + ".key")
    }
}

/**
 * Windows: keys encrypted with DPAPI (CryptProtectData) for the current user,
 * so another Windows account or a copied disk can't read them.
 */
class DpapiSecretStore(dir: File) : FileBackedSecretStore(dir) {
    private val entropy = "NotifyBridge pairing key".toByteArray(Charsets.UTF_8)

    override fun protect(secret: ByteArray): ByteArray =
        Crypt32Util.cryptProtectData(secret, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "NotifyBridge", null)

    override fun unprotect(blob: ByteArray): ByteArray =
        Crypt32Util.cryptUnprotectData(blob, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null)
}

/** Development on macOS/Linux, and tests: plain bytes in owner-only (0600) files. */
class FileSecretStore(dir: File) : FileBackedSecretStore(dir) {
    override fun protect(secret: ByteArray) = secret
    override fun unprotect(blob: ByteArray) = blob

    override fun restrict(file: File) {
        bestEffort { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
    }
}

/** Replaces `target` with `source` in one step where the file system allows it. */
fun replaceFile(source: File, target: File) {
    try {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: AtomicMoveNotSupportedException) {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
