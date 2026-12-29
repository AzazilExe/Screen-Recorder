#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
BT="${BT:-$ANDROID_HOME/build-tools/35.0.0}"
JAR="${JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
export PATH="$BT:$PATH"
version=$(python3 -c 'import xml.etree.ElementTree as ET; print(ET.parse("AndroidManifest.xml").getroot().get("{http://schemas.android.com/apk/res/android}versionName"))')
[[ "$version" =~ ^[a-zA-Z0-9._-]+$ ]]
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/classes" "$out/gen" dist
aapt2 compile --dir res -o "$out/res.zip"
aapt2 link -I "$JAR" --manifest AndroidManifest.xml --java "$out/gen" -o "$out/base.apk" "$out/res.zip"
java -m jdk.compiler/com.sun.tools.javac.Main -source 11 -target 11 -encoding UTF-8 -cp "$JAR" -d "$out/classes" src/*.java "$out"/gen/com/screenrecorder/R.java
mapfile -t classes < <(find "$out/classes" -name '*.class' | sort)
d8 --min-api 30 --lib "$JAR" --output "$out" "${classes[@]}"
python3 package_apk.py "$out"
zipalign -f 4 "$out/unsigned.apk" "$out/aligned.apk"
if [[ -n "${KEYSTORE_BASE64:-}${STORE_PASSWORD:-}${KEY_ALIAS:-}${KEY_PASSWORD:-}" ]]; then
  : "${KEYSTORE_BASE64:?}" "${STORE_PASSWORD:?}" "${KEY_ALIAS:?}"
  export KEY_PASSWORD="${KEY_PASSWORD:-$STORE_PASSWORD}"
  printf '%s' "$KEYSTORE_BASE64" | base64 --decode > "$out/key.jks"
else
  echo 'Test build with a temporary signing key.'
  export STORE_PASSWORD=android KEY_PASSWORD=android KEY_ALIAS=recorder
  keytool -genkeypair -keystore "$out/key.jks" -storepass:env STORE_PASSWORD -keypass:env KEY_PASSWORD -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname CN=ScreenRecorder
fi
apk="dist/Screen-Recorder_${version}.apk"
apksigner sign --ks "$out/key.jks" --ks-key-alias "$KEY_ALIAS" --ks-pass env:STORE_PASSWORD --key-pass env:KEY_PASSWORD \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false \
  --out "$apk" "$out/aligned.apk"
apksigner verify --verbose --print-certs "$apk"
zipalign -c 4 "$apk"
aapt2 dump badging "$apk" > "$out/badging"
grep -F "package: name='com.screenrecorder'" "$out/badging"
grep -F "application-icon-160:'.xml'" "$out/badging"
ls -l "$apk"
