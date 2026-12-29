package com.myairreceiver.player

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import java.nio.ByteBuffer
import kotlin.math.pow

/**
 * Clean, Android 4.4.2+ (API 19) compatible AirPlay audio playback pipeline.
 *
 * Handles:
 *  - ct = 1: Raw PCM 44.1 kHz / 16-bit / stereo (including ALAC already decoded in native C++)
 *  - ct = 4: AAC-LC (MediaCodec audio/mp4a-latm, AudioSpecificConfig 0x12 0x10)
 *  - ct = 8: AAC-ELD (MediaCodec audio/mp4a-latm, AudioSpecificConfig 0xF8 0xE8 0x50 0x00)
 *
 * Reuses a single PCM scratch buffer to minimize GC churn on 512 MB RAM TV boards.
 */
class AudioPlayerController {

    private val lock = Any()
    private var audioTrack: AudioTrack? = null
    private var codec: MediaCodec? = null
    private var activeCt: Int = 0
    private var currentVolumeGain: Float = 1.0f
    private var pcmScratch = ByteArray(16 * 1024)
    private val bufferInfo = MediaCodec.BufferInfo()

    fun configure(ct: Int, spf: Int) {
        synchronized(lock) {
            Log.i(TAG, "Configuring AirPlay audio: ct=$ct spf=$spf")
            ensureAudioTrackLocked()
            if (ct == CT_AAC_LC || ct == CT_AAC_ELD) {
                if (activeCt != ct || codec == null) {
                    startAacDecoderLocked(ct)
                }
            } else {
                releaseCodecLocked()
                activeCt = CT_PCM
            }
        }
    }

    @Suppress("DEPRECATION")
    fun submitFrame(ct: Int, data: ByteArray, length: Int, ptsUs: Long) {
        if (length <= 0) return
        synchronized(lock) {
            val track = ensureAudioTrackLocked() ?: return

            if (ct == CT_PCM) {
                track.write(data, 0, length)
                return
            }

            if (ct != CT_AAC_LC && ct != CT_AAC_ELD) {
                return
            }

            if (codec == null || activeCt != ct) {
                if (!startAacDecoderLocked(ct)) return
            }

            val decoder = codec ?: return
            try {
                val inputIndex = decoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuf: ByteBuffer? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            decoder.getInputBuffer(inputIndex)
                        } else {
                            decoder.inputBuffers[inputIndex]
                        }
                    inputBuf?.let { buf ->
                        buf.clear()
                        if (length <= buf.remaining()) {
                            buf.put(data, 0, length)
                            decoder.queueInputBuffer(inputIndex, 0, length, ptsUs, 0)
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, 0, ptsUs, 0)
                        }
                    }
                }

                var outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
                while (outputIndex >= 0) {
                    val size = bufferInfo.size
                    if (size > 0) {
                        val outBuf: ByteBuffer? =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                decoder.getOutputBuffer(outputIndex)
                            } else {
                                decoder.outputBuffers[outputIndex]
                            }
                        if (outBuf != null) {
                            if (pcmScratch.size < size) {
                                pcmScratch = ByteArray(size + 4096)
                            }
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + size)
                            outBuf.get(pcmScratch, 0, size)
                            track.write(pcmScratch, 0, size)
                        }
                    }
                    decoder.releaseOutputBuffer(outputIndex, false)
                    outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio MediaCodec error (ct=$ct); resetting decoder", e)
                releaseCodecLocked()
            }
        }
    }

    /**
     * Converts AirPlay volume in decibels (-144.0 = mute, -30.0..0.0 = active range)
     * to a linear gain factor and applies it to the AudioTrack.
     */
    @Suppress("DEPRECATION")
    fun setVolumeDb(volumeDb: Float) {
        val gain = if (volumeDb <= -144.0f) {
            0.0f
        } else {
            10.0.pow(0.05 * volumeDb.toDouble()).toFloat().coerceIn(0.0f, 1.0f)
        }
        synchronized(lock) {
            currentVolumeGain = gain
            audioTrack?.let { track ->
                applyVolumeLocked(track, gain)
            }
        }
    }

    fun flush() {
        synchronized(lock) {
            try {
                codec?.flush()
            } catch (_: Exception) {
            }
            audioTrack?.let { track ->
                try {
                    track.pause()
                    track.flush()
                    track.play()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun release() {
        synchronized(lock) {
            releaseCodecLocked()
            releaseAudioTrackLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureAudioTrackLocked(): AudioTrack? {
        audioTrack?.let { return it }
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val bufferBytes = (minBuf * 3).coerceAtLeast(16 * 1024)

            val track = AudioTrack(
                AudioManager.STREAM_MUSIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
                AudioTrack.MODE_STREAM
            )
            applyVolumeLocked(track, currentVolumeGain)
            track.play()
            audioTrack = track
            Log.i(TAG, "Started AudioTrack (${SAMPLE_RATE}Hz stereo PCM16, buf=$bufferBytes bytes)")
            track
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AudioTrack", e)
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun applyVolumeLocked(track: AudioTrack, gain: Float) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                track.setVolume(gain)
            } else {
                track.setStereoVolume(gain, gain)
            }
        } catch (_: Exception) {
        }
    }

    private fun startAacDecoderLocked(ct: Int): Boolean {
        releaseCodecLocked()
        val csd = if (ct == CT_AAC_ELD) CSD_AAC_ELD else CSD_AAC_LC
        val label = if (ct == CT_AAC_ELD) "AAC-ELD" else "AAC-LC"
        return try {
            val format = MediaFormat.createAudioFormat(MIME_AAC, SAMPLE_RATE, CHANNELS)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
            if (ct == CT_AAC_ELD) {
                // AACObjectELD = 39 (API 16+ standard value)
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, 39)
            } else {
                // AACObjectLC = 2
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, 2)
            }

            val decoder = MediaCodec.createDecoderByType(MIME_AAC)
            decoder.configure(format, null, null, 0)
            decoder.start()
            codec = decoder
            activeCt = ct
            Log.i(TAG, "Started $label MediaCodec audio decoder (44100Hz stereo)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start $label audio decoder", e)
            releaseCodecLocked()
            false
        }
    }

    private fun releaseCodecLocked() {
        val dec = codec ?: return
        codec = null
        activeCt = 0
        try {
            dec.stop()
        } catch (_: Exception) {
        }
        try {
            dec.release()
        } catch (_: Exception) {
        }
    }

    private fun releaseAudioTrackLocked() {
        val track = audioTrack ?: return
        audioTrack = null
        try {
            track.stop()
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "AudioPlayerController"
        private const val MIME_AAC = "audio/mp4a-latm"
        private const val SAMPLE_RATE = 44100
        private const val CHANNELS = 2
        private const val INPUT_TIMEOUT_US = 8_000L

        const val CT_PCM = 1
        const val CT_ALAC = 2
        const val CT_AAC_LC = 4
        const val CT_AAC_ELD = 8

        // ISO/IEC 14496-3 AudioSpecificConfig bytes (matching UxPlay audio_renderer.c)
        private val CSD_AAC_LC = byteArrayOf(0x12, 0x10)
        private val CSD_AAC_ELD = byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)
    }
}
