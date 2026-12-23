#!/bin/sh
# Xcode build phase: copies the newest release-signed phone app into
# Tellora.app/Contents/Resources/PhoneApp, with its version in version.json,
# so the Mac can update Tellora on the phone (Services/PhoneAppUpdater.swift).
#
# Picks the highest version code among android/app/build/outputs/apk/release/
# Tellora-*-release.apk and dist/Tellora-*-Android.apk; set TELLORA_PHONE_APK
# to use a specific file. Debug-signed apps are skipped: they can't update a
# release install. Without a phone app the Mac app still builds, but doesn't
# offer phone updates.
set -eu
DEST="$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH/PhoneApp"
rm -rf "$DEST"

TOOLS=$(ls -d "$HOME"/Library/Android/sdk/build-tools/* 2>/dev/null | sort -V | tail -1)
AAPT2="$TOOLS/aapt2"
APKSIGNER="$TOOLS/apksigner"
if [ ! -x "$AAPT2" ] || [ ! -x "$APKSIGNER" ]; then
  echo "warning: Android SDK build-tools not found; the Mac app won't include the phone app."
  exit 0
fi

# Prints the version code, or nothing if it isn't a release-signed Tellora.
version_code() {
  badging=$("$AAPT2" dump badging "$1" 2>/dev/null | head -1) || return 0
  case "$badging" in *"name='com.tellora.android'"*) ;; *) return 0 ;; esac
  if "$APKSIGNER" verify --print-certs "$1" 2>/dev/null | grep -q "CN=Android Debug"; then return 0; fi
  echo "$badging" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p"
}

APK="${TELLORA_PHONE_APK:-}"
CODE=""
if [ -n "$APK" ]; then
  CODE=$(version_code "$APK")
else
  ROOT="$SRCROOT/.."
  for f in "$ROOT"/android/app/build/outputs/apk/release/Tellora-*-release.apk "$ROOT"/dist/Tellora-*-Android.apk; do
    [ -f "$f" ] || continue
    c=$(version_code "$f")
    [ -n "$c" ] || continue
    if [ -z "$CODE" ] || [ "$c" -gt "$CODE" ]; then APK="$f"; CODE="$c"; fi
  done
fi
if [ -z "$APK" ] || [ -z "$CODE" ]; then
  echo "warning: No release-signed phone app found (build it with ./gradlew :app:assembleRelease); the Mac app won't offer phone updates."
  exit 0
fi

NAME=$("$AAPT2" dump badging "$APK" | head -1 | sed -n "s/.*versionName='\([^']*\)'.*/\1/p")
mkdir -p "$DEST"
cp -f "$APK" "$DEST/Tellora-Android.apk"
printf '{"versionName": "%s", "versionCode": %s}\n' "$NAME" "$CODE" > "$DEST/version.json"
echo "Included the phone app $NAME ($CODE) from $APK"
