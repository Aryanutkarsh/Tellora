#!/bin/bash
# Builds the Windows app (cross-built on this Mac) into dist/:
#   dist/NotifyBridge-<version>-Windows.zip
#     NotifyBridge/NotifyBridge.cmd     launcher (no console window)
#     NotifyBridge/NotifyBridge.ico     app icon (Start Menu / Send To shortcuts)
#     NotifyBridge/app/NotifyBridge.jar the app, with the Windows x64 Compose/Skiko natives
#     NotifyBridge/runtime/             Temurin JRE 21 for Windows x64
# Needs: JDK 21 (for Gradle), curl, unzip, zip, sips, python3. The JRE is
# downloaded once from Adoptium, checked against its published SHA-256, and
# cached in windows/build/cache/.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
WIN="$ROOT/windows"
DIST="$ROOT/dist"
CACHE="$WIN/build/cache"
STAGE="$WIN/build/package"
APP="$STAGE/NotifyBridge"
mkdir -p "$DIST" "$CACHE"

VERSION=$(grep -m1 '^version = ' "$WIN/build.gradle.kts" | cut -d'"' -f2)
echo "NotifyBridge $VERSION for Windows x64"

if [ -z "${JAVA_HOME:-}" ]; then
  for candidate in /Library/Java/JavaVirtualMachines/openjdk-21.jdk/Contents/Home /opt/homebrew/opt/openjdk@21; do
    if [ -x "$candidate/bin/java" ]; then export JAVA_HOME="$candidate"; break; fi
  done
fi
echo "Using JAVA_HOME=${JAVA_HOME:-<system>}"

# ── 1. The app jar, with Windows natives ─────────────────────────────────────
echo "→ App jar (Windows x64 natives)"
(cd "$WIN" && ./gradlew -q --console=plain -Pnb.target=windows-x64 shadowJar)
JAR="$WIN/build/libs/NotifyBridge.jar"
JAR_LIST=$(unzip -l "$JAR")
if ! grep -q ' skiko-windows-x64.dll$' <<<"$JAR_LIST"; then
  echo "The jar has no Windows Skiko library." >&2; exit 1
fi
if grep -q 'libskiko-\|skiko-windows-arm64' <<<"$JAR_LIST"; then
  echo "The jar still contains Skiko libraries for other systems." >&2; exit 1
fi
# Unused icons are stripped from the jar; make sure every icon the app uses is there.
MISSING=0
for icon in $(grep -rhoa 'androidx/compose/material/icons/[a-z/]*/[A-Za-z0-9]*Kt' "$WIN/build/classes/kotlin/main" | sort -u); do
  if ! grep -q " $icon.class$" <<<"$JAR_LIST"; then echo "Missing icon in jar: $icon" >&2; MISSING=1; fi
done
[ "$MISSING" = 0 ] || exit 1

# ── 2. Temurin JRE 21 for Windows x64 ───────────────────────────────────────
echo "→ Java runtime"
BINARY_URL="https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse"
ASSETS_URL="https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse"
# The binary endpoint redirects to the release file; its name says which build it is.
REDIRECT=$(curl -sS -o /dev/null -w '%{redirect_url}' "$BINARY_URL")
JRE_NAME=$(basename "${REDIRECT%%\?*}")
case "$JRE_NAME" in
  OpenJDK21U-jre_x64_windows_hotspot_*.zip) ;;
  *) echo "Unexpected download from Adoptium: '$REDIRECT'" >&2; exit 1 ;;
