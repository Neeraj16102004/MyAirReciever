package com.myairreceiver.receiver

import android.content.Context
import android.util.Log
import java.io.File

/**
 * JNI bridge to the native UxPlay (GPLv3) AirPlay/RAOP core compiled with NDK r25c.
 *
 * Advertises the configured display resolution and frame rate to AirPlay senders and forwards
 * decrypted H.264/H.265 Annex-B access units to [VideoSurfaceController] via listeners.
 */
class AirPlayNativeBridge(private val context: Context) {

    interface Listener {
        fun onMdnsReady(airPlayPort: Int, raopPort: Int, airPlayTxt: ByteArray, raopTxt: ByteArray)
        fun onStateChanged(state: ReceiverStatus, clientName: String?)
        fun onVideoConfig(isH265: Boolean, width: Int, height: Int)
        fun onVideoFrame(data: ByteArray, length: Int, isH265: Boolean, ptsUs: Long)
        fun onVideoReset()
        fun onStats(fps: Int, kbps: Int)
        fun onAudioFormat(ct: Int, spf: Int)
        fun onAudioFrame(ct: Int, data: ByteArray, length: Int, ptsUs: Long)
        fun onAudioVolume(volumeDb: Float)
        fun onAudioFlush()
    }

    @Volatile
    var listener: Listener? = null

    fun start(
        deviceName: String,
        deviceId: String,
        port: Int = ReceiverSnapshot.DEFAULT_AIRPLAY_PORT,
        width: Int = ReceiverSnapshot.DEFAULT_WIDTH,
        height: Int = ReceiverSnapshot.DEFAULT_HEIGHT,
        fps: Int = ReceiverSnapshot.MIN_TARGET_HZ
    ): Int {
        if (!libraryLoaded) {
            Log.e(TAG, "Native library myairreceiver_native failed to load: $loadError")
            return -100
        }
        val keyfile = File(context.filesDir, "airplay_key.pem").absolutePath
        return nativeStart(deviceName, deviceId, keyfile, port, width, height, fps)
    }

    fun stop() {
        if (libraryLoaded) {
            nativeStop()
        }
    }

    // Called from native code (uxplay_jni.cpp)
    @Suppress("unused")
    fun onMdnsReady(airPlayPort: Int, raopPort: Int, airPlayTxt: ByteArray, raopTxt: ByteArray) {
        listener?.onMdnsReady(airPlayPort, raopPort, airPlayTxt, raopTxt)
    }

    @Suppress("unused")
    fun onStateChanged(state: String, clientName: String?) {
        val status = try {
            ReceiverStatus.valueOf(state)
        } catch (_: Exception) {
            ReceiverStatus.ADVERTISING
        }
        listener?.onStateChanged(status, clientName)
    }

    @Suppress("unused")
    fun onVideoConfig(isH265: Boolean, width: Int, height: Int) {
        listener?.onVideoConfig(isH265, width, height)
    }

    @Suppress("unused")
    fun onVideoFrame(data: ByteArray, length: Int, isH265: Boolean, ptsUs: Long) {
        listener?.onVideoFrame(data, length, isH265, ptsUs)
    }

    @Suppress("unused")
    fun onVideoReset() {
        listener?.onVideoReset()
    }

    @Suppress("unused")
    fun onStats(fps: Int, kbps: Int) {
        listener?.onStats(fps, kbps)
    }

    @Suppress("unused")
    fun onAudioFormat(ct: Int, spf: Int) {
        listener?.onAudioFormat(ct, spf)
    }

    @Suppress("unused")
    fun onAudioFrame(ct: Int, data: ByteArray, length: Int, ptsUs: Long) {
        listener?.onAudioFrame(ct, data, length, ptsUs)
    }

    @Suppress("unused")
    fun onAudioVolume(volumeDb: Float) {
        listener?.onAudioVolume(volumeDb)
    }

    @Suppress("unused")
    fun onAudioFlush() {
        listener?.onAudioFlush()
    }

    private external fun nativeStart(
        deviceName: String,
        deviceId: String,
        keyfilePath: String,
        port: Int,
        width: Int,
        height: Int,
        fps: Int
    ): Int

    private external fun nativeStop()

    companion object {
        private const val TAG = "AirPlayNativeBridge"

        private var libraryLoaded = false
        private var loadError: String? = null

        init {
            try {
                System.loadLibrary("myairreceiver_native")
                libraryLoaded = true
            } catch (t: Throwable) {
                libraryLoaded = false
                loadError = t.message
                Log.e(TAG, "Failed to load myairreceiver_native", t)
            }
        }
    }
}
