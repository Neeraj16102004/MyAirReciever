# Agent Instructions

Read [CONTEXT.md](./CONTEXT.md) before making changes.

## Key Rules
- **License & clean-room:** Repository is **GPL-3.0** (due to `UxPlay`). Fetch third-party sources via `./scripts/setup_native_deps.sh` — do not commit `android/app/src/main/cpp/third_party/`, `.cxx/`, `releases/`, APKs, or proprietary binaries.
- **Target hardware first:** Primary target is **HiDPTAndroid_Hi3751V320** (Android **4.4.2 / API 19**, 32-bit **`armeabi-v7a`**, **~512 MB RAM**). Keep `minSdk = 19` and avoid React Native, Jetpack Compose, or heavy AndroidX bloat.
- **API 19 compatibility:** Always guard API 21+/23+/26+/29+/30+/33+ calls with `Build.VERSION.SDK_INT` checks. Do not rely on `NsdManager.setAttribute()` (API 21+ only); use `MdnsService.kt`'s direct UDP multicast responder for AirPlay/RAOP TXT records.
- **NDK note:** NDK r26+ dropped API 19 — use **NDK r25c (`25.2.9519653`)** targeting `armeabi-v7a` and `arm64-v8a`.
- **TV UX:** Keep all interactive controls D-pad focusable with clear focus highlights (`android.hardware.touchscreen`, `android.hardware.wifi`, and `android.software.leanback` all `required="false"`).
- **Package name:** `com.myairreceiver`.
- **Legacy `src/`:** The original React Native TypeScript scaffold in `src/` is retained only for reference and is not wired into the Android build.
