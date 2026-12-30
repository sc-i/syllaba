#!/usr/bin/env python3
"""Build and validate the self-contained Pages site from the repository root."""
from html.parser import HTMLParser
from pathlib import Path
import re
import shutil
import sys
from history import render
from release import GitHub
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / 'site'
OUT = ROOT / 'build' / 'pages'
FILES = ('index.html', 'style.css', 'app.js')

class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids, self.links = set(), []
    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if 'id' in attrs:
            if attrs['id'] in self.ids:
                raise ValueError('duplicate id: ' + attrs['id'])
            self.ids.add(attrs['id'])
        for name in ('href', 'src', 'srcset'):
            if name in attrs:
                self.links.append(attrs[name])

def main():
    version = (ROOT / 'VERSION').read_text(encoding='utf-8').strip()
    if not re.fullmatch(r'\d+\.\d+\.\d+', version):
        raise ValueError('VERSION must be a plain semantic version')
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)
    releases = list(GitHub().pages('releases')) if sys.argv[1:] == ['--releases'] else []
    latest, history = render(releases)
    files = {a['name'] for r in releases if r['tag_name'] == 'v' + latest and not r['draft'] and not r['prerelease']
             for a in r['assets'] if a['state'] == 'uploaded'}
    catalog = (ROOT / 'app/src/main/java/ru/stormcage/syllaba/ModelCatalog.java').read_text(encoding='utf-8')
    packs = re.findall(r'new Languages\.Pack\(.*?, "([^"]+)"\)', catalog)
    builtin = next(p for p in packs if p == 'en,ru,uk')
    codes = {re.split('[-_]', c)[0] for p in packs for c in p.split(',')} - set(builtin.split(','))
    if not codes or any(not re.fullmatch('[a-z]{2,3}', code) for code in codes):
        raise ValueError('Invalid language catalog')
    links = {'__APK__': f'Syllaba-{latest}.apk', '__LINUX__': f'syllaba-{latest}-linux-x86_64.tar.gz',
             '__MAC__': f'syllaba-{latest}-macos-arm64.tar.gz'}
    for name in FILES:
        data = (SITE / name).read_text(encoding='utf-8').replace('__VERSION__', version)
        for placeholder, asset in links.items():
            target = f'https://github.com/sc-i/syllaba/releases/download/v{latest}/{asset}' if asset in files else '#releases'
            data = data.replace(placeholder, target)
        data = data.replace('__PACKS__', ','.join(sorted(codes)))
        data = data.replace('__SIGN_RU__', '· Тестовая подпись Android Debug' if latest == '0.11.0' else '')
        data = data.replace('__SIGN_EN__', '· Test signature (Android Debug)' if latest == '0.11.0' else '')
        data = data.replace('__LATEST__', ' ' + latest if latest else '').replace('__HISTORY__', history)
        (OUT / name).write_text(data, encoding='utf-8')
    parser = Links()
    parser.feed((OUT / 'index.html').read_text(encoding='utf-8'))
    for link in parser.links:
        parsed = urlparse(link)
        if parsed.query or parsed.params or parsed.netloc and not parsed.scheme:
            raise ValueError('invalid link')
        if parsed.scheme:
            if re.fullmatch(r'https://github\.com/sc-i/syllaba/releases/(?:tag/v[0-9]+\.[0-9]+\.[0-9]+|download/v[0-9]+\.[0-9]+\.[0-9]+/(?:SHA256SUMS|Syllaba-[0-9.]+\.apk|syllaba-[0-9.]+-(?:linux-x86_64|macos-arm64)\.tar\.gz))', link):
                continue
            if parsed.scheme != 'https' or parsed.netloc != 'github.com' or parsed.path not in ('/sc-i/syllaba','/sc-i/syllaba/releases','/sc-i/syllaba/blob/main/NOTICE.md','/sc-i/syllaba/blob/main/README.md'):
                raise ValueError('unexpected external link: ' + link)
        elif link.startswith('#'):
            if link[1:] not in parser.ids:
                raise ValueError('missing anchor: ' + link)
        elif link.startswith('/') or '..' in Path(link).parts or not (OUT / link).is_file():
            raise ValueError('invalid relative path: ' + link)
    if set(p.name for p in OUT.iterdir()) != set(FILES):
        raise ValueError('unexpected output files')
    print(f'Pages {version}: {len(FILES)} files and {len(parser.links)} links validated for /syllaba/')

if __name__ == '__main__':
    main()
