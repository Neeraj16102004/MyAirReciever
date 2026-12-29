# Agent Handoff Context — MyAirReceiver

> **Purpose:** Give an AI coding agent on macOS full context to bootstrap, build, and develop this project without needing the prior Windows chat.

## Project Goal

Build an original, clean-room **local-network media / AirPlay-style receiver app** in **React Native** (bare CLI workflow with TypeScript + custom Android Kotlin native modules, plus optional C/C++ via NDK/CMake later).

### Strict Scope & Clean-Room Constraints

- Build everything from scratch using **standard platform APIs** (`NsdManager`, `MediaCodec`, `AudioTrack`, `ForegroundService`, `SurfaceView`) and properly licensed **open-source libraries** only.
- Do **not** extract, copy, reverse-engineer, or bundle proprietary APKs, third-party `.so` binaries, or assets from other commercial apps.
- Note: The user previously inspected the *framework fingerprint* of an existing Android receiver app on Windows and chose to build their own project in React Native on macOS. That prior APK is **not** part of this repository and must not be referenced for code or binaries.

## Why Bare React Native (Not Expo Go)

The app requires capabilities unavailable in Expo Go:
- Local-network mDNS / Bonjour service advertisement (`NsdManager` on Android)
- Background `ForegroundService` for active streaming sessions
- Raw TCP/UDP sockets and/or custom protocol handling
- Hardware-accelerated H.264/AAC decoding (`MediaCodec` / `AudioTrack`) rendered to a `SurfaceView`

(Expo Prebuild with custom config plugins is an alternative, but the repo is structured for standard React Native CLI.)

## Architecture Overview

```text
React Native (TypeScript — src/)
  ├── App.tsx                  Simple screen switcher (Home / Player / Settings)
  ├── screens/                 HomeScreen, PlayerScreen, SettingsScreen
  ├── components/              StatusCard, NativeVideoView
  ├── hooks/useReceiverState.ts
  └── services/receiverBridge.ts   ── NativeModules.ReceiverModule + NativeEventEmitter ──┐
                                                                                          ▼
Android Native Layer (Kotlin — android/app/src/main/java/com/myairreceiver/)
  ├── receiver/ReceiverPackage.kt       Registers module + view manager
  ├── receiver/ReceiverModule.kt        @ReactMethod APIs + event emission to JS
  ├── receiver/MdnsService.kt           NsdManager advertisement stub
  ├── receiver/ReceiverService.kt       ForegroundService lifecycle stub
  └── player/VideoSurfaceViewManager.kt SimpleViewManager<SurfaceView> stub
                                                                                          │
Optional Native C/C++ (NDK — android/app/src/main/cpp/)                                   ▼
  └── CMakeLists.txt                    Placeholder for optional JNI/FFmpeg decoder
```

### Bridge Contract (Keep JS & Kotlin in Sync)

**Methods on `ReceiverModule`:**
- `startReceiver(config: ReadableMap, promise: Promise)` → starts foreground service + mDNS advertisement
- `stopReceiver(promise: Promise)` → stops mDNS + service
- `getStatus(promise: Promise)` → returns `{ state, deviceName, clientName?, clientIp?, error? }`
- `updateConfig(config: ReadableMap, promise: Promise)` → updates receiver configuration

**Events emitted via `RCTDeviceEventEmitter`:**
- `receiverStateChanged` → `{ state, deviceName, clientName?, clientIp?, error? }`
- `streamStats` → `{ resolution?, fps?, audioActive? }`

`src/services/receiverBridge.ts` falls back to a harmless in-memory mock when `NativeModules.ReceiverModule` is not yet linked, so the UI can be previewed immediately after bootstrapping RN.

## Current Repo Status

This repo was initialized on Windows as a **lightweight scaffold**. It intentionally omits `node_modules/`, Gradle wrapper binaries, `package-lock.json`, and `ios/` so they are generated cleanly on macOS.

