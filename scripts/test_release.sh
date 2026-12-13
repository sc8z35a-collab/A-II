#!/usr/bin/env bash
# Exercise the real SDK tools with a throwaway key. All gh operations are local fixtures.
set -euo pipefail
umask 077
apk=${1:?Expected unsigned APK}
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export TMPDIR=$tmp
export AII_KEYSTORE_PASSWORD
AII_KEYSTORE_PASSWORD=$(openssl rand -hex 20)
export AII_KEY_PASSWORD=$AII_KEYSTORE_PASSWORD AII_KEY_ALIAS=fixture
export AII_KEYSTORE_BASE64 AII_SIGNER_SHA256
make_fixture() {
    keytool -genkeypair -keyalg RSA -keysize 2048 -validity 1 -dname "CN=$1" \
        -storetype PKCS12 -keystore "$tmp/$2.p12" -alias fixture -storepass:env AII_KEYSTORE_PASSWORD
    AII_KEYSTORE_BASE64=$(base64 -w0 "$tmp/$2.p12")
    AII_SIGNER_SHA256=$(keytool -exportcert -keystore "$tmp/$2.p12" \
        -storepass:env AII_KEYSTORE_PASSWORD -alias fixture | sha256sum | cut -d' ' -f1)
}
reject_signature() {
    if bash scripts/sign_release.sh "$apk" "$tmp/rejected.apk" 2>"$tmp/error"; then
        echo "Unexpectedly accepted $1" >&2
        exit 1
    fi
    grep -q "$2" "$tmp/error"
    test ! -e "$tmp/rejected.apk"
}
make_fixture "Android Debug" debug
reject_signature "a debug certificate" "Unexpected release signer"
make_fixture "CI test only" test
AII_SIGNER_SHA256= reject_signature "a missing pin" "Pin the release certificate"
AII_SIGNER_SHA256=invalid reject_signature "a mismatched pin" "Unexpected release signer"
bash scripts/sign_release.sh "$apk" "$tmp/signed.apk"
unset AII_KEYSTORE_BASE64 AII_KEY_PASSWORD AII_KEYSTORE_PASSWORD
apksigner verify "$tmp/signed.apk"
export GITHUB_SHA=fixture GITHUB_REPOSITORY=fixture/only
unset GH_TOKEN GITHUB_TOKEN
cat > "$tmp/gh" <<'MOCK'
#!/usr/bin/env bash
set -euo pipefail
case "$1 $2" in
    "release list") printf '%s' "${PREVIOUS_TAG:-}" ;;
    "release download") cp "$PREVIOUS_APK" "${!#}" ;;
    "release create") printf '%s\n' "$@" >> "$TMPDIR/created" ;;
    "api repos/"*) printf '%s' "${EXISTING_TAG:-}" ;;
    *) exit 10 ;;
esac
MOCK
chmod +x "$tmp/gh"
export PATH="$tmp:$PATH"
test "$(command -v gh)" = "$tmp/gh"
unset PREVIOUS_TAG PREVIOUS_APK EXISTING_TAG
publish() { bash scripts/publish_release.sh "$tmp/signed.apk"; }
publish
tag=$(sed -n '3p' "$tmp/created")
[[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
grep -q "$(sha256sum "$tmp/signed.apk" | cut -d' ' -f1)" "$tmp/created"
mv "$tmp/created" "$tmp/first"
PREVIOUS_TAG="$tag" publish
test ! -e "$tmp/created"
if EXISTING_TAG=unrelated publish 2>"$tmp/error"; then exit 1; fi
grep -q 'different revision' "$tmp/error"
test ! -e "$tmp/created"
if PREVIOUS_TAG=v0.0.1 PREVIOUS_APK="$tmp/signed.apk" publish 2>"$tmp/error"; then exit 1; fi
grep -q 'versionCode must increase' "$tmp/error"
test ! -e "$tmp/created"
if [[ -n "${2:-}" ]]; then
    PREVIOUS_TAG=v1.0.0 PREVIOUS_APK="$2" publish
    grep -q '上書き更新' "$tmp/created"
fi
echo "Release checks passed (offline)."
