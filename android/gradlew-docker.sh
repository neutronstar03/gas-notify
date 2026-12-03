#!/usr/bin/env bash
set -euo pipefail

android_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
repo_dir=$(cd -- "$android_dir/.." && pwd -P)

# Send a Bash program over stdin: %q preserves arbitrary Gradle arguments and
# keeps optional signing credentials out of the SSH command line.
{
  printf 'set -euo pipefail\n'
  printf 'android_dir=%q\nrepo_dir=%q\n' "$android_dir" "$repo_dir"
  for name in ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
    if [[ -v $name ]]; then
      printf 'export %s=%q\n' "$name" "${!name}"
    fi
  done
  printf 'set --'
  if (( $# )); then
    printf ' %q' "$@"
  fi
  printf '\n'
  cat <<'REMOTE'
mounts=(--volume "$repo_dir:$repo_dir")
if [[ ${ANDROID_KEYSTORE_PATH:-} = /* && -f ${ANDROID_KEYSTORE_PATH:-} ]]; then
  mounts+=(--volume "$ANDROID_KEYSTORE_PATH:$ANDROID_KEYSTORE_PATH:ro")
fi
# Gradle cannot reliably signal cache-lock owners in another PID namespace.
# Serialize containers that share this cache and the same checkout.
exec 9>/tmp/gas-notify-gradle-cache.lock
flock 9
docker run --rm \
  --user 1000:1000 \
  --env HOME=/home/gradle \
  --env GRADLE_USER_HOME=/home/gradle/.gradle \
  --env ANDROID_KEYSTORE_PATH \
  --env ANDROID_KEYSTORE_PASSWORD \
  --env ANDROID_KEY_ALIAS \
  --env ANDROID_KEY_PASSWORD \
  "${mounts[@]}" \
  --volume gas-notify-gradle-cache:/home/gradle/.gradle \
  --workdir "$android_dir" \
  gas-notify-android:latest ./gradlew "$@"
REMOTE
} | ssh -T carlino-host 'bash -s'
