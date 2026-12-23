#!/bin/bash
# Builds the files to share with friends into dist/:
#   dist/Tellora-<Mac version>-macOS.zip      (Tellora.app, which includes the phone app)
#   dist/Tellora-<phone version>-Android.apk (release-signed)
# Needs: Xcode, Android Studio (for its JDK), and the release keystore
# configured in ~/.gradle/gradle.properties (see android/app/build.gradle.kts).
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
DIST="$ROOT/dist"
BUILD="$ROOT/build"
mkdir -p "$DIST" "$BUILD"

VERSION=$(grep -o '"MARKETING_VERSION": "[^"]*"' macos/Tellora.xcodeproj/project.xcproj | head -1 | cut -d'"' -f4)
PHONE_VERSION=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' android/app/build.gradle.kts | head -1)
echo "Tellora: Mac $VERSION, Android $PHONE_VERSION"

# The phone app first: the Mac app carries it, to update the phone (scripts/bundle-phone-app.sh).
echo "→ Android app (release)"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
(cd android && ./gradlew :app:assembleRelease -q --console=plain)
APK="$ROOT/android/app/build/outputs/apk/release/Tellora-$PHONE_VERSION-release.apk"
if [ ! -f "$APK" ]; then
  echo "No signed APK: set up the release keystore (see android/app/build.gradle.kts)." >&2
  exit 1
fi
"$(ls -d "$HOME"/Library/Android/sdk/build-tools/* | sort -V | tail -1)/apksigner" verify "$APK"
cp "$APK" "$DIST/Tellora-$PHONE_VERSION-Android.apk"

echo "→ Mac app (Release)"
xcodebuild -project macos/Tellora.xcodeproj -scheme Tellora -configuration Release \
  -derivedDataPath "$BUILD/mac" build -quiet TELLORA_PHONE_APK="$APK"
APP="$BUILD/mac/Build/Products/Release/Tellora.app"
codesign --verify --deep --strict "$APP"
if [ ! -f "$APP/Contents/Resources/PhoneApp/Tellora-Android.apk" ]; then
  echo "The Mac app doesn't include the phone app (see scripts/bundle-phone-app.sh)." >&2
  exit 1
fi
rm -f "$DIST/Tellora-$VERSION-macOS.zip"
ditto -c -k --keepParent "$APP" "$DIST/Tellora-$VERSION-macOS.zip"

echo
ls -lh "$DIST"
