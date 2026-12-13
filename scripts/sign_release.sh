#!/usr/bin/env bash
# Keep the key outside Gradle and outside the checkout.
set -euo pipefail
umask 077
: "${AII_KEYSTORE_BASE64:?Missing release keystore}"
: "${AII_KEYSTORE_PASSWORD:?Missing keystore password}"
: "${AII_KEY_ALIAS:?Missing key alias}"
: "${AII_KEY_PASSWORD:?Missing key password}"
: "${AII_SIGNER_SHA256:?Pin the release certificate SHA-256 before signing}"
input=${1:?Expected unsigned APK}
output=${2:?Expected signed APK destination}
[[ ! -e "$output" && -s "$input" ]]
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
printf '%s' "$AII_KEYSTORE_BASE64" | base64 --decode > "$tmp/release.keystore"
unset AII_KEYSTORE_BASE64
apksigner sign --ks "$tmp/release.keystore" --ks-key-alias "$AII_KEY_ALIAS" \
    --ks-pass env:AII_KEYSTORE_PASSWORD --key-pass env:AII_KEY_PASSWORD \
    --out "$tmp/release.apk" "$input"
unset AII_KEYSTORE_PASSWORD AII_KEY_PASSWORD
cert=$(apksigner verify --print-certs "$tmp/release.apk")
actual=$(sed -n 's/^.*certificate SHA-256 digest: //p' <<< "$cert")
expected=$(printf '%s' "$AII_SIGNER_SHA256" | tr -d ':[:space:]' | tr 'A-F' 'a-f')
if grep -qi 'CN=Android Debug' <<< "$cert" || [[ ! $actual =~ ^[a-f0-9]{64}$ || $actual != "$expected" ]]; then
    echo 'Unexpected release signer. Refusing to publish.' >&2
    exit 1
fi
zipalign -c -P 16 4 "$tmp/release.apk"
mv "$tmp/release.apk" "$output"
sha256sum "$output"
