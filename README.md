# Syllaba

Dictate a note on Android or speak directly into a message. If one word comes out wrong, select it and say it again before inserting the sentence. Syllaba recognizes speech on your device. The built-in language pack supports English, Russian and Ukrainian offline without an account.

[Get started · Русский / English](https://sc-i.github.io/syllaba/) · [Downloads and checksums](https://github.com/sc-i/syllaba/releases) · [Language packs](https://sc-i.github.io/syllaba/#languages) · [Linux and macOS](#transcribe-a-file)

## New in 0.13

- **Mixed-language dictation.** Try “Открой GitHub и Android Studio” in Auto. During the final check, Syllaba can revisit short stretches of audio where an English name may have disappeared. Short replies and unfamiliar names can still be missed.
- **Live text and review.** Follow the words as they arrive, watch the pause indicator count down and review changes after the final pass. You can still select a word and dictate it again before inserting anything.
- **Android appearance.** The new microphone icon, recording controls and draft view follow the selected appearance. Open Settings to change it.

## Your first recording

1. **Install on Android 8 or later.** Find `Syllaba-0.13.0.apk` in the [release assets](https://github.com/sc-i/syllaba/releases) and compare its SHA-256 with the entry in the same release’s `SHA256SUMS`. If the signed APK is missing, wait for it. The unsigned build from CI cannot be installed.
2. **Open Syllaba.** The app’s controls are in Russian. On a fresh install, tap **Посмотреть пример** for a sample that uses no microphone, or **Пропустить** to go straight to the editor. After an update you can open the same walkthrough under **Настройки → Быстрая настройка** (Settings → Quick setup).
3. **Tap the microphone in the editor.** Grant microphone access if asked, then tap again. Wait for **Слушаю** (Listening) and say “Meet me by the fountain at six.” If the microphone is hidden, dismiss the on-screen keyboard.
4. **Tap the square to stop.** Syllaba checks the whole recording again. Words and punctuation may change. Edit the result and tap **Копировать** (Copy). You can paste it into a chat without enabling Syllaba as a keyboard.

**Updating from 0.11 or 0.12?** The public APKs for 0.11.0, 0.12.0 and 0.13.0 share the same package ID and Android Debug test certificate. Install the update over the current app. If Android rejects it, keep the current installation. Uninstalling can erase local data.

## Dictate into another app

By default, the receiving app can see words as you speak and the keyboard normally inserts the final text automatically. To keep drafts on the keyboard until you approve them, enable **Проверять перед вставкой** (Review before inserting) in **Настройки** first.

1. In Syllaba, open **Настройки → Клавиатура → Включить Syllaba** and enable Syllaba in Android’s keyboard list.
2. Tap a text field in another app. Use Android’s keyboard picker to select **Syllaba · Голосовой ввод**. Tap the microphone, dictate a sentence and stop.
3. In review, double-tap a word such as “six”. Tap the microphone beside the checkmark, say “seven” and stop. Cancelling the replacement keeps the original word. Tap the checkmark to insert the **whole sentence**.

**Other ways to edit.** Slide along the spacebar to move the cursor. The review panel offers an accessibility action to select the word at the cursor (**Выделить слово у курсора**). With a physical keyboard, hold Shift and use the arrows to select, type to replace, press Ctrl+Z to undo and Enter to insert. On a phone you can also edit with your regular keyboard after insertion.

**Samsung One UI.** If the microphone menu only lists Samsung and Google, use the system keyboard picker on the navigation bar. With a keyboard cover attached, you may need to enable **Show on-screen keyboard**. In Syllaba, **Настройки → Клавиатура → Проверить подключение** checks your setup.

## Languages and pauses

- **Auto starts with Russian and English.** To include Ukrainian or choose one language, open **Настройки → Язык диктовки**. Automatic detection works within one pack. Short names and words in another language can be missed. For a recurring name, add a spelling hint under **Настройки → Слова и команды → Свой словарь**.
- **More languages** are available in the [Android catalog](app/src/main/java/ru/stormcage/syllaba/ModelCatalog.java). Download a compatible pack or import its original `.tzf.gz` file. Recognition quality varies by pack.
- **Stop manually** with the square button, or set a silence timeout in Settings. Speak again while the line is shrinking to keep recording. After you stop, the line fills during the final check. Recordings can contain up to five minutes of active audio.

## Privacy

Text history and audio storage are separate opt-ins. Dictation is disabled in fields Android marks as passwords. Inserted text goes to the receiving app. Live field previews can also expose unfinished text. Copying puts text on the Android clipboard. Exports go to the location you choose, and a search app can send your confirmed query online.

When you request a model download, Hugging Face receives an HTTPS request for the file. The request contains no recording or transcript. Syllaba checks the file size and SHA-256 before installation.

## Transcribe a file

Use Python 3.10+ and the command-line archive for Linux x86-64 (glibc 2.39+) or macOS 15+ (Apple Silicon). The macOS archive is not notarized. Check the archive against the same release’s `SHA256SUMS`, extract it and open the `syllaba` directory in a terminal. Keep `desktop/syllaba.py`, `build/smoke` and `build/models` together in their original locations.

Supply a mono, 16 kHz PCM16 WAV file up to five minutes long. Add `--raw` for headerless signed 16-bit little-endian PCM. The CLI reads files and does not record your microphone.

```bash
python3 desktop/syllaba.py --help
python3 desktop/syllaba.py --language en speech.wav
python3 desktop/syllaba.py --language ru --format srt speech.wav > speech.srt
python3 desktop/syllaba.py --language uk --format vtt speech.wav > speech.vtt
python3 desktop/syllaba.py --quiet-speech --json speech.wav
```

Subtitle timings are approximate. With `--live`, first-pass fragments go to stderr and the final result goes to stdout. The tool removes its temporary PCM copy on normal exit. A crash can leave that file behind.

## Build from source

Run commands from the repository root. The source includes TinyASR, its Cargo lockfile and all four model files. Once the toolchain is installed, the builds below work offline.

### Linux x86-64 and macOS arm64

Install Bash, Python 3.10+, a C11 compiler, system linker, strip, gzip and rustup. On macOS use Command Line Tools.

```bash
rustup toolchain install 1.100.0 --profile minimal
export RUSTUP_TOOLCHAIN=1.100.0
bash scripts/desktop.sh
python3 -B tests/desktop_checks.py
python3 -B tests/decoder.py
cargo test --locked --offline --manifest-path vendor/tinyasr/Cargo.toml --features c-api
```

The decoder test uses synthetic silence and all four models. Package the CLI on the matching platform with `python3 scripts/pack.py linux-x86_64` or `python3 scripts/pack.py macos-arm64`.

### Android

On Linux x86-64, install JDK 17 or 21, Rust 1.100.0, Android SDK Platform 35, Build Tools 35.0.0 and NDK r28c. Set `ANDROID_HOME` to your SDK directory.

```bash
export RUSTUP_TOOLCHAIN=1.100.0
rustup target add aarch64-linux-android x86_64-linux-android armv7-linux-androideabi i686-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash scripts/unit.sh
bash scripts/native-modern.sh
bash scripts/apk.sh
python3 scripts/inspect_dist.py build/Syllaba-unsigned.apk
```

The scripts check all four native libraries and 16 KiB alignment. The result is an unsigned APK.

### Release checks

Run `python3 -B -m unittest discover -s tests -p 'test_*.py'` to test release and signature verification logic offline. Run `python3 -B scripts/site.py` to build Pages in `build/pages` and check links under `/syllaba/`. The deployed page uses published stable GitHub Releases. Visitors do not need to call the GitHub API.

Pull requests run read-only checks. The release workflow checks Android, Linux and macOS builds on protected `main`. For a new release, increment `VERSION` (X.Y.Z), match Android’s `versionName` and increase `versionCode`. Add release notes in `releases/X.Y.Z.md`. CI prepares a tag, a draft release, CLI archives and a receipt for the unsigned APK. A tag can only be reused at the same commit. Published releases are left intact.

<details>
<summary>Maintainers · Verify a signed APK and complete a draft</summary>

Match the release commit to its tag, the receipt to an independently trusted SHA-256 and the aligned unsigned APK to the hash in that receipt. Sign a separate copy locally using v2 and v3 only. Keep keys out of CI. Use Android Build Tools 35.0.0 and an independently verified certificate fingerprint.

```bash
python3 -B scripts/verify_apk.py "$RECEIPT" Syllaba-unsigned.apk signed.apk \
  --commit "$RELEASE_COMMIT" --cert-sha256 "$CERT_SHA256" --receipt-sha256 "$RECEIPT_SHA256"
```

Publishing also requires the same signing certificate as 0.11.0. The expected certificate SHA-256 is `c9e639f461f58c03f21c14ae641cd17348795aa5d5a45530a3508f69db229105`. The verifier checks signing eligibility, input hashes, entry names and contents, alignment, signature schemes, a single expected signer, package ID and version. It writes the verified APK and checksum to `build/signed`.

Review the draft notes and preserve the commit marker. To publish, use an authenticated `gh` client in a clean checkout of the tagged commit with no previous `build/signed` directory. Add `--publish` to the verification command. The script rechecks the draft archives and receipt, uploads the verified APK and `SHA256SUMS`, publishes the release and requests a Pages refresh. To refresh after publication, run `gh workflow run check.yml --ref main`.

</details>

## Credits and licenses

Syllaba is licensed under the [GNU GPL v3 or later](LICENSE). Distribute the corresponding source, build scripts and licenses with binary releases. See [NOTICE.md](NOTICE.md) for TinyASR and its store exception, the model licenses, YODAS v3 attribution, Silero VAD and acknowledgments.
