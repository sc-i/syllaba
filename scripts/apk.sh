#!/usr/bin/env bash
# Produces unsigned input to an external signing process. No keystore access.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:?Use Android SDK 35}"
export PATH="$sdk/build-tools/35.0.0:$PATH"
jar="$sdk/platforms/android-35/android.jar"
src=app/src/main
native=build/modern
dest=build/Syllaba-unsigned.apk
python3 scripts/release.py validate
bash scripts/assets.sh
cp "${ANDROID_NDK_HOME:?Use NDK r28c}/toolchains/llvm/prebuilt/linux-x86_64/NOTICE" build/assets/LLVM-NOTICE.txt
(cd "$native" && sha256sum -c libraries.sha256)
tmp=$(mktemp -d build/android.XXXXXXXX)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp"/{classes,gen,dex}
aapt2 compile --dir "$src/res" -o "$tmp/res.zip"
aapt2 link -I "$jar" --manifest "$src/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 \
  --java "$tmp/gen" "$tmp/res.zip" -A build/assets -o "$tmp/base.apk"
mapfile -d '' -t java_files < <(find "$src/java" "$tmp/gen" -name '*.java' -print0)
javac -g:none --release 17 -encoding UTF-8 -cp "$jar" -d "$tmp/classes" "${java_files[@]}"
jar cf "$tmp/classes.jar" -C "$tmp/classes" .
d8 --release --min-api 26 --lib "$jar" --output "$tmp/dex" "$tmp/classes.jar"
libs=()
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  lib=lib/$abi/libsyllaba.so
  for method in beginFile appendFile refineBeam refineUntil refineQuiet; do
    LC_ALL=C grep -aFq "Java_ru_stormcage_syllaba_Native_$method" "$native/$lib"
  done
  libs+=(-C "$native" "$lib")
done
jar --update --file "$tmp/base.apk" --no-manifest --no-compress "${libs[@]}" -C "$tmp/dex" classes.dex
# Repack with a fixed timestamp, no host attributes or build-tool ZIP comments.
python3 - "$tmp" <<'PYZIP'
import sys, zipfile
from pathlib import Path
root = Path(sys.argv[1])
with zipfile.ZipFile(root/'base.apk') as src, zipfile.ZipFile(root/'clean.apk','w') as dst:
    for old in sorted(src.infolist(), key=lambda e:e.filename):
        if old.is_dir():
            continue
        entry = zipfile.ZipInfo(old.filename)
        entry.compress_type = old.compress_type
        entry.create_system = 0
        entry.external_attr = 0x20
        dst.writestr(entry,src.read(old))
PYZIP
zipalign -P 16 -f 4 "$tmp/clean.apk" "$tmp/unsigned.apk"
zipalign -P 16 -c 4 "$tmp/unsigned.apk"
mv "$tmp/unsigned.apk" "$dest"
sha256sum "$dest"
