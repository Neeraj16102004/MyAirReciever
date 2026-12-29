<p align="center">
  <img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="MyAirReceiver Logo" />
</p>

<h1 align="center">MyAirReceiver</h1>

<p align="center">
  Open-source <strong>AirPlay screen mirroring &amp; audio receiver</strong> for <strong>Android TV</strong> and Android devices — engineered to run smoothly even on low-RAM <strong>Android 4.4.2 (KitKat / API 19)</strong> smart TVs.
</p>

<p align="center">
  <a href="https://github.com/Neeraj16102004/MyAirReciever/releases/latest">
    <img src="https://img.shields.io/badge/release-v0.2.2-38BDF8?style=flat-square" alt="Latest Release v0.2.2" />
  </a>
  <img src="https://img.shields.io/badge/Android-4.4.2%2B%20(API%2019%2B)-3DDC84?style=flat-square" alt="Android 4.4.2+ (API 19+)" />
  <img src="https://img.shields.io/badge/ABIs-armeabi--v7a%20%7C%20arm64--v8a-0EA5E9?style=flat-square" alt="ABIs" />
  <a href="./LICENSE">
    <img src="https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square" alt="License GPL-3.0" />
  </a>
</p>

---

## Features

- **AirPlay Screen Mirroring (1080p60 target):** Uses `UxPlay`'s protocol core compiled with **NDK r25c**, decoded via hardware `MediaCodec` (`video/avc` / `video/hevc`) onto a fullscreen `SurfaceView`.
- **AirPlay Audio:**
  - **PCM (`ct=1`)** → direct `AudioTrack` (`44.1 kHz / 16-bit / stereo`)
  - **ALAC (`ct=2`)** → native Apple `ALACDecoder` (Apache-2.0) → `AudioTrack`
  - **AAC-LC (`ct=4`) &amp; AAC-ELD (`ct=8`)** → `MediaCodec` (`audio/mp4a-latm`) → `AudioTrack`
  - AirPlay dB volume control (`-144 dB` mute to `0 dB`) and flush support
- **API 19-Safe mDNS Discovery:** Pure-Kotlin UDP multicast responder (`224.0.0.251:5353`) with `WifiManager.MulticastLock`, broadcasting exact wire TXT records from `UxPlay` for `_airplay._tcp` and `_raop._tcp` (avoids `NsdManager.setAttribute()`, which requires API 21+).
- **Smooth 60 fps &amp; High-Refresh Display Handling:**
  - Always advertises standard `1920×1080 @ 60 Hz` (`maxFPS = 60`) to AirPlay senders.
  - On API 23+ high-refresh displays (e.g., `120 Hz` / `144 Hz`), prefers the highest exact multiple of `60 Hz` (`120 Hz` over `144 Hz`) for judder-free pacing.
  - Uses `Surface.setFrameRate(60f, FIXED_SOURCE)` (API 30+), `KEY_LOW_LATENCY` (API 30+), relative PTS normalization (API 19 OMX safety), and `releaseOutputBuffer(index, renderTimeNs)` pacing (API 21+).
- **Lightweight Android TV UX:** Zero React Native, Jetpack Compose, or AndroidX runtime bloat (~4.2 MB universal APK). Includes custom logo &amp; TV banner, D-pad-navigable controls, Leanback launcher support, first-launch **How to Connect** guide popup, live `WxH • fps • Hz • kbps` overlay, and foreground service persistence.

---

## Download &amp; Install

