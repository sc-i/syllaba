"""Local post-signing verification. This program never takes a private key."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import zipfile
from inspect_dist import inspect
from release import digest, require, validate


def compare(unsigned, signed):
    with zipfile.ZipFile(unsigned) as source, zipfile.ZipFile(signed) as result:
        require(source.namelist() == result.namelist() and len(set(result.namelist())) == len(result.namelist()),
                'Changed APK entry list. Use v2/v3 without v1.')
        for name in source.namelist():
            require(source.read(name) == result.read(name), 'Payload mismatch: ' + name)


# Keep updates installable over the first public build. Changing the signing
# identity requires an explicit migration plan, even when the new APK verifies.
UPDATE_CERT_SHA256 = "c9e639f461f58c03f21c14ae641cd17348795aa5d5a45530a3508f69db229105"


def check_update_certificate(fingerprint):
    require(fingerprint.replace(':', '').lower() == UPDATE_CERT_SHA256,
            "The signer must match the published Android update channel")


def check_signer(report, fingerprint):
    valid = re.findall(r'^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$', report, re.M)
    expect = fingerprint.replace(':', '').lower()
    require(re.fullmatch('[a-f0-9]{64}', expect) and [s.lower() for s in valid] == [expect],
            'Unexpected signing certificate')
    for v in (2,3):
        require(re.findall(rf'^Verified using v{v} scheme .*: (true|false)$', report, re.M)==['true'], 'Missing v2/v3 signature')
    require(not re.search(r'^Verified using v[14] scheme .*: true$', report, re.M), 'Unexpected v1 or v4')


def verify_receipt(path, unsigned, commit, version, code, checksum):
    require(re.fullmatch('[0-9a-f]{40}',commit) and re.fullmatch('[0-9a-f]{64}',checksum)
            and digest(path)==checksum, 'Untrusted receipt or commit')
    receipt=json.loads(path.read_bytes())
    require(receipt == dict(commit=commit, package='ru.stormcage.syllaba', version=version,
                            version_code=code, installable=False, signing_eligible=True, unsigned_sha256=digest(unsigned))
            and receipt['signing_eligible'] is True and receipt['installable'] is False,
            'Untrusted input. Check eligibility, release commit and unsigned APK hash.')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('receipt', type=Path)
    parser.add_argument('unsigned', type=Path)
    parser.add_argument('signed', type=Path)
    parser.add_argument('--cert-sha256', required=True)
    parser.add_argument('--commit', required=True)
    parser.add_argument('--receipt-sha256', required=True)
    parser.add_argument('--publish', action='store_true', help='Complete an existing checked draft after local verification')
    a = parser.parse_args()
    version, code = validate()
    # The protected build issued the receipt. Verification happens offline, outside Actions.
    require(not os.environ.get('GITHUB_ACTIONS'), 'Verify signed output locally')
    require(all(p.is_file() and not p.is_symlink() for p in (a.receipt,a.unsigned,a.signed)), 'Use regular files')
    verify_receipt(a.receipt,a.unsigned,a.commit,version,code,a.receipt_sha256)
    signed_hash = digest(a.signed)
    bt = Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0'
    inspect(a.unsigned)
    inspect(a.signed)
    compare(a.unsigned, a.signed)
    subprocess.run([bt/'zipalign', '-P', '16', '-c', '4', a.signed], check=True)
    report = subprocess.check_output([bt/'apksigner', 'verify', '--verbose', '--print-certs', a.signed], text=True)
    check_signer(report, a.cert_sha256)
    if a.publish:
        check_update_certificate(a.cert_sha256)
    info = subprocess.check_output([bt/'aapt2','dump','badging',a.signed], text=True)
    require(f"package: name='ru.stormcage.syllaba' versionCode='{code}' versionName='{version}'" in info,
            'Wrong app or version')
    output = Path('build/signed')/f'syllaba-{version}-android.apk'
    output.parent.mkdir(exist_ok=True, parents=True)
    with output.open('xb') as f, a.signed.open('rb') as original:
        shutil.copyfileobj(original, f)
    sha = hashlib.sha256(output.read_bytes()).hexdigest()
    require(sha==signed_hash, 'Signed APK changed')
    with output.with_suffix('.apk.sha256').open('x') as sums:
        sums.write(f'{sha}  {output.name}\n')
    print(sha, output.name)
    if a.publish:
        finish(version, a.commit, a.receipt_sha256, output, sha)


def finish(version, commit, receipt_hash, signed, signed_hash):
    from tempfile import TemporaryDirectory
    from release import ASSETS, GitHub, REPO, git, prepare, reconcile
    tag = 'v' + version
    api = GitHub()
    require(git('rev-parse', 'HEAD') == commit and api.tag(tag) == commit, 'Wrong tag or checkout')
    draft = api.find(tag)
    require(draft and draft['draft'] and not draft['prerelease'] and
            f'<!-- syllaba {commit} -->' in (draft.get('body') or ''), 'Expected managed stable draft')
    with TemporaryDirectory() as tmp:
        directory = Path(tmp)
        for suffix in ASSETS:
            name = f'syllaba-{version}-{suffix}'
            subprocess.run(['gh', 'release', 'download', tag, '--repo', REPO, '--pattern', name,
                            '--dir', tmp], check=True)
        files = prepare(directory, version, commit)
        require(digest(files[-2]) == receipt_hash, 'Receipt changed')
        apk = directory / f'Syllaba-{version}.apk'
        shutil.copyfile(signed, apk)
        require(digest(apk) == signed_hash, 'APK changed')
        files[-1].write_text(f'{signed_hash}  {apk.name}\n' + files[-1].read_text(), newline='\n')
        reconcile(api, version, commit, [*files[:-1], apk, files[-1]], '', draft_id=draft['id'])
    subprocess.run(['gh', 'workflow', 'run', 'check.yml', '--repo', REPO, '--ref', 'main'], check=True)


if __name__ == '__main__':
    main()