### Included & Ready
- `src/types/receiver.ts` — shared TypeScript types
- `src/services/receiverBridge.ts` — typed RN bridge wrapper + fallback mock
- `src/hooks/useReceiverState.ts` — React state & event subscription hook
- `src/components/StatusCard.tsx` — status display component
- `src/components/NativeVideoView.tsx` — `requireNativeComponent('VideoSurfaceView')` wrapper with fallback placeholder
- `src/screens/HomeScreen.tsx` — device name, start/stop controls, status card
- `src/screens/PlayerScreen.tsx` — fullscreen video view host
- `src/screens/SettingsScreen.tsx` — local preferences UI
- `src/App.tsx` — minimal screen switcher (no navigation library required initially)

### Included as Stubs (`TODO`)
- `android/app/src/main/java/com/myairreceiver/receiver/ReceiverModule.kt`
- `android/app/src/main/java/com/myairreceiver/receiver/ReceiverPackage.kt`
- `android/app/src/main/java/com/myairreceiver/receiver/MdnsService.kt`
- `android/app/src/main/java/com/myairreceiver/receiver/ReceiverService.kt`
- `android/app/src/main/java/com/myairreceiver/player/VideoSurfaceViewManager.kt`
- `android/app/src/main/cpp/CMakeLists.txt`

### Not Yet Present (Generate on macOS)
- `package.json`, `tsconfig.json`, `babel.config.js`, `metro.config.js`, `index.js`
- `android/build.gradle`, `android/settings.gradle`, `android/gradlew*`, `android/app/build.gradle`, `android/app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `MainApplication.kt`
- `ios/` (optional if targeting iOS later)

## Recommended Next Steps for the Mac Agent

1. **Check environment on macOS:**
   - `node -v` (LTS 20+ recommended), `watchman --version`, `java -version` (JDK 17 for RN Android builds), Android SDK/Studio, optionally Xcode/CocoaPods.
2. **Bootstrap React Native CLI files without clobbering existing code:**
   - Run `npx @react-native-community/cli@latest init MyAirReceiverBootstrap --directory ../MyAirReceiverBootstrap`.
   - Copy generated config/platform files (`index.js`, `package.json`, `tsconfig.json`, `babel.config.js`, `metro.config.js`, `android/` root files, `android/app/build.gradle`, `AndroidManifest.xml`, `MainActivity.kt`, `MainApplication.kt`, and `ios/` if desired) into this repo.
   - Update `index.js` to import `App` from `./src/App`.
   - Confirm package name matches `com.myairreceiver` (or update Kotlin `package` declarations to match).
   - Remove the temporary `../MyAirReceiverBootstrap` folder after verifying.
3. **Wire the Android native module:**
   - Register `ReceiverPackage()` in `MainApplication.kt` inside `getPackages()`.
   - Add required permissions to `AndroidManifest.xml`:
     - `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`
     - `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` (API 34+)
     - `POST_NOTIFICATIONS` (API 33+, request at runtime for the foreground notification)
   - Register `<service android:name=".receiver.ReceiverService" android:exported="false" android:foregroundServiceType="mediaPlayback" />` inside `<application>`.
4. **Verify baseline build & run:**
   - `npm install && npx react-native run-android`
   - Confirm `HomeScreen` toggles receiver state via the real `ReceiverModule`.
5. **Implement milestones incrementally:**
   - **M1:** Real `NsdManager` service advertisement + `WifiManager.MulticastLock` inside `MdnsService.kt`.
   - **M2:** Proper foreground notification channel + lifecycle inside `ReceiverService.kt`.
   - **M3:** Local-network control/discovery test server (verify another LAN device sees the advertised service).
   - **M4:** Wire `SurfaceView` lifecycle callbacks to `MediaCodec` + `AudioTrack` (or add an open-source C/C++ decoder under `android/app/src/main/cpp/`).
   - **M5:** Persist settings (e.g., `@react-native-async-storage/async-storage`) and add React Navigation if needed.

## Open Questions to Clarify with the User

- Target platforms: **Android-only** first, or **Android + iOS**?
- Which exact streaming protocol(s) should be implemented first (e.g., AirPlay audio/RAOP, screen mirroring, DLNA/UPnP, or a custom local test stream)?
- Preferred decoder stack: Android **`MediaCodec` / `AudioTrack`** vs bundling **FFmpeg** via NDK?
- Target devices: Android phones/tablets, **Android TV**, or both?
