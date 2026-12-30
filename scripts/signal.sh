#!/usr/bin/env bash
# Build the portable, allocator-free PCM stage for the same target as its C caller.
set -euo pipefail
export RUSTFLAGS="--remap-path-prefix=$PWD=."
export CARGO_PROFILE_RELEASE_STRIP=symbols
out=${1:?Specify the object path}

if [[ -n ${2:-} ]]; then set -- --target "$2"; else set --; fi
mkdir -p "$(dirname "$out")"
rustc --remap-path-prefix="$PWD"=. --edition 2024 --crate-name syllaba_signal --crate-type lib --emit=obj \
    -C opt-level=3 -C panic=abort -C relocation-model=pic "$@" core/signal.rs -o "$out"
