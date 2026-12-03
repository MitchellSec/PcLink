---
name: pclink-android
description: Conventions for the PC Link Android app (Kotlin, Compose, Material 3, Hilt, Retrofit, Room, DataStore, Keystore, WorkManager). Use when writing or reviewing code in android/.
---
# Android conventions
Modules: `app` (navigation, DI entry), `core:designsystem`, `core:model`, `core:network`, `core:data`, `core:security`, `features:*`.
- State: `data class XUiState` exposed as `StateFlow` from `@HiltViewModel`; events via functions; one-off effects via `Channel`.
- Networking: Retrofit + kotlinx.serialization; OkHttp Authenticator refreshes the token once (mutex) and logs out on TOKEN_REUSED.
- Security: refresh token encrypted with Keystore AES/GCM key (`setUserAuthenticationRequired(false)`), `android:allowBackup="false"`, network security config forbids cleartext except emulator debug.
- Lifecycle: collect flows with `collectAsStateWithLifecycle`; WebSocket reconnect with exponential backoff (1 s → 30 s, jitter) and network callback.
- Accessibility: contentDescription on icons, 48 dp targets, `semantics` for charts (text summary).
- Strings only in resources (en + pt-rBR). Theme follows system by default (light/dark/system setting).
## Validation
`./gradlew lint testDebugUnitTest assembleDebug` green; Compose UI tests for login, pairing, dashboard.
