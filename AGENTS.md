# Agent Instructions

Read [CONTEXT.md](./CONTEXT.md) before making changes.

## Key Rules
- **Clean-room only:** Implement using standard Android/iOS APIs and properly licensed open-source libraries. Never import proprietary APK code or binaries.
- **Keep the bridge contract aligned:** Changes to `ReceiverModule.kt` methods/events must be mirrored in `src/services/receiverBridge.ts` and `src/types/receiver.ts`.
- **Keep UI decoupled:** Keep `src/` components functional with the fallback mock when native modules are unlinked.
- **Minimal dependencies:** Do not add heavy libraries until a milestone requires them.
- **Package name:** Default Android package is `com.myairreceiver` (verify against `MainApplication.kt` and `build.gradle` when bootstrapping).
