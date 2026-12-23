#!/bin/bash
# Builds the files to share with friends into dist/:
#   dist/Tellora-<version>-macOS.zip    (Tellora.app)
#   dist/Tellora-<version>-Android.apk (release-signed)
# Needs: Xcode, Android Studio (for its JDK), and the release keystore
# configured in ~/.gradle/gradle.properties (see android/app/build.gradle.kts).
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
DIST="$ROOT/dist"
BUILD="$ROOT/build"
mkdir -p "$DIST" "$BUILD"

VERSION=$(grep -o '"MARKETING_VERSION": "[^"]*"' macos/Tellora.xcodeproj/project.xcproj | head -1 | cut -d'"' -f4)
echo "Tellora $VERSION"

echo "→ Mac app (Release)"
xcodebuild -project macos/Tellora.xcodeproj -scheme Tellora -configuration Release \
  -derivedDataPath "$BUILD/mac" build -quiet
APP="$BUILD/mac/Build/Products/Release/Tellora.app"
codesign --verify --deep --strict "$APP"
rm -f "$DIST/Tellora-$VERSION-macOS.zip"
ditto -c -k --keepParent "$APP" "$DIST/Tellora-$VERSION-macOS.zip"

echo "→ Android app (release)"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
(cd android && ./gradlew :app:assembleRelease -q --console=plain)
APK=$(ls android/app/build/outputs/apk/release/Tellora-*-release.apk 2>/dev/null | head -1)
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "No signed APK: set up the release keystore (see android/app/build.gradle.kts)." >&2
  exit 1
fi
"$(ls -d "$HOME"/Library/Android/sdk/build-tools/* | sort -V | tail -1)/apksigner" verify "$APK"
cp "$APK" "$DIST/Tellora-$VERSION-Android.apk"

echo
ls -lh "$DIST"
