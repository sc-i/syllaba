"""Name, inspect and package only the tested outputs."""
from pathlib import Path
import gzip
import json
import os
import platform
import sys
import tarfile
from inspect_dist import CLI, inspect
from abi import verify
from release import DISTRIBUTION_APPROVED, digest, require, validate

version, code = validate()
out = Path('dist')
out.mkdir(exist_ok=True)
prefix = out / ('syllaba-' + version + '-')
kind, = sys.argv[1:]
if kind == 'android':
    apk = Path('build/Syllaba-unsigned.apk')
    inspect(apk)
    info = dict(version=version, version_code=code, package='ru.stormcage.syllaba',
                commit=os.environ['GITHUB_SHA'], unsigned_sha256=digest(apk), installable=False,
                signing_eligible=DISTRIBUTION_APPROVED)
    Path(str(prefix)+'android-input.json').write_text(json.dumps(info, indent=2, sort_keys=True)+'\n')
else:
    machine = {'linux-x86_64': ('Linux','x86_64'), 'macos-arm64': ('Darwin','arm64')}
    require(machine[kind] == (platform.system(), platform.machine()), 'Wrong runner architecture')
    result = Path(str(prefix)+kind+'.tar.gz')
    with result.open('wb') as stream, gzip.GzipFile(filename='',mode='wb',fileobj=stream,mtime=0) as zipped:
        with tarfile.open(fileobj=zipped, mode='w', format=tarfile.USTAR_FORMAT) as tar:
            for name in CLI:
                src = Path('vendor/tinyasr/LICENSE-EXCEPTION.md') if name=='LICENSE-EXCEPTION.md' else Path(name)
                if name == 'RUST-COPYRIGHT.html':
                    src = Path('build/assets') / name
                require(not src.is_symlink() and src.is_file(), name)
                header = tarfile.TarInfo('syllaba/'+name)
                header.mode = 0o755 if name == 'build/smoke' else 0o644
                header.size = src.stat().st_size
                with src.open('rb') as raw:
                    tar.addfile(header, raw)
    verify(result, kind)
