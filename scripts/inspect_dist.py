"""Check the exact release payload before moving it between jobs."""
import gzip
import re
import sys
import tarfile
import zipfile
from pathlib import Path, PurePosixPath

MODELS = ('en-ru-uk.tzf', 'silero_vad.onnx', 'tinypar.tpar', 'tinylid.bin')
NOTICES = ('LICENSE', 'SILERO-LICENSE', 'APACHE-2.0.txt', 'NOTICE.md', 'LICENSE-EXCEPTION.md', 'RUST-COPYRIGHT.html')
CLI = ['build/smoke', 'desktop/syllaba.py', 'README.md', 'VERSION', *NOTICES,
       *['build/models/' + name for name in MODELS]]
ABIS = ('arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86')
PATHS = re.compile(rb'/(?:home|Users|mnt|private/var|tmp|var/tmp|__w|opt/hostedtoolcache)/[A-Za-z0-9._-]+/|[A-Za-z]:\\Users\\|/github/workspace/|/\.cargo/registry/')
CREDENTIAL = re.compile(rb'-----BEGIN (?:OPENSSH |RSA |EC |ENCRYPTED )?PRIVATE KEY-----|gh[pousr]_[A-Za-z0-9]{32,}|github_pat_[A-Za-z0-9_]{40,}|AKIA[A-Z0-9]{16}')


def check(ok, error):
    if not ok:
        raise ValueError(error)


def scan(name, data):
    check(not PATHS.search(data) and not CREDENTIAL.search(data), 'Sensitive content in '+name)
    check(not data.startswith((b'\xff\xd8', b'\x89PNG', b'RIFF', b'ID3')), 'Unexpected media: '+name)
    if name.endswith('.gz'):
        check(data[:10] == bytes.fromhex('1f8b08000000000000ff'), 'Unexpected gzip metadata')
        scan(name[:-3], gzip.decompress(data))


def inspect(path):
    if path.name.endswith('.tar.gz'):
        with tarfile.open(path, 'r:gz') as archive:
            members = archive.getmembers()
            check(sorted(m.name for m in members) == sorted('syllaba/'+n for n in CLI), 'Unexpected CLI files')
            for entry in members:
                check(entry.isfile() and entry.uid == entry.gid == entry.mtime == 0
                      and not entry.uname and not entry.gname and not entry.pax_headers, 'Tar metadata')
                scan(entry.name, archive.extractfile(entry).read())
    elif path.suffix == '.apk':
        with zipfile.ZipFile(path) as archive:
            names = archive.namelist()
            check(len(set(names)) == len(names) and not archive.comment, 'Duplicate or commented zip')
            expected = {'AndroidManifest.xml', 'classes.dex', 'resources.arsc', 'assets/LLVM-NOTICE.txt',
                        *('assets/'+n+'.gz' for n in MODELS), *('assets/'+n for n in NOTICES),
                        *('lib/'+abi+'/libsyllaba.so' for abi in ABIS)}
            check(expected <= set(names), 'Missing APK files')
            for entry in archive.infolist():
                n = entry.filename
                check(n in expected or re.fullmatch(r'res/[a-zA-Z0-9_/-]+\.xml', n), 'Unexpected APK file: '+n)
                check('..' not in PurePosixPath(n).parts and not entry.comment, 'Zip metadata')
                scan(n, archive.read(entry))
    else:
        raise ValueError('Unknown format')
    print(path.name, 'payload OK')


if __name__ == '__main__':
    for argument in sys.argv[1:]:
        inspect(Path(argument))
