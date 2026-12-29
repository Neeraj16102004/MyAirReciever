package com.myairreceiver.receiver

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Clean-room stub for the background receiver foreground service.
 *
 * TODO(M2):
 * - Create a NotificationChannel (API 26+) and call startForeground() with mediaPlayback type.
 * - Start/stop MdnsService and your network listener lifecycle here.
 * - Remember to request POST_NOTIFICATIONS at runtime on Android 13+ (API 33+).
 */
class ReceiverService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // TODO(M2): Promote to foreground service with ongoing notification.
        return START_STICKY
    }

    override fun onDestroy() {
        // TODO(M2): Tear down network listeners, decoder session, and mDNS advertisement.
        super.onDestroy()
    }
}
