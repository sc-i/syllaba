"""Render published stable GitHub Releases without browser-side API calls."""
from html import escape
import re
from release import REPO, semver

BASE = f'https://github.com/{REPO}/releases'


def stable_releases(items):
    stable = [r for r in items if not r['draft'] and not r['prerelease']
              and re.fullmatch(r'v[0-9]+\.[0-9]+\.[0-9]+', r['tag_name'])]
    stable.sort(key=lambda r: semver(r['tag_name'][1:]), reverse=True)
    return stable


def downloadable(release):
    files = {a['name'] for a in release['assets'] if a['state'] == 'uploaded'}
    return files if 'SHA256SUMS' in files else set()


def latest_download(items, pattern):
    for release in stable_releases(items):
        version = release['tag_name'][1:]
        asset = pattern.format(version)
        if asset in downloadable(release):
            return version, f'{BASE}/download/v{version}/{asset}'
    return '', '#releases'


def render(items):
    stable = stable_releases(items)
    if not stable:
        return '', f'<a data-en="Releases on GitHub ↗" href="{BASE}">Релизы на GitHub ↗</a>'
    cards = []
    for r in stable:
        tag = r['tag_name']
        v = tag[1:]
        present = downloadable(r)
        files = [(f'Syllaba-{v}.apk', 'Android · APK'),
                 (f'syllaba-{v}-linux-x86_64.tar.gz', 'Linux · x86-64'),
                 (f'syllaba-{v}-macos-arm64.tar.gz', 'macOS · Apple Silicon'),
                 ('SHA256SUMS', 'SHA-256')]
        links = ''.join(f'<a href="{BASE}/download/{tag}/{name}">{label}</a>'
                        for name, label in files if name in present)
        text = re.sub(r'<!--.*?-->', '', r.get('body') or '', flags=re.S).strip()
        summary = escape(text.split('\n\n', 1)[0].strip()[:450])
        english = 'See the release notes on GitHub.'
        if v == '0.11.0':
            summary = 'Голосовая клавиатура и редактор для Android, расшифровка файлов для Linux и macOS. APK подписан тестовым сертификатом Android Debug.'
            english = 'Android voice keyboard and editor, plus file transcription for Linux and macOS. The APK uses an Android Debug test certificate.'
        elif v == '0.12.0':
            summary = 'На Android можно попробовать диктовку без микрофона и заменить слово голосом перед вставкой. APK подписан тестовым сертификатом Android Debug.'
            english = 'Try a sample without microphone access and replace a word by voice before inserting a message on Android. The APK uses an Android Debug test certificate.'
        elif v == '0.13.0':
            summary = 'Обновили панель диктовки и проверку смешанной речи. Если английское название пропало из фразы, Syllaba может ещё раз распознать этот фрагмент. APK подписан тестовым сертификатом Android Debug.'
            english = 'A redesigned dictation panel and a second look at gaps in mixed-language speech where an English name may be missing. The APK uses an Android Debug test certificate.'
        date = escape((r.get('published_at') or '')[:10])
        cards.append(f'<article><h3><a href="{BASE}/tag/{tag}">Syllaba {v} ↗</a> <small>{date}</small></h3>'
                     f'<p data-en="{english}">{summary}</p><div class="downloads">{links}</div>'
                     f'<a data-en="Release notes and source ↗" href="{BASE}/tag/{tag}">Все изменения и исходники ↗</a></article>')
    return stable[0]['tag_name'][1:], ''.join(cards)
