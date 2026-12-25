#!/usr/bin/env bash
# The macOS release of the desktop app, for download from our website (README "Desktop releases"):
# the app signed with the Developer ID by the build, notarized and stapled, then put in a DMG
# (the app and a link to Applications) that is signed, notarized and stapled too.
#
#   CAVCHAT_SIGN_IDENTITY   the Developer ID Application certificate's name without its prefix,
#                           e.g. "BIT LAKE LAB LLC (PG4M46AS57)"
#   CAVCHAT_KEYCHAIN        the keychain that holds it, when it is not in the search list (optional)
#   NOTARY_KEY              an App Store Connect API key (.p8 file) for notarytool,
#   NOTARY_KEY_ID           its key id
#   NOTARY_ISSUER           and its issuer id
#
# Leaves composeApp/build/release/CavChat-<version>-macos-<arch>.dmg and prints its sha256.
set -euo pipefail
cd "$(dirname "$0")/.."

: "${CAVCHAT_SIGN_IDENTITY:?the Developer ID Application certificate name, without its prefix}"
: "${NOTARY_KEY:?an App Store Connect API key (.p8)}" "${NOTARY_KEY_ID:?}" "${NOTARY_ISSUER:?}"

version=$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' composeApp/build.gradle.kts)
[ -n "$version" ] || { echo "no appVersion in composeApp/build.gradle.kts" >&2; exit 1; }
arch=$(uname -m)
[ "$arch" = x86_64 ] && arch=x64
identity="Developer ID Application: $CAVCHAT_SIGN_IDENTITY"
# (bash 3.2, macOS's own, calls an empty array unbound under set -u: hence the ${a[@]+...} below)
keychain=()
gradle_keychain=()
if [ -n "${CAVCHAT_KEYCHAIN:-}" ]; then
    keychain=(--keychain "$CAVCHAT_KEYCHAIN")
    gradle_keychain=("-Pcavchat.macos.keychain=$CAVCHAT_KEYCHAIN")
fi

# The app image, signed by the build (it fails if signing changed a pinned binary).
./gradlew :composeApp:createDistributable "-Pcavchat.macos.signIdentity=$CAVCHAT_SIGN_IDENTITY" ${gradle_keychain[@]+"${gradle_keychain[@]}"}
app=composeApp/build/compose/binaries/main/app/CavChat.app
codesign --verify --deep --strict --verbose=2 "$app"

out=composeApp/build/release
rm -rf "$out"
mkdir -p "$out/dmg"

# Waits as long as Apple takes: a team's first submissions can stay "In Progress" for over an hour.
notarize() {
    local result id
    result=$(xcrun notarytool submit "$1" --key "$NOTARY_KEY" --key-id "$NOTARY_KEY_ID" --issuer "$NOTARY_ISSUER" \
        --wait --output-format json) || true
    echo "$result"
    if ! echo "$result" | /usr/bin/grep -q '"status" *: *"Accepted"'; then
        id=$(echo "$result" | sed -n 's/.*"id" *: *"\([^"]*\)".*/\1/p' | head -n 1)
        if [ -n "$id" ]; then
            xcrun notarytool log "$id" --key "$NOTARY_KEY" --key-id "$NOTARY_KEY_ID" --issuer "$NOTARY_ISSUER" >&2 || true
            echo "submission $id; if it is still in progress: xcrun notarytool wait $id …, then the remaining steps" >&2
        fi
        echo "notarization of $1 was not accepted" >&2
        exit 1
    fi
}

# The app first, so that the copy a user drags out of the DMG carries its own ticket.
ditto -c -k --sequesterRsrc --keepParent "$app" "$out/CavChat.zip"
notarize "$out/CavChat.zip"
xcrun stapler staple "$app"
rm "$out/CavChat.zip"

ditto "$app" "$out/dmg/CavChat.app"
ln -s /Applications "$out/dmg/Applications"
dmg="$out/CavChat-$version-macos-$arch.dmg"
hdiutil create -volname CavChat -srcfolder "$out/dmg" -fs HFS+ -format UDZO -ov "$dmg"
rm -rf "$out/dmg"
codesign --sign "$identity" ${keychain[@]+"${keychain[@]}"} --timestamp "$dmg"
notarize "$dmg"
xcrun stapler staple "$dmg"

xcrun stapler validate "$dmg"
spctl -a -vv -t install "$dmg"
shasum -a 256 "$dmg"
