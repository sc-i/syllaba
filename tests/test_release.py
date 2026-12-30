"""No network, no tags, no git changes."""
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'scripts'))
import release as r

SHA = 'a' * 40


class Fake:
    def __init__(self):
        self.target = self.release = None
        self.calls = []
        self.fail = False

    def tag(self, tag):
        return self.target

    def create_tag(self, tag, sha):
        if self.target is not None:
            raise AssertionError("Never recreate an existing tag")
        self.target = sha
        self.calls.append('tag')

    def find(self, tag):
        return self.release

    def draft(self, tag, sha, notes):
        self.calls.append('draft')
        self.release = dict(id=10, draft=True, body=notes, assets=[])
        return self.release

    def upload(self, tag, p):
        if self.fail and self.release['assets']:
            raise OSError('interrupted')
        self.calls.append(p.name)
        self.release['assets'].append(dict(name=p.name, state='uploaded', digest='sha256:'+r.digest(p)))

    def publish(self, release):
        self.calls.append('publish')
        release['draft'] = False


class Protocol(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        for suffix in r.ASSETS:
            data = dict(installable=False, signing_eligible=True, package='ru.stormcage.syllaba', commit=SHA, version='1.0.0', unsigned_sha256='0'*64)
            (root/('syllaba-1.0.0-'+suffix)).write_text(json.dumps(data))
        self.files = r.prepare(root, '1.0.0', SHA)
        self.api = Fake()

    def sync(self):
        r.reconcile(self.api,'1.0.0', SHA, self.files, 'notes')

    def test_wait_for_signature(self):
        for _ in range(2):
            r.reconcile(self.api, '1.0.0', SHA, self.files[:-1], 'notes', draft_only=True)
        self.assertTrue(self.api.release['draft'])
        self.assertNotIn('publish', self.api.calls)
        self.assertNotIn('SHA256SUMS', self.api.calls)
        self.sync()
        self.assertFalse(self.api.release['draft'])

    def test_repeat(self):
        self.sync()
        calls = self.api.calls[:]
        self.sync()
        self.assertEqual(self.api.calls, calls)
        self.assertEqual(calls, ['tag','draft',*(f.name for f in self.files),'publish'])

    def test_after_tag(self):
        self.api.target = SHA
        self.sync()
        self.assertEqual(self.api.calls[0], 'draft')

    def test_resume_partial(self):
        self.api.fail = True
        with self.assertRaises(OSError):
            self.sync()
        self.api.fail = False
        self.sync()
        self.assertEqual(self.api.calls.count(self.files[0].name),1)
        self.assertFalse(self.api.release['draft'])

    def test_conflict(self):
        self.api.target = 'b'*40
        with self.assertRaisesRegex(ValueError,'Conflicting tag'):
            self.sync()
        self.assertFalse(self.api.calls)

    def test_reject_different_draft(self):
        self.api.fail = True
        with self.assertRaises(OSError):
            self.sync()
        self.files[0].write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError, 'Different draft'):
            self.sync()

    def test_no_pr_release(self):
        with patch.dict('os.environ',{'GITHUB_EVENT_NAME':'pull_request'},clear=True):
            with self.assertRaisesRegex(ValueError,'Protected'):
                r.publish()

    def test_distribution_policy(self):
        import os
        import subprocess
        env = dict(os.environ, GITHUB_EVENT_NAME='push', GITHUB_REF='refs/heads/main',
                   GITHUB_REF_PROTECTED='true', GITHUB_REPOSITORY='sc-i/syllaba')
        def decision(**overrides):
            return subprocess.check_output([sys.executable, 'scripts/release.py', 'eligibility'],
                                           env=dict(env, **overrides), text=True).strip()
        self.assertEqual(decision(), 'approved=true')
        self.assertEqual(decision(GITHUB_EVENT_NAME='workflow_dispatch'), 'approved=true')
        for change in (dict(GITHUB_REF_PROTECTED='false'), dict(GITHUB_EVENT_NAME='pull_request'),
                       dict(GITHUB_REF='refs/heads/feature'), dict(GITHUB_REPOSITORY='fork/syllaba')):
            self.assertEqual(decision(**change), 'approved=false')

    def test_numeric(self):
        self.assertTrue(r.bump(('0.9.9',12),('0.10.0',13)))
        self.assertFalse(r.bump(('1.0.0',12),('1.0.0',12)))
        for v in ['v1.0.0','01.1.1','1.1','1.2.3-beta','0.2.1','1.0.0+build']:
            with self.assertRaises(ValueError):
                r.bump(('1.0.0',1),(v,2))
        with self.assertRaises(ValueError):
            r.bump(('1.0.0',1),('1.1.0',1))


if __name__ == '__main__':
    unittest.main()
