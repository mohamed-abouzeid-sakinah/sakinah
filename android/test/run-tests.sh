#!/usr/bin/env bash
# Runs the wrapper's alarm/notification tests on the JVM with Robolectric, so
# the Android framework paths can be checked without a device or emulator.
#
# Needs: JDK 11+, Maven, ANDROID_HOME with one platform installed, and the
# generated R.java from a normal build (run build-apk.sh once first).
set -euo pipefail

TESTDIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID="$(cd "$TESTDIR/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/android-sdk}"
AJ="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"

DEPS="$ANDROID/build-test-deps"
AARS="$ANDROID/build-test-aar"
OUT="$ANDROID/build-test-classes"
mkdir -p "$DEPS"
( cd "$TESTDIR" && mvn -q -B -U dependency:copy-dependencies -DoutputDirectory="$DEPS" )

rm -rf "$AARS"; mkdir -p "$AARS"
for f in "$DEPS"/*.aar; do
  [ -e "$f" ] || continue
  d="$AARS/$(basename "$f" .aar)"; mkdir -p "$d"
  unzip -q -o "$f" classes.jar -d "$d"
done

CP="$(ls "$DEPS"/*.jar | tr '\n' ':')$(ls "$AARS"/*/classes.jar 2>/dev/null | tr '\n' ':')$AJ"

rm -rf "$OUT"; mkdir -p "$OUT"
javac -encoding UTF-8 -nowarn -d "$OUT" -cp "$CP" \
  $(find "$ANDROID/src" -name '*.java') \
  "$ANDROID/build/gen/com/sakinah/quran/R.java" \
  $(find "$TESTDIR/java" -name '*.java')

java -cp "$OUT:$CP" org.junit.runner.JUnitCore \
  com.sakinah.quran.PrayerNotificationTest \
  com.sakinah.quran.GeolocationTest
