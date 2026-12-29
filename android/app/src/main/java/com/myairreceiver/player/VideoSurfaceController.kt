package com.myairreceiver.player

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer

/**
 * Hardware H.264 / H.265 MediaCodec video controller tuned for smooth, constant
 * 60 fps+ mirroring across Android 4.4.2 (API 19) TVs and high-refresh phones.
 *
 * Key pacing & API 19 safeguards:
 *  - Normalizes PTS relative to the first frame (avoids 32-bit OMX overflow on older SoCs).
 *  - Drains output buffers BEFORE dequeueing input so IDR/P-frames aren't dropped under load.
 *  - Uses Surface.setFrameRate() (API 30+) and releaseOutputBuffer(index, renderTimeNs)
 *    (API 21+) for jitter-free frame cadence anchored to the panel's vsync grid.
 */
class VideoSurfaceController(
    private val surfaceView: SurfaceView,
    private val onSurfaceReady: (Boolean) -> Unit = {}
) : SurfaceHolder.Callback {

    private val lock = Any()
    private var videoCodec: MediaCodec? = null
    private var activeSurface: Surface? = null
    private var currentMime: String = MIME_AVC
    private var currentWidth: Int = 1920
    private var currentHeight: Int = 1080
    private var targetRefreshHz: Int = 60
    private var pendingConfig: Boolean = false
    private val bufferInfo = MediaCodec.BufferInfo()

    // Relative PTS baseline (avoids huge NTP wall-clock timestamps on older OMX codecs)
    private var basePtsUs: Long = -1L
    private var lastSubmittedPtsUs: Long = 0L

    // Output pacing state (API 21+)
    private var nextRenderTimeNs: Long = 0L

    init {
        surfaceView.keepScreenOn = true
        surfaceView.holder.addCallback(this)
    }

    fun setTargetRefreshRate(hz: Int) {
        val clamped = hz.coerceIn(60, 240)
        synchronized(lock) {
            targetRefreshHz = clamped
            activeSurface?.let { surface ->
                applySurfaceFrameRateLocked(surface)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(lock) {
            activeSurface = holder.surface
            applySurfaceFrameRateLocked(holder.surface)
            if (pendingConfig) {
                startVideoDecoderLocked(currentMime == MIME_HEVC, currentWidth, currentHeight)
            }
        }
        onSurfaceReady(true)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        synchronized(lock) {
            activeSurface = holder.surface
            applySurfaceFrameRateLocked(holder.surface)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(lock) {
            activeSurface = null
            releaseVideoLocked()
        }
        onSurfaceReady(false)
    }

    fun configureStream(isH265: Boolean, width: Int, height: Int) {
        synchronized(lock) {
            currentMime = if (isH265) MIME_HEVC else MIME_AVC
            currentWidth = if (width > 0) width else 1920
            currentHeight = if (height > 0) height else 1080
            pendingConfig = true
            basePtsUs = -1L
            nextRenderTimeNs = 0L
            if (activeSurface != null && activeSurface!!.isValid) {
                startVideoDecoderLocked(isH265, currentWidth, currentHeight)
            }
        }
    }

    @Suppress("DEPRECATION")
    fun submitSample(data: ByteArray, length: Int, isH265: Boolean, presentationTimeUs: Long) {
        if (length <= 0) return
        synchronized(lock) {
            val wantedMime = if (isH265) MIME_HEVC else MIME_AVC
            if (videoCodec == null || currentMime != wantedMime) {
                val surface = activeSurface ?: run {
                    pendingConfig = true
                    currentMime = wantedMime
                    return
                }
                if (!surface.isValid) return
                startVideoDecoderLocked(isH265, currentWidth, currentHeight)
            }

            val codec = videoCodec ?: return
            try {
                // Drain ready output buffers first to keep decoder pipeline moving and free input slots
                drainOutputsLocked(codec)

                val inputIndex = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuffer: ByteBuffer? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            codec.getInputBuffer(inputIndex)
                        } else {
                            codec.inputBuffers[inputIndex]
                        }
                    inputBuffer?.let { buf ->
                        buf.clear()
                        if (length <= buf.remaining()) {
                            buf.put(data, 0, length)
                            val relPtsUs = normalizePtsUs(presentationTimeUs)
                            codec.queueInputBuffer(inputIndex, 0, length, relPtsUs, 0)
                        } else {
                            Log.w(TAG, "Frame too large for MediaCodec buffer: $length > ${buf.remaining()}")
                            codec.queueInputBuffer(inputIndex, 0, 0, lastSubmittedPtsUs, 0)
                        }
                    }
                } else {
                    Log.w(TAG, "MediaCodec input buffer busy after ${INPUT_TIMEOUT_US}us (size=$length)")
                }

                // Drain again immediately after queueing for minimal glass-to-glass latency
                drainOutputsLocked(codec)
            } catch (e: Exception) {
                Log.w(TAG, "MediaCodec decode error; resetting decoder", e)
                releaseVideoLocked()
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            pendingConfig = false
            basePtsUs = -1L
            nextRenderTimeNs = 0L
            releaseVideoLocked()
        }
    }

    fun release() {
        synchronized(lock) {
            releaseVideoLocked()
        }
    }

    private fun normalizePtsUs(rawPtsUs: Long): Long {
        if (basePtsUs < 0L || rawPtsUs < basePtsUs) {
            basePtsUs = rawPtsUs
        }
        val rel = (rawPtsUs - basePtsUs).coerceAtLeast(0L)
        lastSubmittedPtsUs = rel
        return rel
    }

    private fun drainOutputsLocked(codec: MediaCodec) {
        val frameIntervalNs = FRAME_INTERVAL_60HZ_NS
        var outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0L)
        while (outputIndex >= 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val nowNs = System.nanoTime()
                if (nextRenderTimeNs == 0L || nowNs - nextRenderTimeNs > MAX_LATE_RESET_NS) {
                    // Anchor a small cushion ahead of now to absorb Wi-Fi burst jitter
                    nextRenderTimeNs = nowNs + JITTER_CUSHION_NS
                }
                val renderTimeNs = nextRenderTimeNs
                // Advance steady 60 fps grid; cap lead time so latency never accumulates
                nextRenderTimeNs = (renderTimeNs + frameIntervalNs)
                    .coerceAtMost(nowNs + MAX_LEAD_NS)
                codec.releaseOutputBuffer(outputIndex, renderTimeNs)
            } else {
                // API 19-20: render immediately to Surface
                codec.releaseOutputBuffer(outputIndex, true)
            }
            outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0L)
        }
    }

    private fun applySurfaceFrameRateLocked(surface: Surface) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && surface.isValid) {
            try {
                // Always declare the real AirPlay source cadence (60 fps) so SurfaceFlinger
                // chooses 60 Hz or 120 Hz (exact integer multiple) instead of fractional 144 Hz.
                surface.setFrameRate(60.0f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                Log.i(TAG, "Surface frame rate set to 60.0Hz FIXED_SOURCE (panel max=${targetRefreshHz}Hz)")
            } catch (e: Exception) {
                Log.w(TAG, "surface.setFrameRate failed", e)
            }
        }
    }

    private fun startVideoDecoderLocked(isH265: Boolean, width: Int, height: Int): Boolean {
        val surface = activeSurface ?: return false
        releaseVideoLocked()
        val mime = if (isH265) MIME_HEVC else MIME_AVC
        return try {
            val format = MediaFormat.createVideoFormat(mime, width, height)
            // Keep decoder clocked at >= 60 fps (or device refresh rate if higher)
            val operatingRate = targetRefreshHz.coerceAtLeast(60)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                format.setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time priority
                format.setInteger(MediaFormat.KEY_OPERATING_RATE, operatingRate)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            // Larger input buffer for 1080p60 IDR keyframes on API 19+
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, surface, null, 0)
            codec.start()
            videoCodec = codec
            currentMime = mime
            currentWidth = width
            currentHeight = height
            pendingConfig = false
            basePtsUs = -1L
            nextRenderTimeNs = 0L
            applySurfaceFrameRateLocked(surface)
            Log.i(
                TAG,
                "Started $mime MediaCodec decoder (${width}x$height, operatingRate=${operatingRate}Hz, 60fps paced)"
            )
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start $mime decoder (${width}x$height)", e)
            releaseVideoLocked()
            false
        }
    }

    private fun releaseVideoLocked() {
        val codec = videoCodec ?: return
        videoCodec = null
        nextRenderTimeNs = 0L
        try {
            codec.stop()
        } catch (_: Exception) {
        }
        try {
            codec.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "VideoSurfaceController"
        private const val MIME_AVC = "video/avc"
        private const val MIME_HEVC = "video/hevc"
        private const val INPUT_TIMEOUT_US = 12_000L
        private const val FRAME_INTERVAL_60HZ_NS = 16_666_667L
        private const val JITTER_CUSHION_NS = 4_000_000L     // 4ms cushion keeps latency low & steady
        private const val MAX_LATE_RESET_NS = 40_000_000L    // re-anchor if >40ms behind
        private const val MAX_LEAD_NS = 25_000_000L          // cap lead so frames never pile up
    }
}
