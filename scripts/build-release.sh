#!/bin/bash
# Builds the files to share with friends into dist/:
#   dist/NotifyBridge-<version>-macOS.zip   (NotifyBridge.app)
#   dist/NotifyBridge-<version>-Android.apk (release-signed)
# Needs: Xcode, Android Studio (for its JDK), and the release keystore
# configured in ~/.gradle/gradle.properties (see android/app/build.gradle.kts).
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
DIST="$ROOT/dist"
BUILD="$ROOT/build"
mkdir -p "$DIST" "$BUILD"

VERSION=$(grep -o '"MARKETING_VERSION": "[^"]*"' macos/NotifyBridge.xcodeproj/project.xcproj | head -1 | cut -d'"' -f4)
echo "NotifyBridge $VERSION"

echo "→ Mac app (Release)"
xcodebuild -project macos/NotifyBridge.xcodeproj -scheme MyApp -configuration Release \
  -derivedDataPath "$BUILD/mac" build -quiet
APP="$BUILD/mac/Build/Products/Release/NotifyBridge.app"
codesign --verify --deep --strict "$APP"
rm -f "$DIST/NotifyBridge-$VERSION-macOS.zip"
ditto -c -k --keepParent "$APP" "$DIST/NotifyBridge-$VERSION-macOS.zip"

echo "→ Android app (release)"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
(cd android && ./gradlew :app:assembleRelease -q --console=plain)
APK=android/app/build/outputs/apk/release/app-release.apk
if [ ! -f "$APK" ]; then
  echo "No signed APK: set up the release keystore (see android/app/build.gradle.kts)." >&2
  exit 1
fi
"$(ls -d "$HOME"/Library/Android/sdk/build-tools/* | sort -V | tail -1)/apksigner" verify "$APK"
cp "$APK" "$DIST/NotifyBridge-$VERSION-Android.apk"

echo
ls -lh "$DIST"
