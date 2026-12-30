package com.myairreceiver.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.myairreceiver.MainActivity
import com.myairreceiver.R
import com.myairreceiver.player.AudioPlayerController
import java.util.concurrent.Executors

/**
 * Foreground service hosting the native UxPlay AirPlay server,
 * API 19-safe MdnsService TXT advertisement, AirPlay audio playback, and WifiLock lifecycle.
 */
class ReceiverService : Service() {

    private lateinit var mdnsService: MdnsService
    private lateinit var airPlayBridge: AirPlayNativeBridge
    private lateinit var audioPlayer: AudioPlayerController
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceExecutor = Executors.newSingleThreadExecutor()

    interface VideoListener {
        fun onVideoConfig(isH265: Boolean, width: Int, height: Int)
        fun onVideoFrame(data: ByteArray, length: Int, isH265: Boolean, ptsUs: Long)
        fun onVideoReset()
    }

    override fun onCreate() {
        super.onCreate()
        mdnsService = MdnsService(this)
        audioPlayer = AudioPlayerController()
        airPlayBridge = AirPlayNativeBridge(this).apply {
            listener = object : AirPlayNativeBridge.Listener {
                override fun onMdnsReady(
                    airPlayPort: Int,
                    raopPort: Int,
                    airPlayTxt: ByteArray,
                    raopTxt: ByteArray
                ) {
                    val deviceName = ReceiverPrefs.getDeviceName(this@ReceiverService)
                    val deviceId = ReceiverPrefs.getOrCreateDeviceId(this@ReceiverService)
                    mdnsService.startAdvertising(
                        deviceName = deviceName,
                        deviceId = deviceId,
                        airPlayPort = airPlayPort,
                        raopPort = raopPort,
                        airPlayTxtWire = airPlayTxt,
                        raopTxtWire = raopTxt,
                        onStarted = { ip ->
                            updateSnapshot(
                                currentSnapshot.copy(
                                    status = ReceiverStatus.ADVERTISING,
                                    deviceName = deviceName,
                                    deviceId = deviceId,
                                    ipAddress = ip,
                                    airPlayPort = airPlayPort,
                                    raopPort = raopPort,
                                    error = null
                                )
                            )
                        },
                        onError = { message ->
                            updateSnapshot(
                                currentSnapshot.copy(
                                    status = ReceiverStatus.ERROR,
                                    error = message
                                )
                            )
                        }
                    )
                }

                override fun onStateChanged(state: ReceiverStatus, clientName: String?) {
                    updateSnapshot(
                        currentSnapshot.copy(
                            status = state,
                            clientName = clientName,
                            fps = if (state == ReceiverStatus.STREAMING) currentSnapshot.fps else 0,
                            kbps = if (state == ReceiverStatus.STREAMING) currentSnapshot.kbps else 0
                        )
                    )
                }

                override fun onVideoConfig(isH265: Boolean, width: Int, height: Int) {
                    videoListener?.onVideoConfig(isH265, width, height)
                    updateSnapshot(
                        currentSnapshot.copy(
                            status = ReceiverStatus.STREAMING,
                            videoWidth = width,
                            videoHeight = height
                        )
                    )
                }

                override fun onVideoFrame(data: ByteArray, length: Int, isH265: Boolean, ptsUs: Long) {
                    videoListener?.onVideoFrame(data, length, isH265, ptsUs)
                }

                override fun onVideoReset() {
                    videoListener?.onVideoReset()
                    updateSnapshot(
                        currentSnapshot.copy(fps = 0, kbps = 0)
                    )
                }

                override fun onStats(fps: Int, kbps: Int) {
                    updateSnapshot(currentSnapshot.copy(fps = fps, kbps = kbps))
                }

                override fun onAudioFormat(ct: Int, spf: Int) {
                    audioPlayer.configure(ct, spf)
                }

                override fun onAudioFrame(ct: Int, data: ByteArray, length: Int, ptsUs: Long) {
                    audioPlayer.submitFrame(ct, data, length, ptsUs)
                }

                override fun onAudioVolume(volumeDb: Float) {
                    audioPlayer.setVolumeDb(volumeDb)
                }

                override fun onAudioFlush() {
                    audioPlayer.flush()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopReceiver()
                stopSelf()
                START_NOT_STICKY
            }
            else -> {
                startReceiver()
                START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopReceiver()
        serviceExecutor.shutdown()
        super.onDestroy()
    }

    private fun startReceiver() {
        val deviceName = ReceiverPrefs.getDeviceName(this)
        val deviceId = ReceiverPrefs.getOrCreateDeviceId(this)
        val notification = buildNotification("Starting AirPlay receiver ($deviceName)…")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val targetHz = ReceiverPrefs.getTargetRefreshRateHz(this)
        val displayConfig = ReceiverPrefs.resolveDisplayConfig(this)
        acquireWifiLock()
        updateSnapshot(
            ReceiverSnapshot(
                status = ReceiverStatus.STARTING,
                deviceName = deviceName,
                deviceId = deviceId,
                ipAddress = ReceiverPrefs.getPrimaryIpv4Address() ?: "Unavailable",
                displayRefreshHz = targetHz,
                targetWidth = displayConfig.width,
                targetHeight = displayConfig.height,
                targetFps = displayConfig.fps,
                scalingMode = displayConfig.scalingMode
            )
        )

        serviceExecutor.execute {
            mdnsService.stopAdvertising()
            val port = airPlayBridge.start(
                deviceName = deviceName,
                deviceId = deviceId,
                port = ReceiverSnapshot.DEFAULT_AIRPLAY_PORT,
                width = displayConfig.width,
                height = displayConfig.height,
                // AirPlay AppleTV3,2 senders cap mirroring at 60 fps (30 fps reduces Wi-Fi load)
                fps = displayConfig.fps
            )
            if (port < 0) {
                Log.e(TAG, "Failed to start native UxPlay AirPlay server: code=$port")
                updateSnapshot(
                    currentSnapshot.copy(
                        status = ReceiverStatus.ERROR,
                        error = "Native AirPlay server failed to start (code $port)"
                    )
                )
            }
        }
    }

    private fun stopReceiver() {
        videoListener?.onVideoReset()
        val displayConfig = ReceiverPrefs.resolveDisplayConfig(this)
        updateSnapshot(
            ReceiverSnapshot(
                status = ReceiverStatus.IDLE,
                deviceName = ReceiverPrefs.getDeviceName(this),
                deviceId = ReceiverPrefs.getOrCreateDeviceId(this),
                ipAddress = ReceiverPrefs.getPrimaryIpv4Address() ?: "Unavailable",
                displayRefreshHz = ReceiverPrefs.getTargetRefreshRateHz(this),
                targetWidth = displayConfig.width,
                targetHeight = displayConfig.height,
                targetFps = displayConfig.fps,
                scalingMode = displayConfig.scalingMode
            )
        )
        serviceExecutor.execute {
            mdnsService.stopAdvertising()
            airPlayBridge.stop()
            audioPlayer.release()
            releaseWifiLock()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm.createWifiLock(mode, "MyAirReceiverWifiLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWifiLock() {
        try {
            wifiLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AirPlay Receiver",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java)
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentIntent = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateSnapshot(snapshot: ReceiverSnapshot) {
        currentSnapshot = snapshot
        mainHandler.post {
            stateListener?.invoke(snapshot)
        }
    }

    companion object {
        private const val TAG = "ReceiverService"
        const val ACTION_START = "com.myairreceiver.action.START"
        const val ACTION_STOP = "com.myairreceiver.action.STOP"
        const val ACTION_RELOAD = "com.myairreceiver.action.RELOAD"

        private const val CHANNEL_ID = "myairreceiver_service"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var currentSnapshot: ReceiverSnapshot = ReceiverSnapshot()
            private set

        @Volatile
        var stateListener: ((ReceiverSnapshot) -> Unit)? = null

        @Volatile
        var videoListener: VideoListener? = null

        fun start(context: Context) {
            val intent = Intent(context, ReceiverService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun reload(context: Context) {
            if (currentSnapshot.status == ReceiverStatus.IDLE) return
            val intent = Intent(context, ReceiverService::class.java).setAction(ACTION_RELOAD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ReceiverService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
