#!/usr/bin/env bash
# Builds a debug APK WITHOUT Gradle/Android Studio, using only command-line tools:
#   aapt, javac, kotlinc, dx (dalvik-exchange), zipalign, apksigner, keytool.
# Normal developers should use Android Studio / ./gradlew assembleDebug instead.
# Env: ANDROID_JAR (android.jar API 34 with resources), KOTLINC (path to kotlinc), DX (dx binary).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ANDROID_JAR="${ANDROID_JAR:?set ANDROID_JAR}"
KOTLINC="${KOTLINC:-kotlinc}"
DX="${DX:-dalvik-exchange}"
KOTLIN_STDLIB="${KOTLIN_STDLIB:-$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/../lib/kotlin-stdlib.jar}"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-0.1.0}"
OUT="$HERE/build-local"
APP="$HERE/app/src/main"
rm -rf "$OUT"; mkdir -p "$OUT"/{gen,rclasses,classes,dex}

# 1. manifest with package + sdk versions (Gradle injects these from app/build.gradle.kts)
sed -e 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android">#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.menopreview.app" android:versionCode="'"$VERSION_CODE"'" android:versionName="'"$VERSION_NAME"'">\n    <uses-sdk android:minSdkVersion="30" android:targetSdkVersion="34" />#' \
  "$APP/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"

# 2. resources + assets
aapt package -f -m -J "$OUT/gen" -M "$OUT/AndroidManifest.xml" -S "$APP/res" -A "$APP/assets" \
  -I "$ANDROID_JAR" -F "$OUT/unsigned.apk" --auto-add-overlay
javac -nowarn --release 8 -cp "$ANDROID_JAR" -d "$OUT/rclasses" $(find "$OUT/gen" -name '*.java') 2>&1 | grep -v -e '^warning' -e 'JAVA_' || true

# 3. Kotlin -> JVM classes (no invokedynamic: ART has no LambdaMetafactory)
# -Xjdk-release=1.8 limits the JDK API to Java 8, which Android (API 30+) fully provides.
if ! "$KOTLINC" -no-reflect -jvm-target 1.8 -Xjdk-release=1.8 -Xlambdas=class -Xsam-conversions=class -nowarn \
  -cp "$ANDROID_JAR:$OUT/rclasses" -d "$OUT/classes" $(find "$APP/java" -name '*.kt') > "$OUT/kotlinc.log" 2>&1; then
  grep -v JAVA_ "$OUT/kotlinc.log"; exit 1
fi
cp -r "$OUT/rclasses/." "$OUT/classes/"

# 4. dex (strip the stdlib's multi-release / module-info entries, dx cannot read them)
mkdir -p "$OUT/stdlib" && (cd "$OUT/stdlib" && unzip -q "$KOTLIN_STDLIB" -x 'META-INF/*')
"$DX" --dex --min-sdk-version=26 --output="$OUT/dex/classes.dex" "$OUT/classes" "$OUT/stdlib"

# 5. package, align, sign
(cd "$OUT/dex" && aapt add "$OUT/unsigned.apk" classes.dex >/dev/null)
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KS="${KEYSTORE:-$HERE/debug.keystore}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" 2>&1 | grep -v JAVA_ || true
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
  --out "$OUT/MenoPreview-debug.apk" "$OUT/aligned.apk"
apksigner verify --print-certs "$OUT/MenoPreview-debug.apk" | head -2
ls -la "$OUT/MenoPreview-debug.apk"
