package com.tellora.android.files

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import com.tellora.android.networking.BridgeClient
import com.tellora.android.update.AppUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * File transfer between the phone and the Mac (see PROTOCOL.md, "File
 * transfer"). Mirrors the Mac's FileTransferService: offer → accept(offset)
 * → binary chunks with a 4 MB window → complete(sha256) → done. Interrupted
 * transfers resume after reconnecting. Received files go to
 * Download/Tellora through MediaStore (no storage permission needed), except
 * a Tellora update (`"purpose": "app_update"`), which goes to [AppUpdate].
 */
object FileTransfers {

    private const val TAG = "Tellora"
    private const val CHUNK = 256 * 1024
    private const val WINDOW = 4L * 1024 * 1024
    private const val ACK_EVERY = 1L * 1024 * 1024
    private const val CHANNEL_ID = "transfers"

    const val OFFER = "file_offer"
    const val ACCEPT = "file_accept"
    const val PROGRESS = "file_progress"
    const val COMPLETE = "file_complete"
    const val DONE = "file_done"
    const val CANCEL = "file_cancel"
    val MESSAGE_TYPES = setOf(OFFER, ACCEPT, PROGRESS, COMPLETE, DONE, CANCEL)

    sealed interface Status {
        data object Queued : Status
        data object Preparing : Status
        data object Transferring : Status
        data object Verifying : Status
        data object Completed : Status
        data object Cancelled : Status
        data class Waiting(val reason: String) : Status
        data class Failed(val reason: String) : Status
    }

    val Status.isFinished get() = this is Status.Completed || this is Status.Failed || this is Status.Cancelled

    data class Transfer(
        val id: String,
        val toMac: Boolean,
        val name: String,
        val size: Long,
        val mimeType: String,
        val transferred: Long = 0,
        val status: Status,
        /** Outgoing: the source. Incoming: the saved file. */
        val uri: Uri? = null,
        /** Incoming: [AppUpdate.PURPOSE] for a Tellora update, else null. */
        val purpose: String? = null,
    ) {
        val fraction: Float get() = if (size > 0) transferred.toFloat() / size else 0f
    }

    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList())
    /** Newest first. */
    val transfers: StateFlow<List<Transfer>> = _transfers.asStateFlow()

    private lateinit var app: Context
    private lateinit var scope: CoroutineScope

    private var queueJob: Job? = null
    private val acked = ConcurrentHashMap<String, Long>()
    private val acceptWaiters = ConcurrentHashMap<String, CompletableDeferred<Long>>()
    private val doneWaiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val hashes = ConcurrentHashMap<String, String>()
    private val incoming = ConcurrentHashMap<String, FileOutputStream>()
    private val lastAck = ConcurrentHashMap<String, Long>()

    private class Disconnected : Exception("The computer disconnected.")
    private class Cancelled : Exception("Cancelled.")
    private class Rejected(message: String) : Exception(message)

    fun init(context: Context, scope: CoroutineScope) {
        app = context.applicationContext
        this.scope = scope
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Received files", NotificationManager.IMPORTANCE_DEFAULT)
        )
        purgeStalePartials()
    }

    /**
     * Deletes partial files of incoming transfers abandoned more than a day
     * ago. Recent ones stay so their transfers can still resume. Runs before
     * the first connection, so it can't race a resuming transfer.
     */
    private fun purgeStalePartials() {
        val dir = File(app.cacheDir, "partial")
        val purged = PartialFiles.purgeStale(dir, System.currentTimeMillis())
        val left = dir.listFiles()?.size ?: 0
        Log.i(TAG, "Partial files: purged ${purged.files} older than 24 h (${purged.bytes} bytes), $left recent kept")
    }

    /** Deletes an incoming transfer's partial file (it won't be resumed). */
    private fun discardPartial(id: String) {
        incoming.remove(id)?.let { runCatching { it.close() } }
        lastAck.remove(id)
        val part = partFile(id)
        val size = part.length()
        if (part.exists() && part.delete()) Log.i(TAG, "Deleted partial file of $id ($size bytes)")
    }

    // MARK: Connection lifecycle

    fun onConnected() {
        _transfers.update { list ->
            list.map { if (it.toMac && it.status is Status.Waiting) it.copy(status = Status.Queued) else it }
        }
        runQueue()
    }

    fun onDisconnected() {
        queueJob?.cancel()
        queueJob = null
        acceptWaiters.values.forEach { it.completeExceptionally(Disconnected()) }
        doneWaiters.values.forEach { it.completeExceptionally(Disconnected()) }
        acceptWaiters.clear()
        doneWaiters.clear()
        incoming.values.forEach { runCatching { it.close() } }
        incoming.clear()
        _transfers.update { list ->
            list.map {
                if (!it.status.isFinished && it.status != Status.Queued) it.copy(status = Status.Waiting("Waiting for the computer"))
                else it
            }
        }
    }

    // MARK: Sending (phone → Mac)

    /** Queues content URIs (from Share or the file picker) to send. */
    fun enqueue(uris: List<Uri>) {
        val resolver = app.contentResolver
        val added = uris.mapNotNull { uri ->
            var name = "file"
            var size = -1L
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { c ->
                        if (c.moveToFirst()) {
                            name = c.getString(0) ?: name
                            if (!c.isNull(1)) size = c.getLong(1)
                        }
                    }
            } catch (e: Exception) {
                Log.w(TAG, "Can't read $uri: $e")
                return@mapNotNull null
            }
            if (size < 0) return@mapNotNull null   // unknown size: not supported
            Transfer(UUID.randomUUID().toString(), true, name, size,
                resolver.getType(uri) ?: "application/octet-stream", status = Status.Queued, uri = uri)
        }
        if (added.isEmpty()) return
        _transfers.update { added.reversed() + it }
        runQueue()
    }

    private fun runQueue() {
        if (queueJob?.isActive == true) return
        if (BridgeClient.state.value !is BridgeClient.State.Connected) return
        queueJob = scope.launch(Dispatchers.IO) {
            while (true) {
                val next = _transfers.value.lastOrNull { it.toMac && it.status == Status.Queued } ?: break
                sendOne(next)
            }
        }
    }

    private suspend fun sendOne(transfer: Transfer) {
        val id = transfer.id
        val uri = transfer.uri ?: return
        try {
            setStatus(id, Status.Preparing)
            val sha = hashes[id] ?: sha256(app.contentResolver.openInputStream(uri)!!).also { hashes[id] = it }
            checkCancelled(id)

            val accept = CompletableDeferred<Long>()
            acceptWaiters[id] = accept
            BridgeClient.sendJson(OFFER, JSONObject()
                .put("transferId", id).put("name", transfer.name)
                .put("size", transfer.size).put("mimeType", transfer.mimeType))
            // An old Mac app without file transfer never answers.
            val offset = withTimeoutOrNull(20_000) { accept.await() }
                ?: throw Rejected("The computer didn't answer. Make sure Tellora on the computer is up to date.")
                    .also { acceptWaiters.remove(id) }
            Log.i(TAG, "Sending ${transfer.name} from $offset")
            setStatus(id, Status.Transferring)
            acked[id] = offset

            app.contentResolver.openInputStream(uri)!!.use { input ->
                skipFully(input, offset)
                val buffer = ByteArray(CHUNK)
                var sent = offset
                while (sent < transfer.size) {
                    while (sent - (acked[id] ?: 0) >= WINDOW) {
                        checkCancelled(id)
                        delay(5)
                    }
                    checkCancelled(id)
                    val n = readFully(input, buffer)
                    if (n <= 0) break
                    val header = JSONObject().put("type", "file_chunk").put("transferId", id).put("offset", sent)
                        .toString().toByteArray(Charsets.UTF_8)
                    BridgeClient.sendBinary(header, buffer, n)
                    sent += n
                    setProgress(id, sent)
                }
            }

            setStatus(id, Status.Verifying)
            val done = CompletableDeferred<Unit>()
            doneWaiters[id] = done
            BridgeClient.sendJson(COMPLETE, JSONObject().put("transferId", id).put("sha256", sha))
            done.await()
            setStatus(id, Status.Completed)
            Log.i(TAG, "Sent ${transfer.name}")
        } catch (e: Disconnected) {
            // onDisconnected() marked it waiting.
        } catch (e: BridgeClient.NotConnectedException) {
            setStatus(id, Status.Waiting("Waiting for the computer"))
        } catch (e: Cancelled) {
            setStatus(id, Status.Cancelled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Send failed: $e")
            setStatus(id, Status.Failed(e.message ?: "Send failed"))
        } finally {
            acked.remove(id)
        }
    }

    private fun checkCancelled(id: String) {
        if (find(id)?.status == Status.Cancelled) throw Cancelled()
    }

    // MARK: Receiving (Mac → phone)

    fun handleJson(type: String, payload: JSONObject) {
        val id = payload.optString("transferId")
        when (type) {
            OFFER -> receiveOffer(payload)
            ACCEPT -> acceptWaiters.remove(id)?.complete(payload.optLong("offset"))
            PROGRESS -> acked[id] = payload.optLong("received")
            COMPLETE -> receiveComplete(id, payload.optString("sha256"))
            DONE -> if (payload.optBoolean("ok")) doneWaiters.remove(id)?.complete(Unit)
                else doneWaiters.remove(id)?.completeExceptionally(Rejected(payload.optString("message", "The computer couldn't save the file.")))
            CANCEL -> remoteCancelled(id, payload.optString("reason", "Cancelled on the computer"))
        }
    }

    private fun partFile(id: String) = File(app.cacheDir, "partial/$id.part").also { it.parentFile?.mkdirs() }

    private fun receiveOffer(offer: JSONObject) {
        val id = offer.getString("transferId")
        val part = partFile(id)
        val have = if (part.exists()) part.length() else 0L
        incoming.remove(id)?.close()
        incoming[id] = FileOutputStream(part, true)
        lastAck[id] = have
        if (find(id) != null) {
            update(id) { it.copy(status = Status.Transferring, transferred = have) }
        } else {
            val purpose = offer.optString("purpose").takeIf { it.isNotEmpty() }
            _transfers.update {
                listOf(Transfer(id, false, offer.optString("name", "file"), offer.optLong("size"),
                    offer.optString("mimeType", "application/octet-stream"), have, Status.Transferring,
                    purpose = purpose)) + it
            }
        }
        Log.i(TAG, "Receiving ${offer.optString("name")} from $have")
        reply(ACCEPT, JSONObject().put("transferId", id).put("offset", have))
    }

    /** A chunk of file data (binary frame). */
    fun handleBinary(header: JSONObject, payload: ByteArray) {
        val id = header.optString("transferId")
        val offset = header.optLong("offset", -1)
        val stream = incoming[id] ?: return
        val transfer = find(id) ?: return
        if (offset != transfer.transferred) {
            if (offset > transfer.transferred) cancel(id, "Data arrived out of order.")
            return
        }
        try {
            stream.write(payload)
        } catch (e: Exception) {
            cancel(id, "The phone couldn't write the file: ${e.message}")
            return
        }
        val received = offset + payload.size
        setProgress(id, received)
        if (received - (lastAck[id] ?: 0) >= ACK_EVERY) {
            lastAck[id] = received
            reply(PROGRESS, JSONObject().put("transferId", id).put("received", received))
        }
    }

    private fun receiveComplete(id: String, sha: String) {
        val transfer = find(id) ?: return
        incoming.remove(id)?.close()
        reply(PROGRESS, JSONObject().put("transferId", id).put("received", transfer.transferred))
        setStatus(id, Status.Verifying)
        scope.launch(Dispatchers.IO) {
            val part = partFile(id)
            try {
                if (sha256(part.inputStream()) != sha) {
                    part.delete()
                    throw Rejected("The file was damaged in transfer (checksum mismatch).")
                }
                if (transfer.purpose == AppUpdate.PURPOSE) {
                    receiveUpdate(id, part)
                    return@launch
                }
                val saved = saveToDownloads(part, transfer.name, transfer.mimeType)
                part.delete()
                update(id) { it.copy(status = Status.Completed, uri = saved) }
                BridgeClient.sendJson(DONE, JSONObject().put("transferId", id).put("ok", true))
                notifyReceived(transfer.name, saved, transfer.mimeType)
                Log.i(TAG, "Saved ${transfer.name}")
            } catch (e: Exception) {
                setStatus(id, Status.Failed(e.message ?: "Couldn't save the file"))
                discardPartial(id)
                runCatching {
                    BridgeClient.sendJson(DONE, JSONObject().put("transferId", id).put("ok", false)
                        .put("message", e.message ?: "The phone couldn't save the file."))
                }
            }
        }
    }

    /** A Tellora update: checked, acknowledged, then handed to Android's installer. */
    private suspend fun receiveUpdate(id: String, part: File) {
        val apk = AppUpdate.apkFile(app)
        apk.delete()
        if (!part.renameTo(apk)) {
            part.copyTo(apk, overwrite = true)
            part.delete()
        }
        AppUpdate.check(app, apk)?.let { why ->
            apk.delete()
            throw Rejected(why)
        }
        update(id) { it.copy(status = Status.Completed) }
        BridgeClient.sendJson(DONE, JSONObject().put("transferId", id).put("ok", true))
        Log.i(TAG, "Received a Tellora update")
        AppUpdate.install(app, apk)
    }

    private suspend fun saveToDownloads(part: File, name: String, mime: String): Uri = withContext(Dispatchers.IO) {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Tellora")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw Rejected("The phone couldn't create the file in Downloads.")
        resolver.openOutputStream(uri)!!.use { out -> part.inputStream().use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        uri
    }

    private fun notifyReceived(name: String, uri: Uri, mime: String) {
        val open = PendingIntent.getActivity(
            app, uri.hashCode(),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = android.app.Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("File received from computer")
            .setContentText("$name · Download/Tellora")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        app.getSystemService(NotificationManager::class.java).notify(uri.hashCode(), notification)
    }

    // MARK: Cancelling

    fun cancel(id: String, reason: String = "Cancelled on the phone") {
        val transfer = find(id) ?: return
        if (transfer.status.isFinished) return
        setStatus(id, Status.Cancelled)
        acceptWaiters.remove(id)?.completeExceptionally(Cancelled())
        doneWaiters.remove(id)?.completeExceptionally(Cancelled())
        if (!transfer.toMac) discardPartial(id)
        reply(CANCEL, JSONObject().put("transferId", id).put("reason", reason))
    }

    private fun remoteCancelled(id: String, reason: String) {
        // Unknown here (the app restarted since): still drop any partial.
        val transfer = find(id) ?: return discardPartial(id)
        if (transfer.status.isFinished) return
        setStatus(id, Status.Failed(reason))
        acceptWaiters.remove(id)?.completeExceptionally(Rejected(reason))
        doneWaiters.remove(id)?.completeExceptionally(Rejected(reason))
        if (!transfer.toMac) discardPartial(id)
    }

    fun clearFinished() {
        _transfers.update { list -> list.filterNot { it.status.isFinished } }
    }

    // MARK: Helpers

    private fun reply(type: String, payload: JSONObject) {
        scope.launch { runCatching { BridgeClient.sendJson(type, payload) } }
    }

    private fun find(id: String) = _transfers.value.firstOrNull { it.id == id }

    private fun update(id: String, change: (Transfer) -> Transfer) {
        _transfers.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    private fun setStatus(id: String, status: Status) = update(id) { it.copy(status = status) }
    private fun setProgress(id: String, bytes: Long) = update(id) { it.copy(transferred = bytes) }

    private fun sha256(input: InputStream): String = input.use {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest().joinToString("") { b -> "%02x".format(b) }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(64 * 1024)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val n = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n < 0) break
                remaining -= n
            }
        }
    }
}
