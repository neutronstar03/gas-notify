# Gas Notify

Compact Chrome extension widget for live Ethereum `baseFeePerGas` monitoring.

## Demo

<video src="https://github.com/user-attachments/assets/e315978f-cb2b-4a85-aca1-de99add64db8" autoplay loop muted playsinline controls width="240">
  Your browser does not support embedded video. You can download the demo here:
  <a href="https://github.com/user-attachments/assets/e315978f-cb2b-4a85-aca1-de99add64db8">Gas Notify demo video</a>
</video>

## What it does

- click the extension action icon to open a small standalone gas widget window
- click again to focus the existing widget instead of opening duplicates
- widget is not injected into the current page DOM
- WebSocket-first monitoring with HTTP fallback
- recent block fee history with live age updates

## Local development

```bash
bun install --frozen-lockfile
bun run verify
bun run validate:rpcs
```

Optional watch mode:

```bash
bun run extension:watch
```

## Load in Chrome

1. open `chrome://extensions`
2. enable **Developer mode**
3. click **Load unpacked**
4. select the `dist-extension/` folder from this repo

After source changes:

1. run `bun run verify`
2. click **Reload** for the extension in `chrome://extensions`

To update an existing checkout on either computer:

```bash
git pull --ff-only
bun install --frozen-lockfile
bun run verify
```

## Android app

`android/` contains a native Kotlin app that shows the Forecast and the latest block age in an ongoing notification, with a Copy button and an Android 16 Live Updates status bar chip. Providers come from the shared `config/rpc.json`; `fixtures/parity.json` keeps the TypeScript and Kotlin estimators identical (`bun test` and `:core:test` both read it).

Builds run in the `gas-notify-android` Docker image (Dockerfile in `android/docker/`); `android/gradlew-docker.sh` runs Gradle in it on Carlino:

```bash
ssh carlino-host 'docker build -t gas-notify-android:latest ~/projects/neutronstar03/gas-notify/android/docker'
android/gradlew-docker.sh :core:test :app:assembleDebug
# signed release: export the ANDROID_KEYSTORE_* / ANDROID_KEY_* variables first
android/gradlew-docker.sh :app:assembleRelease
```

The app version comes from `package.json` (`2.2` → versionName `2.2`, versionCode `20200`). The release key must never change, or installed apps cannot be updated.

## Notes

- no Chrome Web Store publishing is required for local use
- Chrome will show unpacked/developer warnings; that is expected
- source lives in `src/`
- Vite outputs the loadable extension bundle to `dist-extension/`

## Timestamp errors

If the widget reports **Block ahead of local clock; check system time**, compare the computer clock with the current time and synchronize it (Windows: Settings → Time & language → Date & time → Sync now). Blocks more than 15 seconds ahead of the local clock are rejected for both WebSocket and HTTP; switching providers cannot correct a slow computer clock. The widget retries automatically after the clock is corrected. Hover the connection status to read the full message. If the clock is correct, the provider may be returning an anomalous block; invalid WebSocket heads do not count as healthy traffic and the connection rotates to another provider.

## Validate RPCs

```bash
bun run validate:rpcs
bun run validate:rpcs --skip-defillama
```

Optional custom candidate list:

```bash
GAS_NOTIFY_RPC_LIST="wss://ethereum-rpc.publicnode.com,https://ethereum-rpc.publicnode.com" bun run validate:rpcs
```

The validator prints JSON grouped into `ws_confirmed`, `http_confirmed`, and `rejected`.

## Versioning

- `package.json` is the single source of truth for the app version
- the build normalizes a Major.Minor version such as `1.2` to `1.2.0` in the generated extension manifest
- unpacked development reloads keep the same version; bump `package.json` only for a meaningful release

## v2.0: one fee suggestion for Rabby

The widget shows one **Forecast** gwei value with a copy icon. Click anywhere in the field to copy the number, then paste it into Rabby's **Custom Gas Price** and **Max Priority Fee** fields. With both fields equal, the effective price per gas equals the quoted value when the transaction is included. The suggestion estimates ordinary Ethereum mainnet transaction fees, not blob fees, gas limits, transaction success, or guaranteed inclusion.

