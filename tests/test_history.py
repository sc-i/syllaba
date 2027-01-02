import sys
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'scripts'))
from history import latest_download, render


class History(unittest.TestCase):
    def test_only_stable_downloads(self):
        item = dict(tag_name='v9.8.7', draft=False, prerelease=False, body='<!-- hidden -->\n<script>bad</script>',
                    assets=[dict(name='SHA256SUMS', state='uploaded'),
                            dict(name='Syllaba-9.8.7.apk', state='uploaded', browser_download_url='https://invalid.example')])
        version, html = render([dict(item, draft=True, tag_name='v3.0.0'), item,
                                dict(item, prerelease=True, tag_name='v2.0.0')])
        self.assertEqual(version, '9.8.7')
        self.assertIn('/download/v9.8.7/Syllaba-9.8.7.apk', html)
        self.assertIn('&lt;script&gt;', html)
        for bad in ('invalid.example', 'hidden', '<script>', '3.0.0', '2.0.0', 'linux-x86_64'):
            self.assertNotIn(bad, html)

    def test_mixed_speech_release(self):
        item = dict(tag_name='v0.13.0', draft=False, prerelease=False,
                    assets=[dict(name=n, state='uploaded') for n in ('SHA256SUMS', 'Syllaba-0.13.0.apk')])
        version, html = render([item])
        self.assertEqual(version, '0.13.0')
        self.assertIn('смешанной речи', html)
        self.assertIn('mixed-language speech', html)
        self.assertIn('Android Debug test certificate', html)
        self.assertIn('/download/v0.13.0/Syllaba-0.13.0.apk', html)

    def test_latest_available_per_platform(self):
        def release(v, *names):
            return dict(tag_name='v'+v, draft=False, prerelease=False,
                        assets=[dict(name=name, state='uploaded') for name in names])
        old = release('0.11.0', 'SHA256SUMS', 'Syllaba-0.11.0.apk', 'syllaba-0.11.0-linux-x86_64.tar.gz')
        new = release('0.12.0', 'SHA256SUMS', 'Syllaba-0.12.0.apk')
        missing = release('0.13.0', 'Syllaba-0.13.0.apk')
        missing['assets'].append(dict(name='SHA256SUMS', state='new'))
        items = [old, missing, new, dict(new, draft=True, tag_name='v2.0.0')]
        self.assertEqual(latest_download(items, 'Syllaba-{}.apk'),
                         ('0.12.0', 'https://github.com/sc-i/syllaba/releases/download/v0.12.0/Syllaba-0.12.0.apk'))
        self.assertEqual(latest_download(items, 'syllaba-{}-linux-x86_64.tar.gz')[0], '0.11.0')
        self.assertEqual(latest_download(items, 'syllaba-{}-macos-arm64.tar.gz'), ('', '#releases'))
        _, html = render(items)
        self.assertNotIn('Syllaba-0.13.0.apk', html)
        self.assertIn('Android Debug test certificate', html)
        self.assertIn('тестовым сертификатом Android Debug', html)
