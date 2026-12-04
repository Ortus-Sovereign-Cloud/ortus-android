#!/usr/bin/env bash
# Everything that can be checked on this machine: the shared kit (any
# JVM), the texts in eight languages, and, with the Android SDK here, the
# app's build. The emulator tests run in CI.
set -euo pipefail
cd "$(dirname "$0")/.."
for script in ci/*.sh; do bash -n "$script"; done
for lang in pl uk de fr ar es it; do
  # The texts from the iOS catalogs, and Android's own (strings_android.xml).
  for file in strings strings_android; do
    diff <(grep -o '<[a-z]* name="[^"]*"' "app/src/main/res/values/$file.xml" | sort) <(grep -o '<[a-z]* name="[^"]*"' "app/src/main/res/values-$lang/$file.xml" | sort) > /dev/null \
      || { echo "check: $lang texts ($file.xml) differ from en" >&2; exit 1; }
  done
done
# Android's own texts never repeat one from iOS (the build refuses two).
dup="$(grep -ho 'name="[^"]*"' app/src/main/res/values/strings.xml app/src/main/res/values/strings_android.xml | sort | uniq -d)"
[ -z "$dup" ] || { echo "check: texts in both strings.xml and strings_android.xml: $dup" >&2; exit 1; }
# The Play listing in every language, within Play's limits.
for lang in en pl uk de fr ar es it; do
  for f in title:30 short_description:80 full_description:4000; do
    file="store/android/listing/$lang/${f%%:*}.txt"
    [ -s "$file" ] || { echo "check: $file is missing" >&2; exit 1; }
    [ "$(tr -d '\n' < "$file" | wc -m)" -le "${f##*:}" ] || { echo "check: $file is over ${f##*:} characters" >&2; exit 1; }
  done
done
# Dependencies are Apache-2.0 or MIT (AndroidX, Kotlin, kotlinx, OkHttp,
# ZXing core: reviewed 2026-11-21, Apache-2.0, pure Java, no native code;
# UnifiedPush connector 2.5.0: reviewed 2026-11-22, Apache-2.0, needs only
# kotlin-stdlib; WebRTC (io.github.webrtc-sdk) 150.7871.04: BSD-3-Clause,
# allowed by the owner 2026-11-22 for native calls, no dependencies);
# a new one needs a licence review.
deps="$(grep -ho '"[a-z][a-zA-Z0-9.-]*:[a-zA-Z0-9.-]*:\?[^"]*"' kit/build.gradle.kts app/build.gradle.kts | tr -d '"' | cut -d: -f1 | sort -u)"
for group in $deps; do
  case "$group" in
    androidx.*|org.jetbrains.kotlinx|com.squareup.okhttp3|com.google.zxing|org.unifiedpush.android|io.github.webrtc-sdk|net.java.dev.jna) ;;
    *) echo "check: $group needs a licence review" >&2; exit 1 ;;
  esac
done
./gradlew :kit:test -q
if [ -n "${ANDROID_HOME:-}" ]; then
  # The end-to-end library the app builds with (Rust: cargo and cargo-ndk).
  ci/e2e-lib.sh
  ./gradlew :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest -q
  # Every library the app ships, with its licence, kept current.
  python3 tools/licences.py > build/LICENSES.md
  cmp -s build/LICENSES.md LICENSES.md || { diff -u LICENSES.md build/LICENSES.md >&2 || true; echo "check: LICENSES.md is stale: python3 tools/licences.py > LICENSES.md" >&2; exit 1; }
else
  echo "check: no Android SDK here; the app, its licence list and its emulator tests run in CI"
fi
echo "all checks passed"