The suggestion is a cost-oriented market reference, not a bid to compete with high-paying transactions for next-block inclusion. It does not use priority-fee percentiles.

For up to five recent base fees, compute an exponential moving average `E` with weight 0.5 for each new block. Let `C` be the latest actual base fee and `B` the protocol-calculated next-block base fee:

```text
E = first recent base fee
For each newer base fee: E = ceil((E + newer) / 2)
Suggested = max(min(ceil(E × 1.10), ceil(C × 1.10)), B + 1 wei)
```

The current-base cap prevents old spikes from holding the suggestion high after the market falls. The next-base floor covers a known protocol increase, without stacking another 10% on it. Full blocks can raise the next base by 12.5%, so that floor can exceed the usual +10% cap. A tiny one-wei margin is not a guarantee of priority or inclusion; waiting longer is an intentional tradeoff.

All calculations use integer wei. Values use at most three decimal places in gwei. The copied suggestion rounds upward (adding less than 0.001 gwei); positive base fees below 0.001 gwei display as `<0.001`.

Base-fee history is fetched immediately; one to four returned blocks work too. While it is loading or unavailable, a single current block supplies the same bounded reference and marks it **Provisional**. After 45 seconds without a newer block timestamp, copying is disabled until fresh data arrives.

Rows show actual observed base fees and adapt to the available window height. Up to 50 received blocks are retained in memory, so shrinking the window does not discard them. The header and window title read **Gas Notify**. A brief checkmark confirms copying; ordinary copy instructions are omitted. The ambiguous header percentage has been removed. Row ages are block ages (seconds through `99s`, then compact minutes/hours); the footer shows time since receiving the latest displayed block. History starts filling as blocks are observed, independently of the immediately fetched estimator history.

Color and size settings survive reloads, the toolbar badge follows the accent, and window position is remembered and clamped to current display work areas. The window can be freely resized; the Normal/Large menu applies a preset only when explicitly selected. Click the extension action to open/focus, double-click to close. Display information keeps the window on-screen; clipboard-write permission supports the copy button.

## RPC sources and release validation

RPC candidates come from Chainlist's documented JSON feed, <https://chainlist.org/rpcs.json>, maintained in <https://github.com/DefiLlama/chainlist>. The validator filters Ethereum mainnet (`chainId: 1`), skips obvious key placeholders, and keeps configured defaults if discovery fails. The legacy `--skip-defillama` flag is retained as an alias for skipping discovery. No JavaScript source scraping is required.

A listing alone is not enough: this app needs the correct chain ID, fresh blocks with base fees, and `eth_feeHistory` with usable rewards and the next base fee. WebSocket candidates must actually deliver a matching `newHeads` notification. The validator reports these capabilities, rejection reasons, and latency; it does not automatically change the extension's providers.

For a bounded validation run:

```powershell
bun run validate:rpcs --skip-defillama --limit 12
bun run validate:rpcs --no-discovery --no-defaults --url https://ethereum-rpc.publicnode.com,https://eth.drpc.org,wss://ethereum-rpc.publicnode.com,wss://eth.drpc.org --timeout-ms 8000
```

Before release, select a small set from confirmed candidates, edit `src/widget/config.ts`, and update the HTTP origins in `src/manifest.json`. Test endpoints from the workstation where the widget runs; latency and access vary by network.

The v2.0 validation on 2026-10-14 from this workstation selected PublicNode and dRPC for WebSocket, and PublicNode, dRPC and Blast for HTTP/fee history. Both WebSocket endpoints delivered actual heads. HTTP chain/block/history sequences took approximately 623ms, 383ms and 899ms respectively in that sample. `0xrpc.io` HTTP also passed but its WebSocket failed; `eth.llamarpc.com` returned HTTP 525. These are dated observations, not uptime guarantees.
