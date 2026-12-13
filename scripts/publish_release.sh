#!/usr/bin/env bash
set -euo pipefail
apk=${1:?Expected signed APK}
: "${GITHUB_SHA:?Missing release commit}"
badging=$(aapt dump badging "$apk")
[[ "$badging" == "package: name='com.aii.player' "* ]]
code=$(sed -n "1s/.*versionCode='\([0-9]*\)'.*/\1/p" <<< "$badging")
version=$(sed -n "1s/.*versionName='\([^']*\)'.*/\1/p" <<< "$badging")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$code" =~ ^[0-9]+$ ]]
tag="v$version"
latest=$(gh release list --exclude-pre-releases --exclude-drafts --limit 1 --json tagName --jq '.[0].tagName // empty')
if [[ "$latest" == "$tag" ]]; then
    echo "$tag has already been published. Keeping its APK and tag unchanged."
    exit 0
fi
# A leftover tag may point to a different commit from the APK being uploaded.
existing=$(gh api "repos/$GITHUB_REPOSITORY/git/matching-refs/tags/$tag" \
    --jq ".[] | select(.ref == \"refs/tags/$tag\") | .object.sha")
if [[ -n "$existing" && "$existing" != "$GITHUB_SHA" ]]; then
    echo 'Release tag already points to a different revision' >&2
    exit 1
fi
if [[ -n "$latest" ]]; then
    tmp=$(mktemp -d)
    trap 'rm -rf -- "$tmp"' EXIT
    gh release download "$latest" --pattern '*.apk' --output "$tmp/previous.apk"
    previous=$(aapt dump badging "$tmp/previous.apk" | sed -n "1s/.*versionCode='\([0-9]*\)'.*/\1/p")
    [[ "$previous" =~ ^[0-9]+$ && "$code" -gt "$previous" ]] || { echo 'versionCode must increase' >&2; exit 1; }
    previous_cert=$(apksigner verify --print-certs "$tmp/previous.apk")
    # v1.0.0 was signed with ephemeral debug keys. It cannot be upgraded in place.
    if [[ "$latest" != v1.0.0 ]] || ! grep -qi 'CN=Android Debug' <<< "$previous_cert"; then
        old_id=$(sed -n 's/^.*certificate SHA-256 digest: //p' <<< "$previous_cert")
        new_id=$(apksigner verify --print-certs "$apk" | sed -n 's/^.*certificate SHA-256 digest: //p')
        [[ -n "$old_id" && "$new_id" == "$old_id" ]] || { echo 'Release signer changed' >&2; exit 1; }
    fi
fi
digest=$(sha256sum "$apk" | cut -d' ' -f1)
notes="SHA-256  $digest"
if [[ "$latest" == v1.0.0 ]]; then
    notes+=$'\n\n旧デバッグ署名版からは上書き更新できません。アンインストールするとアプリ内の登録情報が失われるため、ご注意ください。'
fi
gh release create "$tag" "$apk" --target "$GITHUB_SHA" --title "A-II Player $tag" --notes "$notes"
