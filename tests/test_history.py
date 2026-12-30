import sys
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'scripts'))
from history import render


class History(unittest.TestCase):
    def test_only_stable_downloads(self):
        item = dict(tag_name='v0.11.0', draft=False, prerelease=False, body='<!-- hidden -->\n<script>bad</script>',
                    assets=[dict(name='Syllaba-0.11.0.apk', state='uploaded', browser_download_url='https://invalid.example')])
        version, html = render([dict(item, draft=True, tag_name='v3.0.0'), item,
                                dict(item, prerelease=True, tag_name='v2.0.0')])
        self.assertEqual(version, '0.11.0')
        self.assertIn('/download/v0.11.0/Syllaba-0.11.0.apk', html)
        self.assertIn('&lt;script&gt;', html)
        for bad in ('invalid.example', 'hidden', '<script>', '3.0.0', '2.0.0', 'linux-x86_64'):
            self.assertNotIn(bad, html)
