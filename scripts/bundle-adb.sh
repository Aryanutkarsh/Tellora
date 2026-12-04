#!/bin/sh
# Xcode build phase: copies Android's adb into Tellora.app/Contents/Helpers
# and signs it to inherit the app's sandbox. adb is from the Android SDK
# platform-tools (Apache-2.0; its NOTICE goes into Resources/adb-NOTICE.txt).
# Override the source folder with TELLORA_ADB_DIR. The target turns off
# user-script sandboxing: codesign writes a temporary file next to adb.
set -eu
SRC="${TELLORA_ADB_DIR:-$HOME/Library/Android/sdk/platform-tools}"
if [ ! -x "$SRC/adb" ]; then
  echo "error: adb not found in $SRC. Install Android SDK Platform-Tools or set TELLORA_ADB_DIR." >&2
  exit 1
fi
DEST="$TARGET_BUILD_DIR/$CONTENTS_FOLDER_PATH/Helpers"
mkdir -p "$DEST" "$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH"
cp -f "$SRC/adb" "$DEST/adb"
cp -f "$SRC/NOTICE.txt" "$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH/adb-NOTICE.txt"
IDENTITY="${EXPANDED_CODE_SIGN_IDENTITY:-}"
[ -n "$IDENTITY" ] || IDENTITY="-"
codesign --force --sign "$IDENTITY" --options runtime --timestamp=none \
  --entitlements "$SRCROOT/adb-helper.entitlements" "$DEST/adb"
