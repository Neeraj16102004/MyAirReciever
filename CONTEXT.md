# Agent Handoff Context — MyAirReceiver (Android TV)

> **Purpose:** Give an AI coding agent full context to build, test, and iterate on this AirPlay receiver targeting older Android TV hardware.

## Project Goal & Hardware Target

Build an open-source **AirPlay screen mirroring & audio receiver app** for Android TV targeting **1080p @ 60 Hz**:
- **Primary device:** `HiDPTAndroid_Hi3751V320` (HiSilicon Hi3751V320 smart TV board)
- **Typical specs:** **Android 4.4.2 (KitKat, API 19)**, **32-bit `armeabi-v7a`**, **~512 MB RAM**
  - Verify exact props once connected via `adb`:
    `adb shell "getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abi; free -m"`
- **Core stack:** **UxPlay** (`FDH2/UxPlay`, **GPLv3**) compiled via **NDK r25c** with static **OpenSSL 3.0.15 `libcrypto.a`**, static **`libplist`** (pure C), and Apache-2.0 **`macosforge/alac`** decoder.
- **License:** Project root includes verbatim GNU **GPL-3.0** [`LICENSE`](./LICENSE).

## Architecture Overview

```text
android/app/src/main/java/com/myairreceiver/
  ├── MainActivity.kt                D-pad TV UI, header logo, first-launch How to Connect dialog,
  │                                  fullscreen SurfaceView, refresh-rate mode selection (API 23+)
  ├── receiver/
  │   ├── ReceiverState.kt           Status model, SharedPreferences (incl. onboarding_seen), IPv4 & Hz helpers
  │   ├── AirPlayNativeBridge.kt     JNI wrapper loading libmyairreceiver_native.so
  │   ├── MdnsService.kt             API 19-safe pure-Kotlin mDNS/DNS-SD responder (224.0.0.251:5353)
  │   │                              broadcasting exact wire TXT records from UxPlay
  │   └── ReceiverService.kt         Foreground service managing UxPlay + MdnsService + audio + WifiLock
  └── player/
      ├── VideoSurfaceController.kt  API 19-safe thread-locked MediaCodec (video/avc + video/hevc, 60 fps pacing)
      └── AudioPlayerController.kt   API 19-safe AudioTrack + MediaCodec (PCM, AAC-LC, AAC-ELD) + dB volume/flush

android/app/src/main/cpp/
  ├── CMakeLists.txt                 Builds plist, llhttp, playfair, fairplay_v2, airplay, alac, myairreceiver_native
  ├── dnssd_android_bridge.c         API 19-safe dnssd backend (avoids <ifaddrs.h> unavailable prior to API 24)
  ├── uxplay_jni.cpp                 JNI bridge around UxPlay raop_t + ALAC decoder + reusable low-GC jbyteArrays
  └── third_party/                   Gitignored; fetched/built via ./scripts/setup_native_deps.sh
```

## Build & Toolchain Status (macOS)

- **Android SDK:** `~/Library/Android/sdk` (`android-37.0`, `build-tools 37.0.0`, `cmake 4.4.5`).
- **NDK:** **`25.2.9519653` (NDK r25c)** — required because NDK r26+ dropped API 19.
- **Gradle / AGP / Kotlin:** Gradle `9.4.1`, AGP `9.2.1` (built-in Kotlin `2.3.21`), `minSdk = 19`, `targetSdk = 34`, `compileSdk = 37`, ABIs: `armeabi-v7a`, `arm64-v8a`.
- **Current app version:** `0.2.2` (`versionCode = 3`), published as GitHub pre-release `v0.2.2`.
- **JDK:** Android Studio bundled JBR (`OpenJDK 25.0.4.1`):
  ```bash
  ./scripts/setup_native_deps.sh
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
  cd android && ./gradlew :app:assembleDebug
  ```
- **Reproducible deps:** `scripts/setup_native_deps.sh` pins exact SHAs for `UxPlay`, `libplist`, and `alac`, and builds OpenSSL `3.0.15` `libcrypto.a` per ABI.
- **Legacy `src/`:** Original React Native scaffold remains unused as historical reference.

## Verified Status (`v0.2.2`)

- **Phone (Motorola Edge 50 Pro, Android 16, `arm64-v8a`):** Real macOS AirPlay screen mirroring **and** audio working end-to-end.
- **TV Emulator (`sdk_google_atv64_arm64`):** Verified UI, custom logo & TV banner, first-launch **How to Connect** popup + persistence (`onboarding_seen`), D-pad controls, and live `RTSP/1.0 GET /info` returning `1920×1080`, `refreshRate = 1/60`, `maxFPS = 60`.
- **Universal Release APK (`MyAirReceiver-v0.2.2-universal.apk`):** Binary-verified (`minSdk 19`, `targetSdk 34`, `armeabi-v7a` + `arm64-v8a`, v1/v2/v3 signed, only core Android system `.so` deps).
- **Smooth 60 fps tuning:** Always advertises standard `60 Hz / maxFPS = 60` to AirPlay senders (avoids non-60Hz throttling), prefers exact 60 Hz display mode multiples (`120 Hz` over `144 Hz`) on API 23+, uses `Surface.setFrameRate(60f, FIXED_SOURCE)` (API 30+), `KEY_LOW_LATENCY` (API 30+), relative PTS normalization, and `releaseOutputBuffer(index, renderTimeNs)` pacing (API 21+). Enabled `clientFPSdata = 1` for sender FPS logs.
- **Callbacks:** Registered `cb_conn_feedback` (fixes ~2s heartbeat `SIGSEGV`) plus safe non-auth callback stubs.

## Next Milestones

- **Physical `HiDPTAndroid_Hi3751V320` test:** Install `v0.2.2` on the real TV board, confirm exact API/ABI/RAM via `adb`, test macOS Screen Mirroring (check `AAC-ELD` profile `39` support on KitKat OMX and real sustained FPS) and AirPlay music (`ALAC`).
- **MdnsService MTU hardening:** Split `_airplay._tcp` and `_raop._tcp` into two UDP packets (or add DNS name compression) so long TV names never approach the 1500-byte MTU on picky routers.
- **Production signing & cleanup:** Switch release signing from debug keystore to a private keystore (out of git) when moving past pre-releases; optionally remove unused root RN files (`package-lock.json`, etc.) and `agent Prompt`.
