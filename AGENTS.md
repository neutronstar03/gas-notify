# Agent Instructions for Gas Notify Extension

## Build Tool

**Use BUN, not npm.**

All commands should use `bun` instead of `npm`:

```bash
# Correct
bun run extension:build
bun run extension:watch
bun run check
bun run lint
bun run lint:fix

# Incorrect - do not use
npm run extension:build
```

## Versioning System

`package.json` is the single source of truth for the extension version.

- A Major.Minor value such as `"version": "1.2"` is normalized to `1.2.0` in the generated manifest.
- Chrome unpacked-extension reloads do not require a unique version for every local build.
- Do not generate a build component from seconds since midnight: Chrome version components cannot exceed 65535, and the value would reset backwards every day.
- Bump the package version only for meaningful releases.

## Release Workflow

Releases are built locally and published to GitHub as `neutronstar03`. One tag ships both artifacts: the Chrome extension zip and the signed Android APK.

1. Bump `package.json` `version` (Major.Minor, e.g. `3.1`). Android derives versionName `3.1` and versionCode `30100`; it must increase on every release.
2. Run `bun run lint:fix` and `bun run verify`.
3. Commit on `main` with a subject starting with the version, e.g. `v3.1: <description>`.
4. Run `scripts/release.sh --dry-run`, then `scripts/release.sh`. It tags `v3.1`, pushes `main` and the tag through `gh-anon` on carlino-host, and creates the GitHub release with `gas-notify-extension-v3.1.zip` and `gas-notify-v3.1.apk`.

The Android signing key and its passwords live in the private repo notes on Drive (`software/notes/repos/neutronstar03/gas-notify/`). Never rotate the key: installed apps, including Obtainium updates, only accept APKs signed with it.

## Project Structure

```
src/
  manifest.json          # Extension manifest (permissions, icons, etc.)
  background.ts          # Service worker (window management, LED badge, themes)
  widget.html            # Widget UI HTML
  widget.ts              # Widget entry point
  widget.css             # Theme system with CSS variables
  widget/
    main.ts              # Widget initialization and theme handling
    view.ts              # UI rendering
    monitor.ts           # WebSocket/HTTP monitoring
    wsRpcClient.ts       # WebSocket RPC client
    rpc.ts               # HTTP RPC client
  icons/                 # Extension icons

dist-extension/          # Build output (load this in Chrome)
```

## Code Quality

Before committing, run:

```bash
bun run lint:fix
bun run verify
```

`bun run verify` runs non-mutating lint, type checking, tests, and the extension build. On a fresh or updated checkout, install the exact locked dependencies first with `bun install --frozen-lockfile`.
