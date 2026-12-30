#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/assets
python3 - <<'PY'
from pathlib import Path
import hashlib, shutil
root=Path('vendor/tinyasr/models')
names={'en-ru-uk.tzf.gz','silero_vad.onnx.gz','tinylid.bin.gz','tinypar.tpar.gz'}
for line in (root/'SHA256SUMS').read_text().splitlines():
    sha,name=line.split()
    names.remove(name)
    if hashlib.sha256((root/name).read_bytes()).hexdigest()!=sha:
        raise SystemExit('Model hash mismatch: '+name)
    shutil.copyfile(root/name, Path('build/assets')/name)
if names: raise SystemExit('Missing model checksum')
PY
cp "$(rustc --print sysroot)/share/doc/rust/COPYRIGHT-library.html" build/assets/RUST-COPYRIGHT.html
cp LICENSE SILERO-LICENSE APACHE-2.0.txt NOTICE.md vendor/tinyasr/LICENSE-EXCEPTION.md build/assets/
