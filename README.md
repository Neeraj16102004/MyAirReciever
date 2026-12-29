# MyAirReceiver

Clean-room **React Native (TypeScript + Android Kotlin native modules)** starter repository for building a local-network media/screen receiver app.

> **Status:** Architecture blueprint & starter code scaffold. It does **not** yet include `node_modules/`, Gradle wrapper files, or `ios/` — bootstrap those on macOS using the steps below.

## Structure

- `src/` — TypeScript UI, state hook, typed native bridge wrapper, and `NativeVideoView` wrapper.
- `android/app/src/main/java/com/myairreceiver/` — Kotlin stubs for the React Native bridge (`ReceiverModule`, `ReceiverPackage`), mDNS discovery (`MdnsService`), foreground service (`ReceiverService`), and video view (`VideoSurfaceViewManager`).
- `android/app/src/main/cpp/` — Optional CMake stub if you later add native C/C++ (NDK/JNI) decoding or protocol parsing.
- `CONTEXT.md` — Full handoff context for AI coding agents on macOS.
- `AGENTS.md` — Quick repository rules for coding agents.

## macOS Quickstart

```bash
# 1. Prerequisites (adjust if already installed)
brew install node watchman
brew install --cask temurin@17
# Install Android Studio (Android SDK, Platform-Tools, and optionally NDK/CMake)

# 2. Bootstrap a fresh React Native CLI project into a temp folder
npx @react-native-community/cli@latest init MyAirReceiverBootstrap --directory ../MyAirReceiverBootstrap

# 3. Copy the generated tooling/platform files (package.json, android/gradlew*,
#    android/build.gradle, android/settings.gradle, android/app/build.gradle,
#    MainActivity.kt, MainApplication.kt, ios/, tsconfig.json, etc.) into this repo
#    WITHOUT overwriting src/ or android/app/src/main/java/com/myairreceiver/{receiver,player}/.

# 4. Install dependencies & run
npm install
npx react-native run-android
```

See [CONTEXT.md](./CONTEXT.md) for wiring `ReceiverPackage`, updating `AndroidManifest.xml`, and recommended implementation milestones.
