package com.kimia.apkinstaller.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives PackageInstaller session status broadcasts.
 *
 * The coordinator registers a one-shot callback per session id before commit;
 * the receiver forwards (status, intent) and unregisters. For
 * STATUS_PENDING_USER_ACTION the intent carries the system confirmation
 * dialog in EXTRA_INTENT — the engine launches it.
 */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (sessionId < 0) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // STATUS_PENDING_USER_ACTION is not final: keep the callback registered
        // so the post-confirmation verdict is delivered too.
        val callback = if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            callbacks[sessionId] ?: return
        } else {
            callbacks.remove(sessionId) ?: return
        }
        callback(status, intent)
    }

    companion object {
        private val callbacks = ConcurrentHashMap<Int, (Int, Intent) -> Unit>()

        fun register(sessionId: Int, callback: (Int, Intent) -> Unit) {
            callbacks[sessionId] = callback
        }

        fun unregister(sessionId: Int) {
            callbacks.remove(sessionId)
        }
    }
}

/** Tiny latch shared between the receiver callback and the installer thread. */
class SessionResultLatch {
    @Volatile
    var status: Int? = null

    @Volatile
    var extras: Intent? = null

    @Volatile
    var done: Boolean = false
}
