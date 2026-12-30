#!/usr/bin/env bash
# Android 8+ only. Keep the 32-bit no_std engine, use one NDK for all four ABIs.
set -euo pipefail
export RUSTFLAGS="--remap-path-prefix=$PWD=."
export CARGO_PROFILE_RELEASE_STRIP=symbols
cd "$(dirname "$0")/.."
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK r28c}"
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$PWD/build/rust}"
t="$PWD/vendor/tinyasr"
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p build/modern
# Keep API 26 libraries out of the API 15 build, including failed or interrupted builds.
printf 'Build incomplete\n' >build/modern/libraries.sha256
for abi in arm64-v8a x86_64 armeabi-v7a x86; do
    rust=()
    cflags=()
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android; clang=$target ;;
        x86_64) target=x86_64-linux-android; clang=$target ;;
        armeabi-v7a)
            target=armv7-linux-androideabi
            clang=armv7a-linux-androideabi
            rust+=(--no-default-features)
            cflags+=(-DSYLLABA_NO_STD -mfpu=vfpv3-d16)
            ;;
        x86)
            target=i686-linux-android
            clang=$target
            rust+=(--no-default-features)
            cflags+=(-DSYLLABA_NO_STD)
            ;;
    esac
    flags="$RUSTFLAGS"
    if [[ "$abi" == armeabi-v7a ]]; then flags+=" -C target-feature=+neon"; fi
    RUSTFLAGS="$flags" cargo build --locked --offline --manifest-path "$t/Cargo.toml" --release \
        --features c-api "${rust[@]}" --target "$target"
    dest="build/modern/lib/$abi"
    mkdir -p "$dest"
    bash scripts/signal.sh "$CARGO_TARGET_DIR/$target/signal.o" "$target"
    "$bin/${clang}26-clang" "${cflags[@]}" -shared -std=c11 -ffile-prefix-map="$PWD"=. -Wall -Wextra -Werror -fPIC -O3 \
        -fstack-protector-strong -fvisibility=hidden -I"$t/include" \
        core/syllaba.c core/jni.c "$CARGO_TARGET_DIR/$target/signal.o" "$CARGO_TARGET_DIR/$target/release/libtinyasr.a" \
        -Wl,--exclude-libs,ALL,-soname,libsyllaba.so,-z,defs,-z,max-page-size=16384,--gc-sections,-s \
        -Wl,-z,relro,-z,now,-z,noexecstack -llog -ldl -lm -o "$dest/libsyllaba.so"
    "$bin/llvm-readelf" --program-headers --wide "$dest/libsyllaba.so" \
        | awk '$1=="LOAD"{n++; if($NF!="0x4000") bad++} END{exit(!n || bad)}'
    sha256sum "$dest/libsyllaba.so"
done
(cd build/modern && sha256sum lib/{arm64-v8a,x86_64,armeabi-v7a,x86}/libsyllaba.so >libraries.sha256)
