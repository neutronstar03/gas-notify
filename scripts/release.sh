#!/usr/bin/env bash
# Build and publish a Gas Notify release from Valerio's Cross-Codex container on Carlino.
#
#   scripts/release.sh --dry-run   build and verify both artifacts, publish nothing
#   scripts/release.sh             tag v<package.json version>, push, create the GitHub release
#
# Expects: clean checkout on main, commit subject "vX.Y: ...", the signing env and keystore in the
# private repo notes on Drive, and gh-anon (neutronstar03) on carlino-host. The repository path is
# the same inside the container and on the host.
set -euo pipefail

dry_run=false
[[ ${1:-} == --dry-run ]] && dry_run=true

repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)
cd "$repo"
notes=${GAS_NOTIFY_NOTES:-$HOME/Drive/software/notes/repos/neutronstar03/gas-notify}
version=$(bun -e 'console.log(require("./package.json").version)')
tag="v$version"
out="$repo/dist-release"
apk="$out/gas-notify-$tag.apk"
zip="$out/gas-notify-extension-$tag.zip"

fail() { echo "release: $*" >&2; exit 1; }

[[ -z $(git status --porcelain) ]] || fail "working tree is not clean"
[[ $(git branch --show-current) == main ]] || fail "not on main"
subject=$(git log -1 --format=%s)
[[ $subject == "$tag:"* ]] || fail "HEAD subject must start with '$tag:' (got: $subject)"
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
  [[ $(git rev-list -n1 "$tag") == $(git rev-parse HEAD) ]] || fail "tag $tag exists on another commit"
fi

echo "== $tag: extension"
bun install --frozen-lockfile
bun run verify
rm -rf "$out"
mkdir -p "$out"
ssh carlino-host "cd '$repo/dist-extension' && zip -qr '$zip' ."

echo "== $tag: android"
set -a
# shellcheck disable=SC1091
. "$notes/android-signing.env"
set +a
# Docker on the host cannot read the Drive mount: stage the keystore in a host temp dir.
remote_ks=/tmp/gas-notify-release-$$/release.jks
ssh carlino-host "mkdir -p \$(dirname $remote_ks) && cat > $remote_ks" <"$ANDROID_KEYSTORE_PATH"
trap 'ssh carlino-host "rm -rf $(dirname $remote_ks)"' EXIT
ANDROID_KEYSTORE_PATH=$remote_ks android/gradlew-docker.sh --quiet :core:test :app:assembleRelease
cp android/app/build/outputs/apk/release/app-release.apk "$apk"

ls -la "$out"
if $dry_run; then
  echo "== dry run: nothing tagged, pushed or published"
  exit 0
fi

echo "== $tag: publish"
git rev-parse -q --verify "refs/tags/$tag" >/dev/null || git tag -a "$tag" -m "$subject"
anon_git='git -c credential.helper= -c "credential.helper=!gh-anon auth git-credential"'
ssh carlino-host "cd '$repo' && $anon_git push origin main '$tag'"
ssh carlino-host "gh-anon release create '$tag' '$zip' '$apk' --repo neutronstar03/gas-notify --title '$subject' --generate-notes --verify-tag"
echo "== released https://github.com/neutronstar03/gas-notify/releases/tag/$tag"
