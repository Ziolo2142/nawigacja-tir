#!/usr/bin/env bash
# Buduje podpisany APK bez Gradle/Android Studio.
# Wymaga: JDK 17 oraz Android SDK (platforms;android-35, build-tools;35.0.0).
# Ustaw ANDROID_SDK_ROOT, jeśli SDK nie ma w ~/workspace/.android-build/sdk.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK_ROOT:-$HOME/workspace/.android-build/sdk}"
BT="$SDK/build-tools/35.0.0"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
OUT="build"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

if [ ! -f assets/splash.jpg ] && [ -f assets/splash.jpg.b64 ]; then
  base64 -d assets/splash.jpg.b64 > assets/splash.jpg
fi
if [ ! -f assets/engine.mp3 ] && [ -f assets/engine.mp3.b64 ]; then
  base64 -d assets/engine.mp3.b64 > assets/engine.mp3
fi

# 1. Zasoby
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml -A assets --java "$OUT/gen" "$OUT/res.zip"

# 2. Kod Java -> .class -> classes.dex
find src "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

# 3. Dodaj dex do APK, wyrównaj i podpisz
cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

if [ ! -f "$OUT/debug.keystore" ]; then
  keytool -genkeypair -keystore "$OUT/debug.keystore" -storepass android \
    -keypass android -alias tirnavi -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Nawigacja TIR, O=Jakub, C=PL"
fi
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android \
  --key-pass pass:android --out Nawigacja-TIR.apk "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose Nawigacja-TIR.apk
echo "Gotowe: $(pwd)/Nawigacja-TIR.apk"
