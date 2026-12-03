package com.notifybridge.android.mirror

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import com.notifybridge.android.BridgeService

/**
 * Invisible activity that shows Android's screen-capture consent dialog, then
 * hands the result to BridgeService (which must become a media-projection
 * foreground service before capture can start).
 */
class MirrorConsentActivity : Activity() {

    private companion object {
        const val REQUEST = 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScreenMirror.consentShown()
        if (savedInstanceState == null) {
            val manager = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST) return
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, BridgeService::class.java)
                    .setAction(BridgeService.ACTION_START_MIRROR)
                    .putExtra(BridgeService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(BridgeService.EXTRA_RESULT_DATA, data)
            )
        } else {
            ScreenMirror.consentDenied()
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