Download the latest universal APK (`armeabi-v7a` API 19 + `arm64-v8a` API 21) from the **[Releases page](https://github.com/Neeraj16102004/MyAirReciever/releases/tag/v0.2.2)**:

- `MyAirReceiver-v0.2.2-universal.apk` (`4.2 MB`, v1/v2/v3 signed for sideloading on Android 4.4.2+)
- `SHA256SUMS.txt`

Install via ADB:
```bash
adb install -r MyAirReceiver-v0.2.2-universal.apk
```

Verify checksum (macOS/Linux):
```bash
shasum -a 256 -c SHA256SUMS.txt
```

> **Note:** Pre-release APKs are currently signed with the project's debug keystore for easy sideloading, so Android / Play Protect may display an unknown-app prompt.

---

## How to Use

On first launch, the app displays a D-pad-friendly **How to Connect** popup (reopen anytime via the **How to Connect** button).

1. **Same Network:** Connect your Android TV/device and your Mac, iPhone, or iPad to the same Wi-Fi or Ethernet subnet.
2. **Start Receiver:** Open **MyAirReceiver**, press **Start Receiver**, and wait until status shows **`ADVERTISING`**.
3. **Mac — Screen Mirroring:** Open **Control Center** (menu bar top-right) → **Screen Mirroring** → select **`MyAirReceiver TV`** (or your custom name via **Rename TV**).
4. **Mac — Audio Only:** Open **Control Center** → **Sound** → choose **`MyAirReceiver TV`** (or use the AirPlay icon in Music / video apps).
5. **iPhone / iPad:** Swipe down **Control Center** → **Screen Mirroring** → select **`MyAirReceiver TV`**.
6. **TV Remote:** Press **Back** to return from fullscreen video.

---

## Compatibility Status

| Target | Architecture / API | Status |
| --- | --- | --- |
| **Android Phone (Motorola Edge 50 Pro)** | `arm64-v8a` (Android 16) | Verified: Mac screen mirroring + audio working |
| **Android TV Emulator (`sdk_google_atv64_arm64`)** | `arm64-v8a` (Android 16) | Verified: UI, onboarding popup, logo, RTSP `/info` `1920×1080 @ 60 Hz` |
| **`HiDPTAndroid_Hi3751V320` TV (primary target)** | `armeabi-v7a` (Android 4.4.2 / API 19, ~512 MB RAM) | Binary-verified (`minSdk 19`, v1 JAR signing, NDK r25c); live hardware test pending |
| **x86 / x86_64 devices** | `x86` / `x86_64` | Not included in current universal APK |

> **Hardware note:** Actual sustained FPS on `HiDPTAndroid_Hi3751V320` depends on that TV board's OMX H.264 decoder and Wi-Fi throughput. macOS/iOS AirPlay senders also use variable frame rate (dropping below 60 fps on static screens).

---

## Project Layout

```text
android/app/src/main/java/com/myairreceiver/
  ├── MainActivity.kt                D-pad TV UI, header logo, onboarding dialog, fullscreen SurfaceView
  ├── receiver/
  │   ├── ReceiverState.kt           Status model, SharedPreferences, IPv4 & refresh-rate helpers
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

android/app/src/main/res/
  ├── drawable-xhdpi/tv_banner.png   Android TV Leanback banner (320×180)
  └── mipmap-*/ic_launcher*.png      Custom launcher icons (mdpi through xxxhdpi)

scripts/setup_native_deps.sh         Fetches pinned third-party deps & builds OpenSSL libcrypto.a
```

> The original React Native scaffold under `src/` is retained only for historical reference and is not wired into the Android build.

---

## Building from Source

### Prerequisites
- **Android Studio** (or Android SDK with `android-37.0`, `build-tools 37.0.0`, `cmake 4.4.5`)
- **Android NDK r25c (`25.2.9519653`)** — required because NDK r26+ dropped API 19 support
- **JDK:** Android Studio's bundled JBR or JDK 17+
- **Host tools:** `git`, `curl`, `tar`, `make`, `perl`

### Steps
```bash
# 1. Fetch pinned native sources (UxPlay, libplist, alac) and build OpenSSL 3.0.15 libcrypto.a
./scripts/setup_native_deps.sh

# 2. Set JAVA_HOME (macOS example using Android Studio's bundled JBR)
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"

# 3. Build debug APK (both armeabi-v7a API 19 and arm64-v8a API 21)
cd android
./gradlew :app:assembleDebug

# 4. Install on device/TV
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Troubleshooting

- **Android Emulator not visible on Mac:** Default QEMU user-mode NAT (`10.0.2.15`) blocks multicast mDNS (`224.0.0.251:5353`) and inbound LAN traffic. Test AirPlay discovery and streaming on a physical Android TV or phone on the same Wi-Fi/Ethernet subnet.
- **`Unable to locate a Java Runtime` when running `./gradlew`:** Set `JAVA_HOME` to Android Studio's bundled JBR (see step 2 above) or install JDK 17+.
- **Opening in Android Studio:** Open the **`android/`** subdirectory directly (**File → Open → `android/`**) rather than the repo root so Gradle syncs properly.
- **Target TV diagnostics (`HiDPTAndroid_Hi3751V320`):**
  ```bash
  adb shell "getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abi; free -m"
  adb shell dumpsys display | grep -E "mActiveMode|renderFrameRate"
  ```
- **Live streaming logs:**
  ```bash
  adb logcat -s UxPlayJNI UxPlay MdnsService VideoSurfaceController AudioPlayerController
  ```

---

## License &amp; Third-Party Notices

This project is licensed under the **[GNU General Public License v3.0 (GPL-3.0)](./LICENSE)** to align with `UxPlay`.

Third-party open-source libraries are fetched by [`scripts/setup_native_deps.sh`](./scripts/setup_native_deps.sh) (not vendored in git):

- **[UxPlay](https://github.com/FDH2/UxPlay)** — GPLv3 (AirPlay/RAOP protocol core)
- **[libplist](https://github.com/libimobiledevice/libplist)** — LGPLv2.1+
- **[ALAC](https://github.com/macosforge/alac)** — Apache-2.0
- **[OpenSSL 3.0](https://www.openssl.org/)** — Apache-2.0
