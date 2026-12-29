# Agent Handoff Context — MyAirReceiver (Android TV)

> **Purpose:** Give an AI coding agent full context to build, test, and iterate on this AirPlay receiver targeting older Android TV hardware.

## Project Goal & Hardware Target

Build an **AirPlay screen mirroring receiver app** for Android TV targeting **1080p @ 60 Hz**:
- **Primary device:** `HiDPTAndroid_Hi3751V320` (HiSilicon Hi3751V320 smart TV board)
- **Typical specs:** **Android 4.4.2 (KitKat, API 19)**, **32-bit `armeabi-v7a`**, **~512 MB RAM**
  - Verify exact props once connected via `adb`:
    `adb shell "getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abi; free -m"`
- **User-selected core:** **UxPlay** (`FDH2/UxPlay`, **GPLv3**) compiled via **NDK r25c** with static **OpenSSL 3.0.15 `libcrypto.a`** and static **`libplist`** (pure C).
- **1080p60 note:** The AirPlay server advertises `1920x1080`, `refreshRate = 60 Hz`, `maxFPS = 60`, and configures hardware `MediaCodec` with `KEY_FRAME_RATE = 60` (`KEY_PRIORITY = 0` & `KEY_OPERATING_RATE = 60` on API 23+). Actual sustained FPS on `HiDPTAndroid_Hi3751V320` depends on the TV board's OMX H.264 decoder ceiling and Wi-Fi throughput; live `WxH • fps • kbps` stats are shown on the overlay.

## Architecture Overview

```text
android/app/src/main/java/com/myairreceiver/
  ├── MainActivity.kt                D-pad-friendly Android TV UI + auto-fullscreen SurfaceView + live stats overlay
  ├── receiver/
  │   ├── ReceiverState.kt           Status enum, snapshot model, TARGET_WIDTH/HEIGHT/FPS (1920x1080@60)
  │   ├── AirPlayNativeBridge.kt     JNI wrapper loading libmyairreceiver_native.so
  │   ├── MdnsService.kt             API 19-safe pure-Kotlin mDNS/DNS-SD responder (224.0.0.251:5353)
  │   │                              broadcasting exact wire TXT records from UxPlay (pk, features, srcvers, etc.)
  │   └── ReceiverService.kt         Foreground service managing UxPlay + MdnsService + WifiLock lifecycle
  └── player/
      ├── VideoSurfaceController.kt  API 19-safe thread-locked MediaCodec (video/avc + video/hevc, 60 Hz hints)
      └── AudioPlayerController.kt   API 19-safe AudioTrack + MediaCodec (PCM, AAC-LC, AAC-ELD) + dB volume/flush

android/app/src/main/cpp/
  ├── CMakeLists.txt                 Builds plist, llhttp, playfair, fairplay_v2, airplay, alac, myairreceiver_native
  ├── dnssd_android_bridge.c         API 19-safe dnssd backend (avoids <ifaddrs.h> unavailable prior to API 24)
  ├── uxplay_jni.cpp                 JNI bridge around UxPlay raop_t + Apache-2.0 ALAC decoder + reusable jbyteArrays
  └── third_party/
      ├── UxPlay/                    FDH2/UxPlay shallow clone (GPLv3)
      ├── libplist/                  libimobiledevice/libplist shallow clone (LGPLv2.1+)
      ├── alac/                      macosforge/alac shallow clone (Apache-2.0) for lossless ct=2 decoding
      └── openssl-android/           Prebuilt static OpenSSL 3.0.15 libcrypto.a + per-ABI headers
                                     (armeabi-v7a API 19, arm64-v8a API 21)
```

## Build & Toolchain Status (macOS)

- **Android SDK:** `~/Library/Android/sdk` (`android-37.0`, `build-tools 37.0.0`, `cmake 4.4.5`).
- **NDK:** **`25.2.9519653` (NDK r25c)** — required because NDK r26+ dropped API 19.
- **Gradle / AGP / Kotlin:** Gradle `9.4.1`, AGP `9.2.1` (built-in Kotlin `2.3.21`), `minSdk = 19`, `targetSdk = 34`, `compileSdk = 37`, ABIs: `armeabi-v7a`, `arm64-v8a`.
- **JDK:** Android Studio bundled JBR (`OpenJDK 25.0.4.1`):
  ```bash
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
  cd android && ./gradlew :app:assembleDebug
  ```
- **Build output:** `android/app/build/outputs/apk/debug/app-debug.apk` (~4.5 MB, both ABIs).
- **Legacy `src/`:** Original React Native scaffold remains unused as historical reference.

## Verification Completed

- Built both `armeabi-v7a` (API 19) and `arm64-v8a` (API 21) `libmyairreceiver_native.so` cleanly with NDK r25c.
- Verified live on `sdk_google_atv64_arm64` emulator:
  - `libmyairreceiver_native.so` loads cleanly, generates Ed25519 key in `filesDir/airplay_key.pem`, starts UxPlay RTSP/HTTP server on port `7000`, and starts `MdnsService` with matching TXT bytes.
  - Verified live `RTSP/1.0 GET /info` via `adb forward tcp:7000 tcp:7000` returns `200 OK` binary plist with `width: 1920`, `height: 1080`, `refreshRate: 0.016666666666666666` (60 Hz), `maxFPS: 60`.

- **AirPlay audio implemented:**
  - `ct = 1` (PCM 44.1 kHz / 16-bit stereo): direct `AudioTrack` output.
  - `ct = 2` (ALAC): decoded in native C++ via Apache-2.0 `macosforge/alac` → PCM → `AudioTrack`.
  - `ct = 4` (AAC-LC) & `ct = 8` (AAC-ELD, screen mirroring audio): decoded via `MediaCodec` (`audio/mp4a-latm`) → `AudioTrack`.
  - AirPlay dB volume (`-144.0` mute .. `0.0`) mapped to linear gain (`setStereoVolume` on API `< 21`, `setVolume` on API `>= 21`) and `flush` wired.
  - Both `armeabi-v7a` (API 19) and `arm64-v8a` (API 21) compile cleanly (`BUILD SUCCESSFUL`).

## Next Milestones

- **Verify audio + mirroring on phone & `HiDPTAndroid_Hi3751V320` TV:** Test macOS Screen Mirroring audio (AAC-ELD) and AirPlay music/audio-only (ALAC), checking `AudioPlayerController` / `UxPlayJNI` logs and actual `WxH • fps • kbps` on the TV board.
- **MdnsService MTU hardening:** Split `_airplay._tcp` and `_raop._tcp` into two UDP packets (or add DNS name compression) so long TV names never approach the 1500-byte MTU on picky routers.
- **Optional A/V sync & cleanup:** Tune audio/video latency offset if needed after real-TV testing; optionally remove unused `ndk/28.2.13676358` + `node_modules/` if disk space runs low.
