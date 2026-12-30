#!/usr/bin/env bash
# Build the bundled C client and model directory without an Android SDK.
set -euo pipefail
export RUSTFLAGS="--remap-path-prefix=$PWD=."
export CARGO_PROFILE_RELEASE_STRIP=symbols
cd "$(dirname "$0")/.."
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$PWD/build/rust}"
t="$PWD/vendor/tinyasr"
mkdir -p build/models
bash scripts/assets.sh
cargo build --manifest-path "$t/Cargo.toml" --locked --release --features c-api --offline
libs=(-lm -lpthread)
case "$(uname -s)" in
  Linux) libs+=(-ldl) ;;
  Darwin) libs+=(-framework Security -framework CoreFoundation) ;;
  *) echo "Use a Linux or macOS build environment for this script" >&2; exit 2 ;;
esac
bash scripts/signal.sh "$CARGO_TARGET_DIR/host/signal.o"
"${CC:-cc}" -std=c11 -ffile-prefix-map="$PWD"=. -O2 -Wall -Wextra -Werror -I"$t/include" core/syllaba.c core/smoke.c "$CARGO_TARGET_DIR/host/signal.o" \
  "$CARGO_TARGET_DIR/release/libtinyasr.a" "${libs[@]}" -o build/smoke
for name in en-ru-uk.tzf silero_vad.onnx tinypar.tpar tinylid.bin; do
  gzip -dc "build/assets/$name.gz" > "build/models/$name.part"
  mv "build/models/$name.part" "build/models/$name"
done

strip build/smoke
