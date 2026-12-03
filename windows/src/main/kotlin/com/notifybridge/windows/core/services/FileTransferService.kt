package com.notifybridge.windows.core.services

import com.notifybridge.windows.core.bestEffort
import com.notifybridge.windows.core.AppPaths
import com.notifybridge.windows.core.Envelope
import com.notifybridge.windows.core.Feature
import com.notifybridge.windows.core.FileAcceptPayload
import com.notifybridge.windows.core.FileCancelPayload
import com.notifybridge.windows.core.FileChunkHeader
import com.notifybridge.windows.core.FileCompletePayload
import com.notifybridge.windows.core.FileDonePayload
import com.notifybridge.windows.core.FileMessage
import com.notifybridge.windows.core.FileOfferPayload
import com.notifybridge.windows.core.FileProgressPayload
import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.MessageCodec
import com.notifybridge.windows.core.PhoneLink
import com.notifybridge.windows.core.WireJson
import com.notifybridge.windows.core.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URLConnection
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * File transfer between the PC and the phone, over the encrypted connection.
 *
 * One outgoing transfer at a time: offer → accept(offset) → chunks (at most
 * [WINDOW] bytes unacknowledged) → complete(sha256) → done. Interrupted
 * transfers resume from the receiver's offset after reconnecting.
 */