esac
# The expected SHA-256 from Adoptium's API (the same value as the release's .sha256.txt).
EXPECTED=$(curl -sS "$ASSETS_URL" | python3 -I -c '
import json, sys
name = sys.argv[1]
for release in json.load(sys.stdin):
    package = release["binary"]["package"]
    if package["name"] == name:
        print(package["checksum"])
' "$JRE_NAME")
if [ -z "$EXPECTED" ]; then
  EXPECTED=$(curl -sSL "$REDIRECT.sha256.txt" | awk '{print $1}')
fi
if ! [[ "$EXPECTED" =~ ^[0-9a-f]{64}$ ]]; then
  echo "Couldn't get the runtime's checksum from Adoptium." >&2; exit 1
fi

JRE_ZIP="$CACHE/$JRE_NAME"
if [ ! -f "$JRE_ZIP" ] || [ "$(shasum -a 256 "$JRE_ZIP" | awk '{print $1}')" != "$EXPECTED" ]; then
  echo "  downloading $JRE_NAME"
  curl -sSL --fail -o "$JRE_ZIP.part" "$BINARY_URL"
  mv "$JRE_ZIP.part" "$JRE_ZIP"
else
  echo "  cached $JRE_NAME"
fi
ACTUAL=$(shasum -a 256 "$JRE_ZIP" | awk '{print $1}')
if [ "$ACTUAL" != "$EXPECTED" ]; then
  rm -f "$JRE_ZIP"
  echo "SHA-256 mismatch for $JRE_NAME: expected $EXPECTED, got $ACTUAL" >&2; exit 1
fi
echo "  SHA-256 OK ($ACTUAL)"

# ── 3. Stage the folder ─────────────────────────────────────────────────────
echo "→ Staging"
rm -rf "$STAGE"
mkdir -p "$APP/app"
cp "$JAR" "$APP/app/NotifyBridge.jar"

UNPACK="$STAGE/.jre-unpack"
mkdir -p "$UNPACK"
unzip -q "$JRE_ZIP" -d "$UNPACK"
JRE_DIR=$(find "$UNPACK" -mindepth 1 -maxdepth 1 -type d | head -1)
if [ ! -f "$JRE_DIR/bin/javaw.exe" ]; then
  echo "The runtime has no bin/javaw.exe." >&2; exit 1
fi
mv "$JRE_DIR" "$APP/runtime"
rm -rf "$UNPACK"

# The launcher: `start` with javaw, so no console window stays open. Extra
# arguments (file paths) are passed on. CRLF line endings for cmd.exe.
printf '@echo off\r\nrem NotifyBridge for Windows %s\r\nstart "" "%%~dp0runtime\\bin\\javaw.exe" -jar "%%~dp0app\\NotifyBridge.jar" %%*\r\n' \
  "$VERSION" > "$APP/NotifyBridge.cmd"

# ── 4. Icon: multi-size .ico from the Mac app icon ──────────────────────────
echo "→ Icon"
ICONSET="$ROOT/macos/MyApp/Assets.xcassets/AppIcon.appiconset"
ICONWORK="$STAGE/.icon"
mkdir -p "$ICONWORK"
for size in 16 24 32 48 64 128 256; do
  sips -s format png -z "$size" "$size" "$ICONSET/icon_512x512.png" --out "$ICONWORK/$size.png" >/dev/null
done
# ICO with PNG-compressed entries (Windows Vista and later).
python3 -I - "$ICONWORK" "$APP/NotifyBridge.ico" <<'PY'
import os, struct, sys
src, out = sys.argv[1], sys.argv[2]
sizes = [16, 24, 32, 48, 64, 128, 256]
images = [open(os.path.join(src, f"{s}.png"), "rb").read() for s in sizes]
header = struct.pack("<HHH", 0, 1, len(images))
offset = 6 + 16 * len(images)
entries, data = b"", b""
for size, png in zip(sizes, images):
    dim = 0 if size >= 256 else size          # 0 means 256
    entries += struct.pack("<BBBBHHII", dim, dim, 0, 0, 1, 32, len(png), offset + len(data))
    data += png
with open(out, "wb") as f:
    f.write(header + entries + data)
PY
rm -rf "$ICONWORK"

# ── 5. Zip ──────────────────────────────────────────────────────────────────
echo "→ Zip"
ZIP="$DIST/NotifyBridge-$VERSION-Windows.zip"
rm -f "$ZIP"
(cd "$STAGE" && zip -qr -X "$ZIP" NotifyBridge)

echo
ls -lh "$ZIP"
# Top-level contents (the runtime folder holds a few hundred files).
ZIP_LIST=$(unzip -l "$ZIP")
grep -E ' NotifyBridge/([^/]+|app/[^/]+|runtime/[^/]+/?)$' <<<"$ZIP_LIST" || true
tail -1 <<<"$ZIP_LIST"
