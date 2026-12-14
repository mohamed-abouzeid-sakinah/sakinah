#!/usr/bin/env bash
# Builds the Google Play App Bundle (AAB) for Sakinah from the site files in
# this repository.
#
# Same toolchain as build-apk.sh (aapt2 -> javac -> d8), but the output is a
# bundle instead of an APK: aapt2 links with --proto-format, which produces the
# proto AndroidManifest.xml and resources.pb that a bundle is made of, and the
# pieces are packed in the layout Play expects (base/manifest, base/dex,
# base/res, base/assets, base/resources.pb, BundleConfig.pb).
#
# Deliberate differences from the sideload APK, so the published APK and its
# version stay exactly as they are:
#   * targetSdkVersion 36 - Play rejects new apps below API 36 since 31 Aug 2026
#     (https://support.google.com/googleplay/android-developer/answer/11926878)
#   * its own versionCode / versionName, passed in through the environment
#
# Requirements: JDK 11+, Android SDK with build-tools and platforms;android-36.
#   ANDROID_HOME (or ~/android-sdk) must point at the SDK root.
#
# Usage:
#   SAKINAH_AAB_KEYSTORE=/path/upload.jks \
#   SAKINAH_AAB_PASS_FILE=/path/upload.pass \
#   ./android/build-aab.sh
#
# Output: android/build-aab/sakinah-<version>.aab (signed)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$ROOT/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"

VERSION_NAME="${VERSION_NAME:-1.3.6}"
VERSION_CODE="${VERSION_CODE:-19}"
MIN_SDK="24"
TARGET_SDK="36"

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
case "$PLATFORM_DIR" in
  *android-36*) : ;;
  *) echo "warning: linking against $PLATFORM_DIR, not android-36" >&2 ;;
esac

OUT="$ROOT/build-aab"
BUNDLE="$OUT/bundle"
ASSETS="$OUT/assets/www"
rm -rf "$OUT"
mkdir -p "$ASSETS" "$OUT/gen" "$OUT/classes" "$OUT/dex" \
         "$BUNDLE/base/manifest" "$BUNDLE/base/dex"

# --- 1. package the untouched site files into assets/www --------------------
for item in index.html manifest.webmanifest sw.js data assets icons; do
  if [ -e "$REPO/$item" ]; then
    cp -R "$REPO/$item" "$ASSETS/"
  else
    echo "warning: $item missing from repo, skipped" >&2
  fi
done

# --- 1b. stamp the build date into the packaged page -----------------------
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

# --- 1c. manifest copy for the Play version --------------------------------
# The repository manifest describes the sideload APK (versionCode 18,
# targetSdk 34). Play needs API 36, so the bundle gets its own copy; the
# tracked file is not edited.
sed -e "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$VERSION_CODE\"/" \
    -e "s/android:versionName=\"[^\"]*\"/android:versionName=\"$VERSION_NAME\"/" \
    -e "s/android:targetSdkVersion=\"[0-9]*\"/android:targetSdkVersion=\"$TARGET_SDK\"/" \
    "$ROOT/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
grep -q "targetSdkVersion=\"$TARGET_SDK\"" "$OUT/AndroidManifest.xml"

# notification sound: a copy of the app's own adhan clip, used by the
# notification channel. The original asset is untouched.
mkdir -p "$ROOT/res/raw"
cp "$REPO/assets/audio/adhan.mp3" "$ROOT/res/raw/adhan.mp3"

# --- 2. resources + proto manifest ----------------------------------------
"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res.zip"
"$BT/aapt2" link \
  --proto-format \
  -o "$OUT/base-proto.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  -A "$OUT/assets" \
  --java "$OUT/gen" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

# --- 3. unpack the proto APK into the bundle layout ------------------------
mkdir -p "$OUT/proto"
( cd "$OUT/proto" && unzip -q -o "$OUT/base-proto.apk" )
cp "$OUT/proto/AndroidManifest.xml" "$BUNDLE/base/manifest/AndroidManifest.xml"
cp "$OUT/proto/resources.pb" "$BUNDLE/base/resources.pb"
cp -R "$OUT/proto/res" "$BUNDLE/base/res"
if [ -d "$OUT/proto/assets" ]; then
  cp -R "$OUT/proto/assets" "$BUNDLE/base/assets"
fi

# --- 4. java -> dex --------------------------------------------------------
javac -encoding UTF-8 -source 1.8 -target 1.8 \
  -bootclasspath "$ANDROID_JAR" -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" \
  $(find "$OUT/gen" "$ROOT/src" -name '*.java')

"$BT/d8" --lib "$ANDROID_JAR" --min-api "$MIN_SDK" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/dex/classes.dex" "$BUNDLE/base/dex/classes.dex"

# --- 5. BundleConfig.pb ----------------------------------------------------
python3 - "$BUNDLE/BundleConfig.pb" <<'PY'
import sys
# BundleConfig { bundletool { version: "1.17.2" } } - field 1 is the Bundletool
# message, and inside it the version string is field 2.
version = b"1.17.2"
inner = b"\x12" + bytes([len(version)]) + version
open(sys.argv[1], "wb").write(b"\x0a" + bytes([len(inner)]) + inner)
PY

# --- 6. pack + sign -------------------------------------------------------
AAB="$OUT/sakinah-$VERSION_NAME.aab"
( cd "$BUNDLE" && zip -q -X -D -r "$AAB" . )

RELEASE_KEYSTORE="${SAKINAH_AAB_KEYSTORE:-$HOME/keys/sakinah-upload.jks}"
RELEASE_PASS_FILE="${SAKINAH_AAB_PASS_FILE:-$HOME/keys/sakinah-upload.pass}"
RELEASE_ALIAS="${SAKINAH_AAB_KEY_ALIAS:-sakinah}"

if [ ! -f "$RELEASE_KEYSTORE" ] || [ ! -f "$RELEASE_PASS_FILE" ]; then
  echo "warning: upload keystore or password file not found; leaving the bundle unsigned" >&2
  echo "unsigned: $AAB"
  exit 0
fi

KS_PASS="$(cat "$RELEASE_PASS_FILE")"
jarsigner \
  -keystore "$RELEASE_KEYSTORE" -storetype PKCS12 \
  -storepass "$KS_PASS" -keypass "$KS_PASS" \
  -sigalg SHA256withRSA -digestalg SHA-256 \
  "$AAB" "$RELEASE_ALIAS"
unset KS_PASS

jarsigner -verify "$AAB" || true
keytool -list -v -keystore "$RELEASE_KEYSTORE" -storepass "$(cat "$RELEASE_PASS_FILE")" \
  | grep -E "Alias name|SHA256:" | head -4

echo
echo "built: $AAB"
ls -lh "$AAB"
