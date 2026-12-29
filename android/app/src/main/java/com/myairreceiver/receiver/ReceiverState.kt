package com.myairreceiver.receiver

import android.content.Context
import android.os.Build
import android.view.Display
import android.view.WindowManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.Random
import kotlin.math.roundToInt

enum class ReceiverStatus {
    IDLE,
    STARTING,
    ADVERTISING,
    CONNECTED,
    STREAMING,
    ERROR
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
    val error: String? = null
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "MyAirReceiver TV"
        const val DEFAULT_AIRPLAY_PORT = 7000
        const val DEFAULT_RAOP_PORT = 7000
        const val TARGET_WIDTH = 1920
        const val TARGET_HEIGHT = 1080
        const val MIN_TARGET_HZ = 60
        const val MAX_TARGET_HZ = 240
    }
}

object ReceiverPrefs {
    private const val PREFS_NAME = "myairreceiver_prefs"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_ONBOARDING_SEEN = "onboarding_seen"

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
     * (e.g., 120 Hz over 144 Hz for judder-free 60 fps pacing) at the active resolution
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
            // Prefer exact 60 Hz multiples (60 / 120 / 180 / 240) so 60 fps has zero judder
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
