## Android App Plan

### Goal

Bring the Gas Notify widget to Android as a persistent notification that shows the same information as the Chrome widget: connection status, the copyable **Forecast**, the provisional/stale states, recent blocks with base fee and age, and the latest provider. The app is private and sideloaded from GitHub Releases. Play Store publishing is out of scope.

### Architecture decision: native Kotlin

| Option | Verdict |
| --- | --- |
| Native Kotlin: foreground service + OkHttp WebSocket + notification | **Chosen.** Small APK, full control of the notification, no JS runtime to keep alive. |
| Capacitor/WebView running the existing TS | Rejected. A WebView cannot run reliably inside a foreground service; timers are throttled in the background and the notification still needs native code. |
| Embedded JS engine (QuickJS) running `monitor.ts` | Rejected. Reuses about 450 lines at the cost of a bridge, BigInt shims and a WebSocket polyfill. The port is smaller than the glue. |
| Carlino computes, phone receives pushes | Rejected for v1. Pushing an update every 12s is the wrong tool and adds a server dependency. |

The portable logic is small: `feeEstimator.ts` (70 lines), `format.ts` (23), `rpc.ts` (59), `monitor.ts` (318), `wsRpcClient.ts` (148). Behavioural parity is enforced by shared test vectors (see Phase 1) instead of shared code.

### Notification design

One notification, fixed id, channel `IMPORTANCE_LOW` (silent, status bar icon, no heads-up), `setOngoing(true)`, `setOnlyAlertOnce(true)`.

| Widget element | Notification element |
| --- | --- |
| Forecast value + copy | One compact row: `0.452 gwei`, latest block age `08s` (no label), **Copia** button (rounded up, same as widget) |
| Status dot (Live/HTTP/down) | Dot colour: accent = WS, amber = HTTP, grey = down/stale |
| Stale (>45s) | Value becomes `—`, copy disabled, age keeps counting |
| Recent block rows, footer | Omitted from the notification; shown only in the app screen |
| Toolbar badge | Status bar: chip `⛽ 0.452` (Live Updates) or white-on-transparent small icon `0.45` |
| Accent color settings | Same five accents in app settings |

Decided after the 2026-12-03 preview: the notification is a single compact row. Two candidates remain: a custom compact layout that mirrors the widget look (no Live Updates chip, small icon only) or the system template with the chip. The block age is written by the app once per second while the screen is on, because the notification chronometer is unreliable on HyperOS.

Target device: Xiaomi 15T Pro on HyperOS 3, which supports Android 16 Live Updates for third-party apps; Xiaomi Super Island is whitelist-only. Usage is session-based: start before operating, read from the shade, Stop closes notification and service. No start on boot.

Android 16 QPR2+ Live Updates: the notification uses only `BigTextStyle` and no custom RemoteViews, so it stays eligible. Request it with `setRequestPromotedOngoing(true)` and `setShortCriticalText("0.452")` (7 chars max) to get the status bar chip. Promotion is best effort, because Google's guidelines discourage "ambient information" and OEMs may apply extra rules. The dynamic small icon is the fallback that works everywhere.

Stale handling mirrors the widget: a coroutine ticker re-renders at the 45s threshold even when no block arrives, switching to `Data stale · reconnecting` and removing the copy action.

Copy: the action fires a `BroadcastReceiver` that calls `ClipboardManager.setPrimaryClip`. Android 13+ shows its own "copied" confirmation. If a device blocks background clipboard writes, fall back to a translucent no-UI Activity that copies and finishes.

Tapping the notification opens the app screen: a Compose version of the widget with up to 50 rows, plus settings.

Dismissal: since Android 13 the user can swipe a foreground service notification away on an unlocked device. A delete intent records the dismissal; the next block re-posts it unless the user stopped the service from the notification's **Stop** action.

### Runtime and battery

- Foreground service type `specialUse` with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. `dataSync` is capped at 6h/24h on Android 15+ and cannot start from boot.
- Permissions: `POST_NOTIFICATIONS` (runtime, asked on first launch), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `INTERNET`, `ACCESS_NETWORK_STATE`.
- Start on boot (optional setting). `specialUse` is allowed from `BOOT_COMPLETED`.
- **Pause while screen off** (default on): stop WS/HTTP on `SCREEN_OFF`; on `SCREEN_ON`/`USER_PRESENT` run the parallel HTTP bootstrap (first block in about 0.4–0.9s) and reconnect WS. The notification shows the last data marked stale meanwhile. This saves battery and makes Doze irrelevant, because Doze cuts network for foreground services too.
- With the pause disabled, the app needs the battery optimization exemption (Settings → Battery → **Unrestricted**). The settings screen shows its state and deep-links to it, plus Samsung/Xiaomi hints.
- `ConnectivityManager.NetworkCallback`: on Wi-Fi ↔ mobile switches, drop the socket and reconnect immediately instead of waiting for the 20s no-head timeout.
- Update rate is about one notify per 12s block, far below Android's 5/s per app limit.

