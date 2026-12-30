package com.myairreceiver.receiver

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.view.Display
import android.view.WindowManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ReceiverStatus {
    IDLE,
    STARTING,
    ADVERTISING,
    CONNECTED,
    STREAMING,
    ERROR
}

/**
 * Selectable AirPlay display capability presets advertised to macOS / iOS senders.
 * Choosing a preset matching the TV panel avoids downscaling blur and reduces Wi-Fi load.
 */
enum class DisplayPreset(
    val title: String,
    val subtitle: String,
    val width: Int,
    val height: Int
) {
    AUTO("Auto (Detect TV)", "Matches detected TV screen resolution", 0, 0),
    P480("480p SD", "854 × 480 • Slow Wi-Fi / light load", 854, 480),
    P540("540p qHD", "960 × 540 • Lightweight 16:9", 960, 540),
    P720("720p HD", "1280 × 720 • Best for HD / Hi3751 TVs", 1280, 720),
    P768("768p WXGA", "1360 × 768 • Matches 1366×768 TV panels", 1360, 768),
    P1080("1080p Full HD", "1920 × 1080 • Crisp 1080p TVs", 1920, 1080),
    P1440("1440p QHD", "2560 × 1440 • 2K displays", 2560, 1440),
    P2160("4K UHD", "3840 × 2160 • 4K TVs (H.265/4K HW)", 3840, 2160);

    companion object {
        fun fromName(name: String?): DisplayPreset {
            if (name.isNullOrBlank()) return AUTO
            return values().firstOrNull { it.name == name } ?: AUTO
        }
    }
}

enum class ScalingMode(val label: String) {
    FIT("Fit (Keep Aspect)"),
    FILL("Fill (Stretch)");

    companion object {
        fun fromName(name: String?): ScalingMode {
            if (name.isNullOrBlank()) return FIT
            return values().firstOrNull { it.name == name } ?: FIT
        }
    }
}

data class ResolvedDisplayConfig(
    val preset: DisplayPreset,
    val width: Int,
    val height: Int,
    val fps: Int,
    val scalingMode: ScalingMode
) {
    val shortResLabel: String
        get() = when {
            width == 854 && height == 480 -> "480p"
            width == 960 && height == 540 -> "540p"
            width == 1280 && height == 720 -> "720p"
            width == 1360 && height == 768 -> "768p"
            width == 1920 && height == 1080 -> "1080p"
            width == 2560 && height == 1440 -> "1440p"
            width == 3840 && height == 2160 -> "4K"
            else -> "${width}×${height}"
        }
}

data class ReceiverSnapshot(
    val status: ReceiverStatus = ReceiverStatus.IDLE,
    val deviceName: String = DEFAULT_DEVICE_NAME,
    val deviceId: String = "",
    val ipAddress: String = "Unavailable",
    val airPlayPort: Int = DEFAULT_AIRPLAY_PORT,
    val raopPort: Int = DEFAULT_RAOP_PORT,
    val clientName: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val fps: Int = 0,
    val kbps: Int = 0,
    val displayRefreshHz: Int = MIN_TARGET_HZ,
    val targetWidth: Int = DEFAULT_WIDTH,
    val targetHeight: Int = DEFAULT_HEIGHT,
    val targetFps: Int = MIN_TARGET_HZ,
    val scalingMode: ScalingMode = ScalingMode.FIT,
    val error: String? = null
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "MyAirReceiver TV"
        const val DEFAULT_AIRPLAY_PORT = 7000
        const val DEFAULT_RAOP_PORT = 7000
        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720
        const val MIN_TARGET_HZ = 60
        const val MAX_TARGET_HZ = 240
        const val FPS_30 = 30
        const val FPS_60 = 60
    }
}

object ReceiverPrefs {
    private const val PREFS_NAME = "myairreceiver_prefs"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_ONBOARDING_SEEN = "onboarding_seen"
    private const val KEY_DISPLAY_PRESET = "display_preset"
    private const val KEY_TARGET_FPS = "target_fps"
    private const val KEY_SCALING_MODE = "scaling_mode"

