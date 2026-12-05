# Gas Notify

Live Ethereum gas for people who sign transactions by hand: one **Forecast** fee you can copy into Rabby's custom gas fields, plus the latest base fee and block age.

It comes in two forms:

- **Chrome extension**: a small standalone widget window, opened from the toolbar icon.
- **Android app**: an ongoing notification with the Forecast in the status bar, the block age, and a Copy button. Use it during a session, then stop it.

Both read public Ethereum RPCs (WebSocket first, HTTP fallback) and compute the same Forecast, checked against shared test vectors.

<video src="https://github.com/user-attachments/assets/e315978f-cb2b-4a85-aca1-de99add64db8" autoplay loop muted playsinline controls width="240">
  <a href="https://github.com/user-attachments/assets/e315978f-cb2b-4a85-aca1-de99add64db8">Gas Notify demo video</a>
</video>

## Install

Downloads are on the [Releases](https://github.com/neutronstar03/gas-notify/releases) page.

**Chrome**: download `gas-notify-extension-vX.Y.zip` and unzip it. Open `chrome://extensions`, enable **Developer mode**, click **Load unpacked** and pick the unzipped folder. Chrome warns about developer extensions; that is expected.

**Android** (Android 10+): download `gas-notify-vX.Y.apk` and install it, or get updates automatically with [Obtainium](https://github.com/ImranR98/Obtainium): with Obtainium installed, open [this link on the phone](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/neutronstar03/gas-notify) and confirm. On first launch, allow notifications. On Xiaomi/HyperOS also enable **Autostart** for the app.

## How the Forecast works

The Forecast is a cost-oriented reference: an exponential moving average of the last five base fees plus 10%, capped at 10% above the current base fee, and never below the protocol's next base fee. Put the same value in Rabby's **Custom Gas Price** and **Max Priority Fee**. It is not a bid for next-block inclusion. Details: [docs/details.md](docs/details.md).

## Development

```bash
bun install --frozen-lockfile
bun run verify              # lint, types, tests, extension build into dist-extension/
bun run extension:watch     # rebuild on change, then Reload in chrome://extensions
```

The Android app lives in `android/` (Kotlin, Jetpack Compose). It builds in a Docker image, so no Android Studio is needed:

```bash
docker build -t gas-notify-android:latest android/docker
android/gradlew-docker.sh :core:test :app:assembleDebug
```

Shared pieces: `config/rpc.json` (providers) and `fixtures/parity.json` (Forecast test vectors read by both `bun test` and `:core:test`). `package.json` holds the version for both apps.

## License

MIT