class FileTransferService(
    private val paths: AppPaths,
    private val link: PhoneLink,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val notifications: NotificationService,
) : Feature {

    data class Transfer(
        val id: String,
        val direction: Direction,
        val name: String,
        val size: Long,
        val mimeType: String,
        val transferred: Long = 0,
        val status: Status,
        /** Outgoing: the file being sent. Incoming: where it was saved. */
        val file: File? = null,
        /** Bytes per second, smoothed. */
        val speed: Double = 0.0,
    ) {
        enum class Direction { TO_PHONE, FROM_PHONE }

        sealed interface Status {
            data object Queued : Status
            data object Preparing : Status
            data object Transferring : Status
            data object Verifying : Status
            data object Completed : Status
            /** Paused; resumes when the phone reconnects. */
            data class Waiting(val reason: String) : Status
            data class Failed(val reason: String) : Status
            data object Cancelled : Status

            val isFinished: Boolean get() = this == Completed || this is Failed || this == Cancelled
        }

        val fraction: Float
            get() = if (size > 0) (transferred.toDouble() / size).toFloat().coerceIn(0f, 1f)
            else if (status == Status.Completed) 1f else 0f
    }

    /** Newest first. */
    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList())
    val transfers: StateFlow<List<Transfer>> = _transfers.asStateFlow()

    // Outgoing state
    private var queueJob: Job? = null
    private val acked = mutableMapOf<String, Long>()
    private val acceptWaiters = mutableMapOf<String, CompletableDeferred<Long>>()
    private val doneWaiters = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val hashes = mutableMapOf<String, String>()

    // Incoming state
    private val incoming = mutableMapOf<String, FileOutputStream>()
    private val lastAckSent = mutableMapOf<String, Long>()
    private val speedSamples = mutableMapOf<String, Pair<Long, Long>>()

    private class Disconnected : Exception("The phone disconnected.")
    private class Rejected(message: String) : Exception(message)
    private class Cancelled : Exception("Cancelled.")

    // MARK: - Connection lifecycle

    override fun phoneConnected() {
        // Interrupted outgoing transfers resume; the queue runner picks them up.
        _transfers.value = _transfers.value.map {
            if (it.direction == Transfer.Direction.TO_PHONE && it.status is Transfer.Status.Waiting) it.copy(status = Transfer.Status.Queued) else it
        }
        runQueue()
    }

    override fun phoneDisconnected() {
        queueJob?.cancel()
        queueJob = null
        acceptWaiters.values.forEach { it.completeExceptionally(Disconnected()) }
        doneWaiters.values.forEach { it.completeExceptionally(Disconnected()) }
        acceptWaiters.clear()
        doneWaiters.clear()
        incoming.values.forEach { bestEffort { it.close() } }
        incoming.clear()
        // Partial data is kept; both sides resume after reconnecting.
        _transfers.value = _transfers.value.map {
            if (!it.status.isFinished && it.status != Transfer.Status.Queued) {
                it.copy(status = Transfer.Status.Waiting("Waiting for the phone to reconnect"), speed = 0.0)
            } else it
        }
    }

    // MARK: - Sending (PC → phone)

    /** Queues files to send. Folders and missing files are skipped. Returns how many were queued. */
    fun send(files: List<File>): Int {
        val usable = files.filter { it.isFile }
        scope.launch(dispatcher) {
            val added = usable.map { file ->
                Transfer(newId(), Transfer.Direction.TO_PHONE, file.name, file.length(), mimeType(file),
                    status = Transfer.Status.Queued, file = file)
            }
            _transfers.value = added.reversed() + _transfers.value
            runQueue()
        }
        return usable.size
    }

    private fun runQueue() {
        if (queueJob != null || !link.isConnected) return
        queueJob = scope.launch(dispatcher) {
            try {
                while (true) {
                    val next = _transfers.value.lastOrNull { it.direction == Transfer.Direction.TO_PHONE && it.status == Transfer.Status.Queued }
                        ?: break
                    sendOne(next.id)
                }
            } finally {
                if (queueJob === coroutineContext[Job]) queueJob = null
            }
        }
    }

    private suspend fun sendOne(id: String) {
        val transfer = _transfers.value.firstOrNull { it.id == id } ?: return
        val file = transfer.file ?: return
        try {
            // Hash first (off the core thread): the receiver checks it at the end.
            setStatus(id, Transfer.Status.Preparing)
            val sha = hashes[id] ?: withContext(Dispatchers.IO) { sha256(file) }.also { hashes[id] = it }
            checkNotCancelled(id)

            // Offer, then wait for the phone's offset. An old phone app
            // without file transfer never answers, so give up after 20 s.
            val accept = CompletableDeferred<Long>()
            acceptWaiters[id] = accept
            link.send(FileMessage.OFFER, MessageCodec.toJson(FileOfferPayload(id, transfer.name, transfer.size, transfer.mimeType)))
            val offset = withTimeoutOrNull(ACCEPT_TIMEOUT_MS) { accept.await() } ?: run {
                acceptWaiters.remove(id)
                throw Rejected("The phone didn't answer. Make sure NotifyBridge on the phone is up to date.")
            }
            Log.i(TAG, "Sending ${transfer.name} from $offset")
            setStatus(id, Transfer.Status.Transferring)
            acked[id] = offset

            // Stream chunks, keeping at most WINDOW bytes unacknowledged.
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                var sent = offset
                val buffer = ByteArray(CHUNK_SIZE)
                while (sent < transfer.size) {
                    while (sent - (acked[id] ?: 0) >= WINDOW) {
                        checkNotCancelled(id)
                        delay(5)
                    }
                    checkNotCancelled(id)
                    val count = withContext(Dispatchers.IO) { raf.read(buffer) }
                    if (count <= 0) break
                    val header = WireJson.encodeToString(FileChunkHeader.serializer(), FileChunkHeader(transferId = id, offset = sent))
                    link.sendBinary(header.toByteArray(Charsets.UTF_8), buffer, count)
                    sent += count
                    updateProgress(id, sent)
                }
            }

            // Wait for the phone to verify and save it.
            setStatus(id, Transfer.Status.Verifying)
            val done = CompletableDeferred<Unit>()
            doneWaiters[id] = done
            link.send(FileMessage.COMPLETE, MessageCodec.toJson(FileCompletePayload(id, sha)))
            done.await()
            setStatus(id, Transfer.Status.Completed)
            Log.i(TAG, "Sent ${transfer.name}")
        } catch (e: Disconnected) {
            // phoneDisconnected() already marked it waiting.
        } catch (e: CancellationException) {
            // The queue was stopped (disconnect).
            throw e
        } catch (e: Cancelled) {
            setStatus(id, Transfer.Status.Cancelled)
        } catch (e: Exception) {
            if (!link.isConnected) return   // marked waiting; resumes on reconnect
            setStatus(id, Transfer.Status.Failed(e.message ?: "Couldn't send the file."))
            Log.e(TAG, "Send failed", e)
        } finally {
            acked.remove(id)
        }
    }

    private suspend fun checkNotCancelled(id: String) {
        if (_transfers.value.firstOrNull { it.id == id }?.status == Transfer.Status.Cancelled) throw Cancelled()
        coroutineContext.ensureActive()
    }

    // MARK: - Receiving (phone → PC)

    override fun handle(message: Envelope): Boolean {
        try {
            when (message.type) {
                FileMessage.OFFER -> receiveOffer(message.decode())
                FileMessage.ACCEPT -> {
                    val accept = message.decode<FileAcceptPayload>()
                    acceptWaiters.remove(accept.transferId)?.complete(accept.offset)
                }
                FileMessage.PROGRESS -> {
                    val progress = message.decode<FileProgressPayload>()
                    if (acked.containsKey(progress.transferId)) acked[progress.transferId] = progress.received
                }
                FileMessage.COMPLETE -> receiveComplete(message.decode())
                FileMessage.DONE -> {
                    val done = message.decode<FileDonePayload>()
                    val waiter = doneWaiters.remove(done.transferId)
                    if (done.ok) waiter?.complete(Unit)
                    else waiter?.completeExceptionally(Rejected(done.message ?: "The phone couldn't save the file."))
                }
                FileMessage.CANCEL -> {
                    val cancel = message.decode<FileCancelPayload>()
                    remoteCancelled(cancel.transferId, cancel.reason.ifBlank { "Cancelled on the phone" })
                }
                else -> return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bad ${message.type} message", e)
        }
        return true
    }

    private fun receiveOffer(offer: FileOfferPayload) {
        val part = partialFile(offer.transferId)
        part.parentFile.mkdirs()
        if (!part.exists()) part.createNewFile()
        val have = part.length()
        incoming.remove(offer.transferId)?.let { bestEffort { it.close() } }
        incoming[offer.transferId] = FileOutputStream(part, true)
        lastAckSent[offer.transferId] = have

        if (_transfers.value.any { it.id == offer.transferId }) {
            update(offer.transferId) { it.copy(status = Transfer.Status.Transferring, transferred = have) }   // resuming
        } else {
            _transfers.value = listOf(
                Transfer(offer.transferId, Transfer.Direction.FROM_PHONE, offer.name, offer.size, offer.mimeType,
                    transferred = have, status = Transfer.Status.Transferring)
            ) + _transfers.value
        }
        Log.i(TAG, "Receiving ${offer.name} from $have")
        reply(FileMessage.ACCEPT, MessageCodec.toJson(FileAcceptPayload(offer.transferId, have)))
    }

    /** A chunk of file data (binary frame). */
    override fun handleBinary(header: ByteArray, payload: ByteArray): Boolean {
        val chunk = runCatching { WireJson.decodeFromString(FileChunkHeader.serializer(), String(header, Charsets.UTF_8)) }.getOrNull()
            ?: return false
        if (chunk.type != FileMessage.CHUNK) return false
        val out = incoming[chunk.transferId] ?: return true
        val transfer = _transfers.value.firstOrNull { it.id == chunk.transferId } ?: return true
        val have = transfer.transferred
        if (chunk.offset != have) {
            // A gap: give up on this attempt; the sender can offer again.
            if (chunk.offset > have) cancel(chunk.transferId, "Data arrived out of order.")
            return true   // otherwise a repeat of data we already have
        }
        try {
            out.write(payload)
        } catch (e: Exception) {
            cancel(chunk.transferId, "The PC couldn't write the file: ${e.message}")
            return true
        }
        val received = have + payload.size
        updateProgress(chunk.transferId, received)
        if (received - (lastAckSent[chunk.transferId] ?: 0) >= ACK_EVERY) {
            lastAckSent[chunk.transferId] = received
            reply(FileMessage.PROGRESS, MessageCodec.toJson(FileProgressPayload(chunk.transferId, received)))
        }
        return true
    }

    private fun receiveComplete(complete: FileCompletePayload) {
        val id = complete.transferId
        val transfer = _transfers.value.firstOrNull { it.id == id } ?: return
        incoming.remove(id)?.let { bestEffort { it.close() } }
        reply(FileMessage.PROGRESS, MessageCodec.toJson(FileProgressPayload(id, transfer.transferred)))
        setStatus(id, Transfer.Status.Verifying)
        val part = partialFile(id)

        scope.launch(dispatcher) {
            try {
                val destination = withContext(Dispatchers.IO) {
                    if (!sha256(part).equals(complete.sha256, ignoreCase = true)) {
                        part.delete()
                        throw Rejected("The file was damaged in transfer (checksum mismatch).")
                    }
                    val destination = uniqueDestination(transfer.name)
                    // Not atomic: Downloads may be on another drive than the data folder.
                    Files.move(part.toPath(), destination.toPath())
                    destination
                }
                update(id) { it.copy(file = destination, status = Transfer.Status.Completed, speed = 0.0) }
                Log.i(TAG, "Saved ${destination.name}")
                reply(FileMessage.DONE, MessageCodec.toJson(FileDonePayload(id, true, null)))
                notifications.showFileReceived(destination.name)
            } catch (e: Exception) {
                setStatus(id, Transfer.Status.Failed(e.message ?: "Couldn't save the file."))
                reply(FileMessage.DONE, MessageCodec.toJson(FileDonePayload(id, false, e.message)))
            }
        }
    }

    // MARK: - Cancelling

    fun cancel(id: String, reason: String = "Cancelled on the PC") {
        val transfer = _transfers.value.firstOrNull { it.id == id } ?: return
        if (transfer.status.isFinished) return
        setStatus(id, Transfer.Status.Cancelled)
        acceptWaiters.remove(id)?.completeExceptionally(Cancelled())
        doneWaiters.remove(id)?.completeExceptionally(Cancelled())
        if (transfer.direction == Transfer.Direction.FROM_PHONE) {
            incoming.remove(id)?.let { bestEffort { it.close() } }
            partialFile(id).delete()
        }
        reply(FileMessage.CANCEL, MessageCodec.toJson(FileCancelPayload(id, reason)))
    }

    /** From the UI: hops onto the core thread first. */
    fun cancelFromUi(id: String) = scope.launch(dispatcher) { cancel(id) }

    private fun remoteCancelled(id: String, reason: String) {
        val transfer = _transfers.value.firstOrNull { it.id == id } ?: return
        if (transfer.status.isFinished) return
        setStatus(id, Transfer.Status.Failed(reason))
        acceptWaiters.remove(id)?.completeExceptionally(Rejected(reason))
        doneWaiters.remove(id)?.completeExceptionally(Rejected(reason))
        if (transfer.direction == Transfer.Direction.FROM_PHONE) {
            incoming.remove(id)?.let { bestEffort { it.close() } }
            partialFile(id).delete()
        }
    }

    fun clearFinished() = scope.launch(dispatcher) {
        _transfers.value = _transfers.value.filter { !it.status.isFinished }
    }

    // MARK: - Helpers

    private fun reply(type: String, payload: JsonObject) {
        scope.launch(dispatcher) { bestEffort { link.send(type, payload) } }
    }

    private fun update(id: String, change: (Transfer) -> Transfer) {
        _transfers.value = _transfers.value.map { if (it.id == id) change(it) else it }
    }

    private fun setStatus(id: String, status: Transfer.Status) =
        update(id) { if (status.isFinished) it.copy(status = status, speed = 0.0) else it.copy(status = status) }

    private fun updateProgress(id: String, bytes: Long) {
        val now = System.currentTimeMillis()
        val sample = speedSamples[id]
        update(id) { t ->
            var speed = t.speed
            if (sample != null) {
                val elapsed = (now - sample.first) / 1000.0
                if (elapsed >= 0.5) {
                    val instant = (bytes - sample.second) / elapsed
                    speed = if (speed == 0.0) instant else speed * 0.6 + instant * 0.4
                    speedSamples[id] = now to bytes
                }
            } else {
                speedSamples[id] = now to bytes
            }
            t.copy(transferred = bytes, speed = speed)
        }
    }

    /** Partial downloads live in the data folder until verified. */
    private fun partialFile(id: String): File = File(paths.partialDir, safeName(id) + ".part")

    /** Downloads\NotifyBridge, with " (2)" etc. added if the name is taken. */
    private fun uniqueDestination(name: String): File {
        val folder = paths.downloadsDir
        folder.mkdirs()
        val safe = safeName(name)
        val dot = safe.lastIndexOf('.').takeIf { it > 0 }
        val base = dot?.let { safe.substring(0, it) } ?: safe
        val ext = dot?.let { safe.substring(it) } ?: ""
        var candidate = File(folder, safe)
        var n = 2
        while (candidate.exists()) {
            candidate = File(folder, "$base ($n)$ext")
            n++
        }
        return candidate
    }

    companion object {
        const val CHUNK_SIZE = 256 * 1024
        const val WINDOW = 4L * 1024 * 1024
        const val ACK_EVERY = 1L * 1024 * 1024
        private const val ACCEPT_TIMEOUT_MS = 20_000L
        private const val TAG = "Files"

        private val reservedNames = Regex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$", RegexOption.IGNORE_CASE)

        /** A file name Windows accepts: no reserved characters, names or trailing dots. */
        fun safeName(name: String): String {
            var safe = name.map { c -> if (c < ' ' || c in "<>:\"/\\|?*") '-' else c }.joinToString("")
            safe = safe.trim().trimEnd('.', ' ')
            if (safe.isEmpty()) safe = "file"
            if (reservedNames.matches(safe)) safe = "_$safe"
            return safe.take(200)
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun mimeType(file: File): String =
            runCatching { Files.probeContentType(file.toPath()) }.getOrNull()
                ?: URLConnection.guessContentTypeFromName(file.name)
                ?: "application/octet-stream"
    }
}

/** For the UI: "1.2 MB". */
fun formatBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes bytes"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1000.0
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    return if (value >= 100) "%.0f %s".format(value, units[unit]) else "%.1f %s".format(value, units[unit])
}
