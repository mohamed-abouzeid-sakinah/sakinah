#!/usr/bin/env bash
# Builds the Sakinah Android APK from the site files in this repository.
#
# Everything is produced locally from the Android SDK command line tools:
# aapt2 -> resources+manifest, javac -> classes, d8 -> dex, zipalign, apksigner.
# No Gradle, no Maven, no network access during the build.
#
# Requirements: JDK 11+, Android SDK with build-tools and a platform installed.
#   ANDROID_HOME (or ~/android-sdk) must point at the SDK root.
#
# Usage:  ./build-apk.sh
# Output: android/build/sakinah-<version>-debug.apk
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$ROOT/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"

VERSION_NAME="1.3.1"
VERSION_CODE="14"
MIN_SDK="24"          # Android 7.0
TARGET_SDK="34"       # Android 14
APP_ID="com.sakinah.quran"

if [ ! -d "$SDK" ]; then
  echo "Android SDK not found at $SDK (set ANDROID_HOME)" >&2
  exit 1
fi

BT="$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
BT="${BT%/}"
PLATFORM_DIR="$(ls -d "$SDK"/platforms/android-*/ 2>/dev/null | sort -V | tail -1)"
PLATFORM_DIR="${PLATFORM_DIR%/}"
ANDROID_JAR="$PLATFORM_DIR/android.jar"
if [ -z "$BT" ] || [ ! -f "$ANDROID_JAR" ]; then
  echo "Need build-tools and a platform under $SDK" >&2
  exit 1
fi

OUT="$ROOT/build"
ASSETS="$OUT/assets/www"
rm -rf "$OUT"
mkdir -p "$ASSETS" "$OUT/gen" "$OUT/classes" "$OUT/dex"

# --- 1. package the untouched site files into assets/www --------------------
for item in index.html manifest.webmanifest sw.js data assets icons; do
  if [ -e "$REPO/$item" ]; then
    cp -R "$REPO/$item" "$ASSETS/"
  else
    echo "warning: $item missing from repo, skipped" >&2
  fi
done

# --- 1b. stamp the build date into the packaged page -----------------------
# The date in the "test build" card comes from this clock, never from a
# hand-edited string, so no release can ship a stale build date.
BUILD_ISO="$(date +%F)"
BUILD_COMMIT="$(git -C "$REPO" rev-parse --short HEAD 2>/dev/null || echo unknown)"
python3 - "$ASSETS/index.html" "$VERSION_NAME" "$BUILD_ISO" "$BUILD_COMMIT" <<'PY'
import datetime, re, sys

path, version, iso, commit = sys.argv[1:5]
months = ['يناير', 'فبراير', 'مارس', 'أبريل', 'مايو', 'يونيو',
          'يوليو', 'أغسطس', 'سبتمبر', 'أكتوبر', 'نوفمبر', 'ديسمبر']
digits = str.maketrans('0123456789', '٠١٢٣٤٥٦٧٨٩')
day = datetime.date.fromisoformat(iso)
date_ar = ('%d %s %d' % (day.day, months[day.month - 1], day.year)).translate(digits)

text = open(path, encoding='utf-8').read()
m = re.search(r"window\.SK_BUILD = \{.*?\};", text, re.S)
if not m:
    sys.exit('SK_BUILD block not found in %s' % path)
old = m.group(0)
fp = re.search(r"fingerprint:\s*'([^']*)'", old)
new = ("window.SK_BUILD = {\n"
       "  version: '%s',\n"
       "  date: '%s',\n"
       "  dateAr: '%s',\n"
       "  commit: '%s',\n"
       "  fingerprint: '%s'\n"
       "};" % (version, iso, date_ar, commit, fp.group(1) if fp else ''))
open(path, 'w', encoding='utf-8').write(text[:m.start()] + new + text[m.end():])
print('stamped build: %s / %s / %s' % (version, iso, date_ar))
PY

# notification sound: a copy of the app's own adhan clip, used by the
# notification channel. The original asset is untouched.
mkdir -p "$ROOT/res/raw"
cp "$REPO/assets/audio/adhan.mp3" "$ROOT/res/raw/adhan.mp3"

# --- 2. resources + manifest ----------------------------------------------
"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res.zip"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  -A "$OUT/assets" \
  --java "$OUT/gen" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

# --- 3. java -> dex --------------------------------------------------------
javac -encoding UTF-8 -source 1.8 -target 1.8 \
  -bootclasspath "$ANDROID_JAR" -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" \
  $(find "$OUT/gen" "$ROOT/src" -name '*.java')

"$BT/d8" --lib "$ANDROID_JAR" --min-api "$MIN_SDK" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

( cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex )

# --- 4. align + sign ------------------------------------------------------
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

# Release signing key. It lives OUTSIDE this repository (the repo is public)
# and its password is kept in a file next to it, never in the repo.
RELEASE_KEYSTORE="${SAKINAH_KEYSTORE:-$HOME/keys/sakinah-release.jks}"
RELEASE_PASS_FILE="${SAKINAH_KEYSTORE_PASS_FILE:-$HOME/keys/sakinah-release.pass}"
RELEASE_ALIAS="${SAKINAH_KEY_ALIAS:-sakinah}"

if [ -f "$RELEASE_KEYSTORE" ] && [ -f "$RELEASE_PASS_FILE" ]; then
  APK="$OUT/sakinah-$VERSION_NAME.apk"
  "$BT/apksigner" sign \
    --ks "$RELEASE_KEYSTORE" --ks-key-alias "$RELEASE_ALIAS" \
    --ks-pass "file:$RELEASE_PASS_FILE" \
    --out "$APK" "$OUT/aligned.apk"
  echo "signed with the release key ($RELEASE_ALIAS)"
else
  echo "warning: release keystore not found at $RELEASE_KEYSTORE" >&2
  echo "warning: falling back to a debug key - do not distribute this build" >&2
  KEYSTORE="$ROOT/debug.keystore"
  if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
      -keystore "$KEYSTORE" \
      -storepass android -keypass android \
      -alias androiddebugkey \
      -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
  APK="$OUT/sakinah-$VERSION_NAME-debug.apk"
  "$BT/apksigner" sign \
    --ks "$KEYSTORE" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --key-pass pass:android \
    --out "$APK" "$OUT/aligned.apk"
fi

"$BT/apksigner" verify --print-certs "$APK"

echo
echo "built: $APK"
ls -lh "$APK"
