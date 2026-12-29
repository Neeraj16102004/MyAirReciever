# MyAirReceiver

Open-source **AirPlay screen mirroring & audio receiver** for **Android TV** (built for low-RAM **Android 4.4.2 / API 19** smart TVs such as `HiDPTAndroid_Hi3751V320`, `armeabi-v7a`, ~512 MB RAM, as well as modern `arm64-v8a` Android TVs and phones).

## Features
- **AirPlay Screen Mirroring (1080p60 target):** Powered by `UxPlay`'s protocol core compiled via NDK r25c, rendered through hardware `MediaCodec` (`video/avc` / `video/hevc`) onto a fullscreen `SurfaceView`.
- **AirPlay Audio:**
  - **PCM (`ct=1`)** → direct `AudioTrack` (`44.1 kHz / 16-bit / stereo`)
  - **ALAC (`ct=2`)** → native Apple `ALACDecoder` (Apache-2.0) → `AudioTrack`
  - **AAC-LC (`ct=4`) & AAC-ELD (`ct=8`)** → `MediaCodec` (`audio/mp4a-latm`) → `AudioTrack`
  - AirPlay dB volume control (`-144 dB` mute .. `0 dB`) and flush support
- **API 19-Safe mDNS Discovery:** Pure-Kotlin UDP multicast responder (`224.0.0.251:5353`) with `WifiManager.MulticastLock`, advertising exact wire TXT records from UxPlay for `_airplay._tcp` and `_raop._tcp` (avoids `NsdManager.setAttribute()`, which requires API 21+).
- **Smooth 60 fps & High-Refresh Handling:**
  - Enforces a `60 Hz` minimum target and advertises standard `1920x1080 @ 60 Hz` to AirPlay senders.
  - On API 23+ high-refresh displays (e.g., `120 Hz` / `144 Hz`), prefers the highest exact multiple of `60 Hz` (`120 Hz` over `144 Hz`) for judder-free pacing.
  - Uses `Surface.setFrameRate(60f, FIXED_SOURCE)` (API 30+), `KEY_LOW_LATENCY` (API 30+), relative PTS normalization (API 19 OMX safety), and `releaseOutputBuffer(index, renderTimeNs)` pacing (API 21+).
- **Lightweight Android TV UX:** Zero React Native, Compose, or AndroidX runtime overhead. Includes D-pad-navigable controls, Leanback launcher support, TV banner, live `WxH • fps • Hz • kbps` overlay, and foreground service persistence.

## Project Layout
```text
android/app/src/main/java/com/myairreceiver/
  ├── MainActivity.kt                D-pad TV UI, fullscreen SurfaceView, refresh-rate mode selection
  ├── receiver/
  │   ├── ReceiverState.kt           Status model, SharedPreferences, IPv4 & display refresh helpers
  │   ├── AirPlayNativeBridge.kt     JNI wrapper around libmyairreceiver_native.so
  │   ├── MdnsService.kt             API 19-safe UDP multicast responder (224.0.0.251:5353)
  │   └── ReceiverService.kt         Foreground service hosting UxPlay, mDNS, audio, and WifiLock
  └── player/
      ├── VideoSurfaceController.kt  Hardware MediaCodec H.264/H.265 decoder with 60 fps pacing
      └── AudioPlayerController.kt   AudioTrack + MediaCodec AAC-LC/AAC-ELD audio player

android/app/src/main/cpp/
  ├── CMakeLists.txt                 Builds plist, llhttp, playfair, fairplay_v2, airplay, alac, JNI
  ├── dnssd_android_bridge.c         API 19-safe dnssd backend (avoids <ifaddrs.h> prior to API 24)
  └── uxplay_jni.cpp                 JNI bridge + ALAC decoder + reusable low-GC buffers

scripts/setup_native_deps.sh         Fetches pinned third-party deps & builds OpenSSL libcrypto.a
```

> The original React Native scaffold under `src/` is retained only for historical reference and is not wired into the Android build.

## Prerequisites
- **Android Studio** (or Android SDK `android-37.0`, `build-tools 37.0.0`, `cmake 4.4.5`)
- **Android NDK r25c (`25.2.9519653`)** — required because NDK r26+ dropped API 19 support
- **JDK:** Android Studio's bundled JBR (or JDK 17+)
- **Host build tools:** `git`, `curl`, `tar`, `make`, `perl`

## Build Instructions
```bash
# 1. Fetch pinned native sources (UxPlay, libplist, alac) and build OpenSSL 3.0.15 libcrypto.a
./scripts/setup_native_deps.sh

# 2. Build debug APK (both armeabi-v7a API 19 and arm64-v8a API 21)
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
cd android
./gradlew :app:assembleDebug

# 3. Install on an Android TV / phone on the same Wi-Fi/Ethernet subnet as your Mac/iPhone
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Notes for Testing
- **Android Emulator:** Default QEMU user-mode NAT (`10.0.2.15`) blocks multicast mDNS (`224.0.0.251:5353`) from your Mac/iPhone. Test AirPlay discovery and mirroring on a physical Android TV or phone on the same LAN.
- **Target TV check (`HiDPTAndroid_Hi3751V320`):**
  ```bash
  adb shell "getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abi; free -m"
  ```
- **Logs:**
  ```bash
  adb logcat -s UxPlayJNI UxPlay MdnsService VideoSurfaceController AudioPlayerController
  ```

## License & Third-Party Notices
This project integrates the following open-source libraries (fetched via `scripts/setup_native_deps.sh`, not vendored in git):
- **[UxPlay](https://github.com/FDH2/UxPlay)** — GPLv3 (AirPlay/RAOP protocol core)
- **[libplist](https://github.com/libimobiledevice/libplist)** — LGPLv2.1+
- **[ALAC](https://github.com/macosforge/alac)** — Apache-2.0
- **[OpenSSL 3.0](https://www.openssl.org/)** — Apache-2.0
