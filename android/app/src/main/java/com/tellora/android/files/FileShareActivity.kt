package com.tellora.android.files

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.tellora.android.BridgeService

/**
 * "Send file to computer" in the Share menu. Hands the files to BridgeService,
 * passing the read grant along so the service can keep reading after this
 * invisible activity closes.
 */
class FileShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }

        if (uris.isEmpty()) {
            Toast.makeText(this, "Nothing to send.", Toast.LENGTH_SHORT).show()
        } else {
            val forward = Intent(this, BridgeService::class.java)
                .setAction(BridgeService.ACTION_SEND_FILES)
                .putParcelableArrayListExtra(BridgeService.EXTRA_URIS, ArrayList(uris))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The grant travels with the ClipData.
            forward.clipData = ClipData.newRawUri("files", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            val message = try {
                startService(forward)
                if (uris.size == 1) "Sending 1 file to computer" else "Sending ${uris.size} files to computer"
            } catch (e: SecurityException) {
                // The sharing app didn't let Tellora read the file.
                "Tellora isn't allowed to read that file. Try sharing it from the Files app."
            } catch (e: Exception) {
                "Couldn't send: ${e.message ?: "unknown error"}"
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
