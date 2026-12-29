# Agent Instructions

Read [CONTEXT.md](./CONTEXT.md) before making changes.

## Key Rules
- **Clean-room only:** Implement using standard Android APIs and properly licensed open-source libraries. Never import proprietary APK code or binaries.
- **Target hardware first:** Primary target is **HiDPTAndroid_Hi3751V320** (Android **4.4.2 / API 19**, 32-bit **`armeabi-v7a`**, **~512 MB RAM**). Keep `minSdk = 19` and avoid React Native, Jetpack Compose, or heavy AndroidX bloat.
- **API 19 compatibility:** Always guard API 21+/26+/29+/33+ calls with `Build.VERSION.SDK_INT` checks. Do not rely on `NsdManager.setAttribute()` (API 21+ only); use `MdnsService.kt`'s direct UDP multicast responder for AirPlay/RAOP TXT records.
- **NDK note:** If adding C/C++ native code (e.g., ALAC decoder or AirPlay crypto/pairing), note that NDK r26+ dropped API 19 — use **NDK r25c** targeting `armeabi-v7a`.
- **TV UX:** Keep all interactive controls D-pad focusable with clear focus highlights (`android.hardware.touchscreen` and `android.software.leanback` both `required="false"`).
- **Package name:** `com.myairreceiver`.
- **Legacy `src/`:** The original React Native TypeScript scaffold in `src/` is retained only for reference and is not wired into the Android build.
