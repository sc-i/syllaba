import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'scripts'))
import json
from verify_apk import UPDATE_CERT_SHA256, check_update_certificate, check_signer, compare, verify_receipt, digest
from inspect_dist import scan


class Verify(unittest.TestCase):
    def test_update_channel(self):
        check_update_certificate(UPDATE_CERT_SHA256)
        with self.assertRaises(ValueError):
            check_update_certificate('a'*64)

    def test_cert_policy(self):
        report = 'Verified using v2 scheme (APK Signature Scheme v2): true\nVerified using v3 scheme (APK Signature Scheme v3): true\nSigner #1 certificate SHA-256 digest: ' + 'c'*64
        check_signer(report, 'c'*64)
        for data in [report.replace('v2 scheme','v1 scheme'), report.replace('v3 scheme','v4 scheme'),report.replace('true','false'), report.replace('c'*64,'d'*64), report+'\n'+report]:
            with self.assertRaises(ValueError):
                check_signer(data, 'c'*64)

    def test_receipt(self):
        with tempfile.TemporaryDirectory() as td:
            a,r=Path(td)/'unsigned',Path(td)/'receipt'
            a.write_bytes(b'synthetic payload')
            record=dict(commit='b'*40, package='ru.stormcage.syllaba', version='0.11.0',
                        version_code=21, installable=False, signing_eligible=True, unsigned_sha256=digest(a))
            r.write_text(json.dumps(record))
            def verify(h):
                verify_receipt(r,a,'b'*40,'0.11.0',21,h)
            verify(digest(r))
            with self.assertRaises(ValueError): verify('f'*64)
            for k,value in [('signing_eligible',False),('commit','e'*40),('version_code',20),('unsigned_sha256','2'*64)]:
                r.write_text(json.dumps({**record,k:value}))
                with self.assertRaises(ValueError): verify(digest(r))

    def test_content_binding(self):
        with tempfile.TemporaryDirectory() as td:
            a, b = Path(td)/'a', Path(td)/'b'
            for path in (a, b):
                with zipfile.ZipFile(path, 'w') as archive:
                    archive.writestr('classes.dex', b'test')
            compare(a,b)
            for name in ('classes.dex','another.dex'):
                with zipfile.ZipFile(b,'w') as archive:
                    archive.writestr(name,b'other')
                with self.assertRaises(ValueError):
                    compare(a,b)

    def test_reject_media(self):
        with self.assertRaises(ValueError):
            scan('demo',b'RIFF'+bytes(8))


if __name__ == '__main__':
    unittest.main()
