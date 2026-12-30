package com.myairreceiver.player

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware H.264 / H.265 MediaCodec video controller tuned for smooth playback across
 * Android 4.4.2 (API 19) TV boards (e.g., Hi3751V320) and high-refresh phones.
 *
 * Key smoothness optimizations:
 *  - Dedicated output drain thread (display priority) prevents blocking UxPlay's TCP
 *    receive thread on OMX dequeueOutputBuffer/SurfaceFlinger swaps.
 *  - API 19-20 software pacing smooths bursty Wi-Fi arrivals onto a steady frame grid
 *    (API 21+ uses native releaseOutputBuffer(index, renderTimeNs) vsync scheduling).
 *  - Normalizes PTS relative to the first frame (avoids 32-bit OMX overflow on older SoCs).
 *  - Emits 2-second perf stats (in/out FPS, drops, max input wait ms) for live diagnosis.
 */
class VideoSurfaceController(
    private val surfaceView: SurfaceView,
    private val onSurfaceReady: (Boolean) -> Unit = {}
) : SurfaceHolder.Callback {

    private val lifecycleLock = Any()

    @Volatile
    private var videoCodec: MediaCodec? = null
    private var drainThread: Thread? = null
    private val drainRunning = AtomicBoolean(false)

    private var activeSurface: Surface? = null
    private var currentMime: String = MIME_AVC
    private var currentWidth: Int = 1280
    private var currentHeight: Int = 720
    private var targetRefreshHz: Int = 60
    private var targetFps: Int = 60
    private var pendingConfig: Boolean = false
    private val bufferInfo = MediaCodec.BufferInfo()

    // Relative PTS baseline (avoids huge NTP wall-clock timestamps on older OMX codecs)
    private var basePtsUs: Long = -1L
    private var lastSubmittedPtsUs: Long = 0L

    // Output pacing state
    @Volatile
    private var nextRenderTimeNs: Long = 0L

    // 2-second perf telemetry
    @Volatile
    private var statsStartMs: Long = 0L
    @Volatile
    private var inFrames: Int = 0
    @Volatile
    private var outFrames: Int = 0
    @Volatile
    private var droppedIn: Int = 0
    @Volatile
    private var maxInputWaitMs: Long = 0L

    init {
        surfaceView.keepScreenOn = true
        surfaceView.holder.addCallback(this)
    }

    fun setTargetRefreshRate(hz: Int) {
        val clamped = hz.coerceIn(60, 240)
        synchronized(lifecycleLock) {
            targetRefreshHz = clamped
            activeSurface?.let { surface ->
                applySurfaceFrameRateLocked(surface)
            }
        }
    }

    fun setTargetFrameRate(fps: Int) {
        val clamped = if (fps == 30) 30 else 60
        synchronized(lifecycleLock) {
            targetFps = clamped
            nextRenderTimeNs = 0L
            activeSurface?.let { surface ->
                applySurfaceFrameRateLocked(surface)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(lifecycleLock) {
            activeSurface = holder.surface
            applySurfaceFrameRateLocked(holder.surface)
            if (pendingConfig) {
                startVideoDecoderLocked(currentMime == MIME_HEVC, currentWidth, currentHeight)
            }
        }
        onSurfaceReady(true)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        synchronized(lifecycleLock) {
            activeSurface = holder.surface
            applySurfaceFrameRateLocked(holder.surface)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(lifecycleLock) {
            activeSurface = null
            releaseVideoLocked()
        }
        onSurfaceReady(false)
    }

    fun configureStream(isH265: Boolean, width: Int, height: Int) {
        synchronized(lifecycleLock) {
            currentMime = if (isH265) MIME_HEVC else MIME_AVC
            currentWidth = if (width > 0) width else currentWidth
            currentHeight = if (height > 0) height else currentHeight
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

        val wantedMime = if (isH265) MIME_HEVC else MIME_AVC
        var codec = videoCodec
        if (codec == null || currentMime != wantedMime) {
            synchronized(lifecycleLock) {
                if (videoCodec == null || currentMime != wantedMime) {
                    val surface = activeSurface ?: run {
                        pendingConfig = true
                        currentMime = wantedMime
                        return
                    }
                    if (!surface.isValid) return
                    startVideoDecoderLocked(isH265, currentWidth, currentHeight)
                }
                codec = videoCodec
            }
        }

        val activeCodec = codec ?: return
        val t0 = System.nanoTime()
        try {
            // Never drop H.264/H.265 reference frames on temporary decoder backpressure:
            // retry until an input buffer opens (while decoder is alive) so motion stays crisp.
            var inputIndex = -1
            var attempts = 0
            while (drainRunning.get() && videoCodec === activeCodec && attempts < MAX_INPUT_RETRIES) {
                inputIndex = activeCodec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (inputIndex >= 0) break
                attempts++
            }
            val waitMs = (System.nanoTime() - t0) / 1_000_000L
            if (waitMs > maxInputWaitMs) maxInputWaitMs = waitMs

            if (inputIndex >= 0) {
                val inputBuffer: ByteBuffer? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        activeCodec.getInputBuffer(inputIndex)
                    } else {
                        activeCodec.inputBuffers[inputIndex]
                    }
                inputBuffer?.let { buf ->
                    buf.clear()
                    if (length <= buf.remaining()) {
                        buf.put(data, 0, length)
                        val relPtsUs = normalizePtsUs(presentationTimeUs)
                        activeCodec.queueInputBuffer(inputIndex, 0, length, relPtsUs, 0)
                        inFrames++
                    } else {
                        droppedIn++
                        Log.w(TAG, "Frame too large for MediaCodec buffer: $length > ${buf.remaining()}")
                        activeCodec.queueInputBuffer(inputIndex, 0, 0, lastSubmittedPtsUs, 0)
                    }
                }
            } else {
                droppedIn++
                Log.w(TAG, "MediaCodec input stayed full after ${attempts * (INPUT_TIMEOUT_US / 1000)}ms (size=$length)")
            }
            maybeLogStats()
        } catch (e: Exception) {
            if (drainRunning.get()) {
                Log.w(TAG, "MediaCodec input error; resetting decoder", e)
                synchronized(lifecycleLock) {
                    releaseVideoLocked()
                }
            }
        }
    }

    fun reset() {
        synchronized(lifecycleLock) {
            pendingConfig = false
            basePtsUs = -1L
            nextRenderTimeNs = 0L
            releaseVideoLocked()
        }
    }

    fun release() {
        synchronized(lifecycleLock) {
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

    private fun startDrainThreadLocked(codec: MediaCodec) {
        stopDrainThreadLocked()
        drainRunning.set(true)
        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            while (drainRunning.get()) {
                val c = videoCodec ?: break
                if (c !== codec) break
                try {
                    val outputIndex = c.dequeueOutputBuffer(bufferInfo, OUTPUT_DEQUEUE_TIMEOUT_US)
                    if (outputIndex >= 0) {
                        val frameIntervalNs = 1_000_000_000L / targetFps.coerceIn(30, 60)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            val nowNs = System.nanoTime()
                            if (nextRenderTimeNs == 0L || nowNs - nextRenderTimeNs > MAX_LATE_RESET_NS) {
                                nextRenderTimeNs = nowNs + JITTER_CUSHION_NS
                            }
                            val renderTimeNs = nextRenderTimeNs
                            nextRenderTimeNs = (renderTimeNs + frameIntervalNs)
                                .coerceAtMost(nowNs + MAX_LEAD_NS)
                            c.releaseOutputBuffer(outputIndex, renderTimeNs)
                        } else {
                            // API 19-20: release immediately so OMX hardware decoders with small
                            // output buffer pools (e.g., Hi3751V320) never starve during motion.
                            c.releaseOutputBuffer(outputIndex, true)
                        }
                        outFrames++
                    }
                } catch (e: Exception) {
                    if (drainRunning.get()) {
                        Log.w(TAG, "MediaCodec output drain error", e)
                    }
                    break
                }
            }
        }, "VideoOutputDrainer")
        drainThread = thread
        thread.start()
    }

    private fun stopDrainThreadLocked() {
        drainRunning.set(false)
        val t = drainThread ?: return
        drainThread = null
        t.interrupt()
        try {
            t.join(120L)
        } catch (_: InterruptedException) {
        }
    }

    private fun maybeLogStats() {
        val nowMs = System.currentTimeMillis()
        if (statsStartMs == 0L) {
            statsStartMs = nowMs
            return
        }
        val elapsed = nowMs - statsStartMs
        if (elapsed >= 2000L) {
            val secs = elapsed / 1000.0
            val inFps = (inFrames / secs).toInt()
            val outFps = (outFrames / secs).toInt()
            val drops = droppedIn
            val maxWait = maxInputWaitMs
            statsStartMs = nowMs
            inFrames = 0
            outFrames = 0
            droppedIn = 0
            maxInputWaitMs = 0L
            Log.i(
                TAG,
                "Stats ${currentWidth}x$currentHeight target=${targetFps}fps in=${inFps}fps out=${outFps}fps dropIn=$drops maxWait=${maxWait}ms"
            )
        }
    }

    private fun applySurfaceFrameRateLocked(surface: Surface) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && surface.isValid) {
            try {
                // Declare the real AirPlay source cadence (30 or 60 fps) so SurfaceFlinger
                // selects an exact integer multiple (e.g., 60 Hz or 120 Hz instead of 144 Hz).
                val cadence = targetFps.coerceIn(30, 60).toFloat()
                surface.setFrameRate(cadence, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                Log.i(TAG, "Surface frame rate set to ${cadence}Hz FIXED_SOURCE (panel max=${targetRefreshHz}Hz)")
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
            // Keep decoder clocked at >= panel refresh rate and target fps
            val fps = targetFps.coerceIn(30, 60)
            val operatingRate = targetRefreshHz.coerceAtLeast(fps)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                format.setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time priority
                format.setInteger(MediaFormat.KEY_OPERATING_RATE, operatingRate)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            // Scale input buffer size by resolution to preserve RAM on 512 MB API 19 TV boards
            val maxInputBytes = when {
                width >= 2560 || height >= 1440 -> 4 * 1024 * 1024
                width >= 1920 || height >= 1080 -> 2 * 1024 * 1024
                else -> 1 * 1024 * 1024
            }
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInputBytes)

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, surface, null, 0)
            codec.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            codec.start()
            videoCodec = codec
            currentMime = mime
            currentWidth = width
            currentHeight = height
            pendingConfig = false
            basePtsUs = -1L
            nextRenderTimeNs = 0L
            statsStartMs = 0L
            inFrames = 0
            outFrames = 0
            droppedIn = 0
            maxInputWaitMs = 0L
            applySurfaceFrameRateLocked(surface)
            startDrainThreadLocked(codec)
            Log.i(
                TAG,
                "Started $mime MediaCodec decoder (${width}x$height, operatingRate=${operatingRate}Hz, ${fps}fps paced, async drain)"
            )
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start $mime decoder (${width}x$height)", e)
            releaseVideoLocked()
            false
        }
    }

    private fun releaseVideoLocked() {
        stopDrainThreadLocked()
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
        private const val INPUT_TIMEOUT_US = 25_000L
        private const val MAX_INPUT_RETRIES = 8              // wait up to 200ms rather than corrupt H.264 refs
        private const val OUTPUT_DEQUEUE_TIMEOUT_US = 5_000L
        private const val JITTER_CUSHION_NS = 4_000_000L     // 4ms cushion keeps latency low & steady
        private const val MAX_LATE_RESET_NS = 40_000_000L    // re-anchor if >40ms behind
        private const val MAX_LEAD_NS = 25_000_000L          // cap lead so frames never pile up
    }
}