### Code layout

```
config/rpc.json            # providers + timeouts, shared by TS (Vite JSON import) and Android (Gradle → assets)
fixtures/                  # shared parity vectors: feeHistory → estimate, block → provisional, wei → formatted, timestamp rejects
android/
  settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml
  app/src/main/kotlin/dev/ns03/gasnotify/
    core/        FeeEstimator.kt Format.kt Rpc.kt Models.kt GasMonitor.kt   # pure JVM, no Android imports
    service/     GasMonitorService.kt NotificationRenderer.kt CopyReceiver.kt BootReceiver.kt
    ui/          MainActivity.kt WidgetScreen.kt SettingsScreen.kt
  app/src/test/kotlin/...  # JUnit reading ../../fixtures
```

`GasMonitor` becomes a coroutine-based class exposing `StateFlow<GasState>` (observations, estimate, status, mode). Both the notification renderer and the Compose UI collect that flow. Semantics to port 1:1: WS-first with provider rotation and exponential backoff (2s → 30s), parallel HTTP bootstrap, 12s HTTP polling with rotation, 20s no-head timeout, monotonic block gate, provisional estimate from block then `eth_feeHistory` refinement, 45s stale rule, and the v2.2 rule rejecting blocks more than 15s ahead of the local clock.

Libraries: OkHttp 5 (WebSocket with `pingInterval`), kotlinx.serialization with hex quantities kept as strings and converted with `BigInteger`, kotlinx.coroutines, Jetpack Compose, DataStore for settings.

Toolchain (verified 2026-12): AGP 9.5 + Gradle 9.6 + JDK 17, Kotlin 2.4.x (2.5.0 shipped 2026-12-02, adopt after checking the AGP matrix), compileSdk/targetSdk 37, minSdk 29.

### Versioning and release

- `package.json` stays the single source of truth. Gradle reads it: `versionName = "2.3"`, `versionCode = major * 10000 + minor * 100 + patch`.
- One tag (`v2.3`) releases both: GitHub Actions builds the signed APK and attaches `gas-notify-v2.3.apk` to the GitHub Release. The Chrome extension zip can be attached too.
- Release keystore generated once, stored in Vaultwarden and in the repo notes on Drive, injected as GitHub secrets. It must never change, otherwise updates fail with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
- Updates on the phone through **Obtainium** watching `neutronstar03/gas-notify` releases.
- Local builds: a Docker image on Carlino with cmdline-tools/sdkmanager (about 2 GB, no Android Studio); install with `adb` over wireless debugging.

### Phases

1. **Shared contract.** Extract `config/rpc.json`; generate `fixtures/` from the existing bun tests (fee history, provisional block, formatting, timestamp rejection). Done when `bun run verify` passes, reading the shared files.
2. **Kotlin core.** Port estimator, format, RPC parsing, `GasMonitor`. Done when JUnit passes on all fixtures and a JVM smoke test receives live blocks from PublicNode.
3. **Service + notification.** Foreground service, renderer, copy action, stale ticker, dynamic icon, Live Update request, screen on/off pause, network callback, boot receiver. Done when a debug APK on the phone shows live data and the copied value matches the Chrome widget for the same block.
4. **App screen.** Compose widget mirror (50 rows), settings (accent, pause when screen off, start on boot), setup checklist (notification permission, battery exemption, promoted notifications toggle).
5. **Build and distribution.** Gradle reads `package.json`, GitHub Actions release workflow, keystore secrets, README/AGENTS release steps, Obtainium setup.
6. **Field test.** 24h on the real phone: battery drain with pause on and off, Wi-Fi ↔ mobile switches, lock screen, reboot, Doze (`adb shell dumpsys deviceidle force-idle`).

Phases 1 and the Gradle skeleton of phase 5 can run in parallel; phases 2–4 are sequential on the critical path.

### Open decisions

- Target phone and Android version (Pixel vs Samsung/Xiaomi changes the battery guidance and the Live Update chip availability).
- Default for "pause while screen off" (planned: on).
- Whether the status bar shows the latest base fee or the Forecast (planned: base fee in the icon, Forecast in the title and chip).
