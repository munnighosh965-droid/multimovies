#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_JAR="${ANDROID_JAR:-$HOME/android-sdk/platforms/android-35/android.jar}"
if [ ! -f "$ANDROID_JAR" ]; then
    echo "android.jar not found at $ANDROID_JAR" >&2
    exit 1
fi

BUILD=build
OUT=MultiMovies-3D-v3.43.apk

rm -rf "$BUILD"
mkdir -p "$BUILD/compiled" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "[1/6] generating icons"
python3 tools/make_icons.py

echo "[2/6] compiling resources"
aapt2 compile --dir res -o "$BUILD/compiled/res.zip"

echo "[3/6] linking resources"
AAPT_ASSET_ARGS=()
if [ -d assets ]; then
    AAPT_ASSET_ARGS=(-A assets)
fi
aapt2 link -o "$BUILD/base.apk" \
    -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml \
    -R "$BUILD/compiled/res.zip" \
    "${AAPT_ASSET_ARGS[@]}" \
    --java "$BUILD/gen" \
    --min-sdk-version 21 \
    --target-sdk-version 29 \
    --auto-add-overlay

echo "[4/6] compiling java"
find src "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac --release 8 -Xlint:-options \
    -classpath "$ANDROID_JAR" \
    -d "$BUILD/classes" \
    @"$BUILD/sources.txt"

echo "[5/6] dexing"
d8 --release --min-api 21 --lib "$ANDROID_JAR" \
    --output "$BUILD/dex" \
    $(find "$BUILD/classes" -name '*.class')

cp "$BUILD/dex/classes.dex" "$BUILD/classes.dex"
(cd "$BUILD" && zip -q -9 base.apk classes.dex)

echo "[6/6] signing"
if [ ! -f release.keystore ]; then
    keytool -genkeypair \
        -keystore release.keystore \
        -alias multimovies \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass multimovies -keypass multimovies \
        -dname "CN=MultiMovies, OU=Mobile, O=MultiMovies, L=NA, ST=NA, C=US"
fi

apksigner sign \
    --ks release.keystore \
    --ks-pass pass:multimovies \
    --key-pass pass:multimovies \
    --out "$OUT" \
    "$BUILD/base.apk"

apksigner verify --print-certs "$OUT"
BADGING="$(aapt2 dump badging "$OUT" || true)"
printf '%s\n' "$BADGING" | head -5
ls -lh "$OUT"
