#!/usr/bin/env bash
# Builds the release APK and copies it to dist/.
# Signing (same convention as Magic_Browser): MV2R_KEYSTORE.env holds KEY=VALUE lines,
# see MV2R_KEYSTORE.env.example. In CI its whole content comes from the
# MV2R_KEYSTORE_ENV secret. Without either, the APK is built unsigned.
set -euo pipefail

cd "$(dirname "$0")"

# Only remove the .env file if this script created it, never a local one.
created_env=""
ks=""
trap 'rm -f $created_env $ks' EXIT

if [ -n "${MV2R_KEYSTORE_ENV:-}" ]; then
  [ -f MV2R_KEYSTORE.env ] || created_env=MV2R_KEYSTORE.env
  (umask 077; printf '%s\n' "$MV2R_KEYSTORE_ENV" > MV2R_KEYSTORE.env)
fi

if [ -f MV2R_KEYSTORE.env ]; then
  # Parse instead of `source`, so special characters in passwords are safe.
  get() { sed -n "s/^$1=//p" MV2R_KEYSTORE.env | head -n1 | tr -d '\r' | sed -e 's/^"//' -e 's/"$//'; }
  for v in MV_KEYSTORE_BASE64 MV_KEYSTORE_PASSWORD MV_KEY_ALIAS MV_KEY_PASSWORD; do
    [ -n "$(get "$v")" ] || { echo "MV2R_KEYSTORE.env is missing a value for $v" >&2; exit 1; }
  done
  ks="$(mktemp)"
  get MV_KEYSTORE_BASE64 | tr -d ' \n' | base64 -d > "$ks"
  export MV_KEYSTORE_FILE="$ks"
  export MV_KEYSTORE_PASSWORD="$(get MV_KEYSTORE_PASSWORD)"
  export MV_KEY_ALIAS="$(get MV_KEY_ALIAS)"
  export MV_KEY_PASSWORD="$(get MV_KEY_PASSWORD)"
else
  echo "No keystore: building unsigned APK."
fi

chmod +x ./gradlew
rm -rf dist app/build/outputs/apk/release
./gradlew --no-daemon assembleRelease

mkdir -p dist
find app/build/outputs/apk/release -name "*.apk" -exec cp {} dist/ \;

echo "Built APK(s):"
ls -la dist/