    fun hasSeenOnboarding(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDING_SEEN, false)
    }

    fun setHasSeenOnboarding(context: Context, seen: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ONBOARDING_SEEN, seen)
            .apply()
    }

    fun getDeviceName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_DEVICE_NAME, null)
        if (!saved.isNullOrBlank()) return saved
        return ReceiverSnapshot.DEFAULT_DEVICE_NAME
    }

    fun setDeviceName(context: Context, name: String) {
        val cleaned = name.trim().ifEmpty { ReceiverSnapshot.DEFAULT_DEVICE_NAME }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_NAME, cleaned)
            .apply()
    }

    fun getDisplayPreset(context: Context): DisplayPreset {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISPLAY_PRESET, null)
        return DisplayPreset.fromName(saved)
    }

    fun setDisplayPreset(context: Context, preset: DisplayPreset) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISPLAY_PRESET, preset.name)
            .apply()
    }

    fun getTargetFps(context: Context): Int {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_TARGET_FPS, ReceiverSnapshot.FPS_60)
        return if (saved == ReceiverSnapshot.FPS_30) ReceiverSnapshot.FPS_30 else ReceiverSnapshot.FPS_60
    }

    fun setTargetFps(context: Context, fps: Int) {
        val normalized = if (fps == ReceiverSnapshot.FPS_30) ReceiverSnapshot.FPS_30 else ReceiverSnapshot.FPS_60
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_TARGET_FPS, normalized)
            .apply()
    }

    fun getScalingMode(context: Context): ScalingMode {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SCALING_MODE, null)
        return ScalingMode.fromName(saved)
    }

    fun setScalingMode(context: Context, mode: ScalingMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SCALING_MODE, mode.name)
            .apply()
    }

    /**
     * Returns the raw physical screen dimensions reported by Android (API 19+).
     */
    @Suppress("DEPRECATION")
    fun getRawDetectedDisplaySize(context: Context): Pair<Int, Int> {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val display = wm.defaultDisplay ?: return Pair(
                ReceiverSnapshot.DEFAULT_WIDTH,
                ReceiverSnapshot.DEFAULT_HEIGHT
            )
            val w: Int
            val h: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val mode = display.mode
                w = mode.physicalWidth
                h = mode.physicalHeight
            } else {
                val pt = Point()
                display.getRealSize(pt)
                w = pt.x
                h = pt.y
            }
            if (w > 0 && h > 0) Pair(w, h) else Pair(
                ReceiverSnapshot.DEFAULT_WIDTH,
                ReceiverSnapshot.DEFAULT_HEIGHT
            )
        } catch (_: Exception) {
            Pair(ReceiverSnapshot.DEFAULT_WIDTH, ReceiverSnapshot.DEFAULT_HEIGHT)
        }
    }

    /**
     * Returns the landscape, encoder-safe display resolution detected from the TV/device.
     * Snaps 1366x768 panels to 1360x768 (16-px aligned) to avoid OMX stride/blur artifacts
     * on older HiSilicon / KitKat decoders.
     */
    fun getAutoDisplaySize(context: Context): Pair<Int, Int> {
        val (rawW, rawH) = getRawDetectedDisplaySize(context)
        var w = max(rawW, rawH).coerceIn(640, 3840)
        var h = min(rawW, rawH).coerceIn(360, 2160)
        if (w == 1366 && h == 768) {
            w = 1360
        }
        // Keep even dimensions for YUV420 / H.264 encoders
        w = w and 0xFFFE
        h = h and 0xFFFE
        return Pair(w, h)
    }

    fun resolveDisplayConfig(context: Context): ResolvedDisplayConfig {
        val preset = getDisplayPreset(context)
        val (width, height) = if (preset == DisplayPreset.AUTO) {
            getAutoDisplaySize(context)
        } else {
            Pair(preset.width, preset.height)
        }
        return ResolvedDisplayConfig(
            preset = preset,
            width = width,
            height = height,
            fps = getTargetFps(context),
            scalingMode = getScalingMode(context)
        )
    }

    /**
     * Generates and persists a locally administered MAC-formatted device ID.
     * Avoids relying on WifiInfo.getMacAddress(), which returns a placeholder on Android 6+.
     */
    fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing

        val random = Random()
        val bytes = ByteArray(6)
        random.nextBytes(bytes)
        // Set locally administered bit (0x02) and clear multicast bit (0x01)
        bytes[0] = ((bytes[0].toInt() and 0xFE) or 0x02).toByte()
        val id = bytes.joinToString(":") { b ->
            String.format(Locale.US, "%02X", b.toInt() and 0xFF)
        }
        prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    fun getPrimaryIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val name = iface.name.lowercase(Locale.US)
                        if (name.startsWith("wlan") || name.startsWith("eth")) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun getDeviceAbiSummary(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Build.SUPPORTED_ABIS.joinToString(", ")
        } else {
            Build.CPU_ABI ?: "unknown"
        }
    }

    /**
     * Detects the highest supported display refresh rate at the current resolution
     * and enforces a 60 Hz minimum floor (capped at 240 Hz for AirPlay uint8 fields).
     */
    @Suppress("DEPRECATION")
    fun getTargetRefreshRateHz(context: Context): Int {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val display = wm.defaultDisplay ?: return ReceiverSnapshot.MIN_TARGET_HZ
            var maxHz = display.refreshRate
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = display.mode
                val modes = display.supportedModes
                for (mode: Display.Mode in modes) {
                    if (mode.physicalWidth == active.physicalWidth &&
                        mode.physicalHeight == active.physicalHeight &&
                        mode.refreshRate > maxHz
                    ) {
                        maxHz = mode.refreshRate
                    }
                }
            }
            maxHz.roundToInt().coerceIn(
                ReceiverSnapshot.MIN_TARGET_HZ,
                ReceiverSnapshot.MAX_TARGET_HZ
            )
        } catch (_: Exception) {
            ReceiverSnapshot.MIN_TARGET_HZ
        }
    }

    /**
     * Returns the Display.Mode ID preferring the highest exact multiple of 60 Hz
     * (e.g., 120 Hz over 144 Hz for judder-free 30/60 fps pacing) at the active resolution
     * on API 23+, or 0 on older versions.
     */
    @Suppress("DEPRECATION")
    fun getPreferredDisplayModeId(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return 0
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val display = wm.defaultDisplay ?: return 0
            val active = display.mode
            val sameResModes = display.supportedModes.filter { mode ->
                mode.physicalWidth == active.physicalWidth &&
                    mode.physicalHeight == active.physicalHeight &&
                    mode.refreshRate >= ReceiverSnapshot.MIN_TARGET_HZ - 0.5f
            }
            // Prefer exact 60 Hz multiples (60 / 120 / 180 / 240) so 30/60 fps has zero judder
            val bestExactMultiple = sameResModes
                .filter { mode ->
                    val hz = mode.refreshRate.roundToInt()
                    hz >= 60 && hz % 60 == 0
                }
                .maxByOrNull { it.refreshRate }
            val bestMode = bestExactMultiple ?: sameResModes.maxByOrNull { it.refreshRate } ?: return 0
            bestMode.modeId
        } catch (_: Exception) {
            0
        }
    }
}
