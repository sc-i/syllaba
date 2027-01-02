"""Portable offline CLI checks. The child process emits synthetic smoke output."""

from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import wave

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "desktop"))
import syllaba


PCM = b"\x00\x00\xff\x7f\x00\x80\x01\x00" * 8000
WORDS = [
    {"text": "Добрый", "start": 0.12, "end": 0.4},
    {"text": "день", "start": 0.4, "end": 0.78},
    {"text": "!", "start": 0.78, "end": 0.82, "join": True},
    {"text": "\n\n", "start": 1.1, "end": 1.1, "join": True},
    {"text": "A&B", "start": 1.1, "end": 1.8, "join": True},
]
OUTPUT = (
    'live: [{"type":"partial","open":[],"tail":[{"text":"Черновик"}]}]\n'
    'language: ru\n'
    'finish: [{"type":"commit","words":[{"text":"Старый"}]}]\n'
    'refined: ' + json.dumps(WORDS, ensure_ascii=False) + '\n'
    'primary=ru samples=32000 refined=32000\n'
)


class DesktopChecks(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="Syllaba checks ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.audio = self.root / "тест & demo (1).wav"
        self.models = self.root / "модели & files"
        self.models.mkdir()
        for name in syllaba.MODELS:
            (self.models / name).write_bytes(b"synthetic model")
        with wave.open(str(self.audio), "wb") as file:
            file.setparams((1, 2, 16000, 0, "NONE", "PCM"))
            file.writeframes(PCM)

    def invoke(self, *options, output=OUTPUT, status=0, language="auto", refine=None,
               expected=PCM, suffix=()):
        work = []
        popen = subprocess.Popen

        def launch(command, **kwargs):
            folder = kwargs["cwd"]
            work.append(folder)
            self.assertEqual(command[4], language)
            self.assertEqual(kwargs["env"].get("SYLLABA_REFINE_LANGUAGE"), refine)
            for path in [*command[1:4], kwargs["env"]["SYLLABA_LID"]]:
                self.assertEqual((folder / path).read_bytes(), b"synthetic model")
            self.assertEqual((folder / command[5]).read_bytes(), expected)
            self.assertEqual(command[6:], list(suffix))
            # Use a real child with the same standard streams and exit semantics.
            program = ("import sys\nsys.stderr.write('private diagnostic')\n"
                       f"sys.stdout.buffer.write({output.encode('utf-8')!r})\n"
                       f"sys.exit({status})")
            return popen([sys.executable, "-B", "-c", program], **kwargs)

        stdout, stderr = io.StringIO(), io.StringIO()
        args = [str(self.audio), "--engine", sys.executable, "--models", str(self.models), *options]
        with patch.dict(os.environ, SYLLABA_REFINE_LANGUAGE="uk", SYLLABA_LID="obsolete"):
            with patch.object(subprocess, "Popen", side_effect=launch):
                with redirect_stdout(stdout), redirect_stderr(stderr):
                    code = syllaba.main(args)
        for folder in work:
            self.assertFalse(folder.exists(), "temporary audio remains")
        self.assertNotIn("private diagnostic", stderr.getvalue())
        return code, stdout.getvalue(), stderr.getvalue()

    def test_wave_text_and_live(self):
        before = self.audio.read_bytes()
        self.assertEqual(self.invoke(), (0, "Добрый день!\n\nA&B\n", ""))
        code, result, log = self.invoke("--live")
        self.assertEqual((code, result), (0, "Добрый день!\n\nA&B\n"))
        self.assertIn("Черновик", log)
        self.assertIn("Старый", log)
        self.assertEqual(self.audio.read_bytes(), before)

    def test_raw_json_and_language(self):
        self.audio.write_bytes(PCM)
        code, result, log = self.invoke("--raw", "--json", "--language", "auto:uk,en",
                                        "--refine-language", "ru", language="auto:uk,en", refine="ru")
        self.assertEqual((code, log), (0, ""))
        self.assertEqual(json.loads(result), {"language": "ru", "samples": 32000,
                                             "refined": 32000, "text": "Добрый день!\n\nA&B",
                                             "words": WORDS})
        self.assertEqual(self.audio.read_bytes(), PCM)
        self.assertRejected()

    def test_refine_beam(self):
        for width in ("2", "4", "8"):
            code, result, log = self.invoke("--refine-beam", width, "--refine-language", "ru",
                                            suffix=("", width), refine="ru")
            self.assertEqual((code, result, log), (0, "Добрый день!\n\nA&B\n", ""))

    def test_quiet_speech(self):
        before = self.audio.read_bytes()
        self.assertEqual(self.invoke("--quiet-speech", suffix=("", "4", "quiet")),
                         (0, "Добрый день!\n\nA&B\n", ""))
        self.assertEqual(self.audio.read_bytes(), before)
        self.audio.write_bytes(PCM)
        for width in ("2", "4", "8"):
            code, result, log = self.invoke("--raw", "--json", "--quiet-speech", "--language", "en",
                                            "--refine-language", "ru", "--refine-beam", width,
                                            language="en", refine="ru", suffix=("", width, "quiet"))
            self.assertEqual((code, log), (0, ""))
            self.assertEqual(json.loads(result)["refined"], len(PCM) // 2)
        self.assertEqual(self.audio.read_bytes(), PCM)

    def test_subtitles(self):
        srt = ("1\n00:00:00,120 --> 00:00:00,820\nДобрый день!\n\n"
               "2\n00:00:01,100 --> 00:00:01,800\nA&amp;B\n\n")
        self.assertEqual(self.invoke("--format", "srt"), (0, srt, ""))
        vtt = ("WEBVTT\n\n00:00:00.120 --> 00:00:00.820\nДобрый день!\n\n"
               "00:00:01.100 --> 00:00:01.800\nA&amp;B\n\n")
        self.assertEqual(self.invoke("--format", "vtt"), (0, vtt, ""))
        for malformed in ('"start": 0.2', '"start": null', '"start": 7', '"start": NaN'):
            self.assertRejected("--format", "vtt", output=OUTPUT.replace('"start": 1.1', malformed))

    def test_silence(self):
        stream = "live: []\nlanguage: \nfinish: []\nrefined: []\nprimary= samples=32000 refined=32000\n"
        code, result, log = self.invoke("--json", output=stream)
        self.assertEqual((code, log), (0, ""))
        self.assertEqual(json.loads(result)["language"], "")
        self.assertEqual(json.loads(result)["text"], "")

    def assertRejected(self, *args, **kwargs):
        code, result, log = self.invoke(*args, **kwargs)
        self.assertNotEqual(code, 0)
        self.assertEqual(result, "")
        self.assertTrue(log)
        self.assertNotIn("Добрый", log)
        self.assertNotIn("Черновик", log)

    def test_review_only_reply_is_not_exported(self):
        partial = OUTPUT.replace('refined: [{', 'refined: [{"missingOpening":true,')
        self.assertNotEqual(partial, OUTPUT)
        self.assertRejected(output=partial)
        self.assertRejected("--json", output=partial)

    def test_incomplete_or_failed_pass(self):
        self.assertRejected(status=1)
        for invalid in ("", OUTPUT.split("primary=")[0], OUTPUT.replace("refined=32000", "refined=0"),
                        OUTPUT.replace("32000", "31999"), OUTPUT.replace("refined: [", "refined: ?"),
                        OUTPUT.replace("finish:", "live:"), OUTPUT + "bad tail\n"):
            self.assertRejected("--json", output=invalid)

    def test_input_validation(self):
        wav = self.audio.read_bytes()
        with patch.object(subprocess, "Popen", side_effect=AssertionError("unexpected child")):
            for offset, value in ((20, 3), (22, 2), (24, 8000), (32, 4), (34, 12)):
                bad = bytearray(wav)
                struct.pack_into("<H", bad, offset, value)
                self.audio.write_bytes(bad)
                with self.assertRaises(syllaba.Failure):
                    syllaba.prepare_audio(self.audio, False, self.root / "unused.pcm")
        for bad in (b"", wav[:20], wav[:-2], wav[:40] + struct.pack("<I", len(PCM)-1) + PCM):
            self.audio.write_bytes(bad)
            self.assertRejected()
        for bad in (b"", b"\x00", b"\x00\x01\x02"):
            self.audio.write_bytes(bad)
            self.assertRejected("--raw")
        with self.audio.open("wb") as f:
            f.truncate(syllaba.MAX_BYTES + 2)
        self.assertRejected("--raw")
        with self.audio.open("wb") as f:
            f.truncate(syllaba.MAX_BYTES)
        self.assertEqual(syllaba.prepare_audio(self.audio, True, self.root / "limit.pcm"), 4800000)

    def test_invalid_options(self):
        for bad in (["--language", "auto:"], ["--language", "auto:en,en"], ["--language", "fr"],
                    ["--refine-language", "auto"], ["--json", "--format", "vtt"],
                    ["--refine-beam", "1"], ["--refine-beam", "4x"], ["--refine-beam", "16"],
                    ["--quiet-speech=off"]):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as exc:
                syllaba.arguments(["audio.wav", *bad])
            self.assertEqual(exc.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
