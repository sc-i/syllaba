#!/usr/bin/env python3
"""Offline file transcription via Syllaba's two-pass C example (Python 3.10+)."""

import argparse
import html
import json
import math
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile


BUILD = Path(__file__).resolve().parents[1] / "build"
MODELS = ("en-ru-uk.tzf", "silero_vad.onnx", "tinypar.tpar", "tinylid.bin")
LANGUAGES = ("ru", "en", "uk")
RATE = 16000
MAX_BYTES = 2 * RATE * 300


class Failure(Exception):
    """Local validation error, with no transcript or engine output attached."""


def language(value):
    if value in (*LANGUAGES, "auto", "auto-ru-en"):
        return value
    if value.startswith("auto:"):
        codes = value[5:].split(",")
        if len(set(codes)) == len(codes) and set(codes) <= set(LANGUAGES):
            return value
    raise argparse.ArgumentTypeError("допустимы ru, en, uk, auto, auto-ru-en или группа auto:ru,en")


def arguments(argv):
    parser = argparse.ArgumentParser(
        description="Локальная диктовка Syllaba. WAV PCM16, моно, 16 кГц, до 5 минут.",
        epilog="Результат второго прохода выводится в stdout (UTF-8). "
               "Нужны собранный smoke для вашей ОС и четыре распакованные модели.")
    parser.add_argument("audio", type=Path, help="запись WAV или файл PCM с параметром --raw")
    parser.add_argument("--raw", action="store_true", help="вход без заголовка, s16le, моно, 16 кГц")
    parser.add_argument("--language", type=language, default="auto", metavar="CODE",
                        help="ru, en, uk, auto (все три, по умолчанию), auto-ru-en или группа auto:ru,uk")
    parser.add_argument("--refine-language", choices=LANGUAGES, help="явный язык только для второго прохода")
    parser.add_argument("--refine-beam", choices=("2", "4", "8"),
                        help="ширина поиска при проверке всей записи (по умолчанию 4)")
    parser.add_argument("--quiet-speech", action="store_true",
                        help="усилить очень тихую речь только во втором проходе (до 16 раз)")
    parser.add_argument("--live", action="store_true",
                        help="показать фрагменты первого прохода в stderr по мере поступления из smoke")
    output = parser.add_mutually_exclusive_group()
    output.add_argument("--json", dest="format", action="store_const", const="json",
                        help="текст, язык, счётчики отсчётов и слова с границами в секундах")
    output.add_argument("--format", choices=("text", "srt", "vtt"), help="текст (обычно) или субтитры")
    parser.set_defaults(format="text")
    parser.add_argument("--engine", type=Path, default=BUILD / ("smoke.exe" if os.name == "nt" else "smoke"),
                        help="локальная программа распознавания (обычно build/smoke или build/smoke.exe)")
    parser.add_argument("--models", type=Path, default=os.environ.get("SYLLABA_MODELS") or BUILD / "models",
                        help="папка распакованных моделей (SYLLABA_MODELS или build/models)")
    return parser.parse_args(argv)


def wave_data(stream, size):
    # Validate byte counts directly: wave.getnframes() rounds an odd PCM chunk down.
    header = stream.read(12)
    if len(header) != 12 or header[:4] != b"RIFF" or header[8:] != b"WAVE":
        raise Failure("Нужен WAV RIFF. Для PCM без заголовка укажите --raw.")
    if int.from_bytes(header[4:8], "little") + 8 != size:
        raise Failure("Неверная длина WAV или файл обрезан.")
    fmt = data = None
    while stream.tell() < size:
        chunk = stream.read(8)
        if len(chunk) != 8:
            raise Failure("Обрезан заголовок блока WAV.")
        name, length = struct.unpack("<4sI", chunk)
        pos = stream.tell()
        end = pos + length + length % 2
        if end > size:
            raise Failure("Блок WAV выходит за конец файла.")
        if name == b"fmt ":
            if fmt is not None or length < 16:
                raise Failure("Ошибочный блок формата WAV.")
            fmt = stream.read(min(length, 40))
        elif name == b"data":
            if data is not None:
                raise Failure("Ожидается один блок данных WAV.")
            data = pos, length
        stream.seek(end)
    if fmt is None or len(fmt) < 16 or data is None:
        raise Failure("В WAV отсутствует формат или звук.")
    codec, channels, hz, speed, block, bits = struct.unpack_from("<HHIIHH", fmt)
    # WAVE_FORMAT_EXTENSIBLE with a 16-bit PCM subformat (also on Python 3.10).
    if codec == 0xfffe and len(fmt) == 40 and fmt[16:20] == b"\x16\x00\x10\x00" and (
        fmt[24:] == bytes.fromhex("01000000 0000 1000 8000 00aa00389b71")
    ):
        codec = 1
    if (codec, channels, hz, speed, block, bits) != (1, 1, RATE, RATE * 2, 2, 16):
        raise Failure("Нужен несжатый WAV PCM16, моно, 16 кГц.")
    return data


def prepare_audio(path, raw, target):
    if not path.is_file():
        raise Failure("Нужен доступный обычный файл с записью.")
    with path.open("rb") as stream:
        size = os.fstat(stream.fileno()).st_size
        offset, length = (0, size) if raw else wave_data(stream, size)
        if not length or length % 2:
            raise Failure("Пустая запись или неполный отсчёт PCM16.")
        if length > MAX_BYTES:
            raise Failure("Одна запись не должна превышать 5 минут.")
        stream.seek(offset)
        with target.open("xb") as out:
            remaining = length
            while remaining:
                block = stream.read(min(remaining, 65536))
                if not block:
                    raise Failure("Звуковые данные обрезаны.")
                out.write(block)
                remaining -= len(block)
    return length // 2


def transcript(words):
    parts = []
    for word in words:
        text = word["text"]
        if not text:
            continue
        if (parts and not word.get("join") and not text.startswith("\n")
                and not parts[-1].endswith("\n")):
            parts.append(" ")
        parts.append(text)
    return "".join(parts).strip()


def array(line):
    items = json.loads(line.partition(": ")[2])
    if not isinstance(items, list) or not all(isinstance(item, dict) for item in items):
        raise Failure("Некорректный ответ программы распознавания.")
    return items


def live_events(events):
    for event in events:
        kind = event.get("type")
        if kind in ("replace", "commit", "partial"):
            words = (event["open"] + event["tail"]) if kind == "partial" else event["words"]
            excerpt = transcript(words)[-120:]
            print(kind, json.dumps(excerpt, ensure_ascii=False), file=sys.stderr, flush=True)


def read_output(lines, live, samples):
    finished = False
    words = stats = None
    for line in lines:
        line = line.rstrip("\r\n")
        if not finished and line.startswith("language: "):
            continue
        if not finished and line.startswith(("live: ", "finish: ")):
            events = array(line)
            if live:
                live_events(events)
            finished = line.startswith("finish: ")
        elif finished and words is None and line.startswith("refined: "):
            words = array(line)
        elif words is not None and stats is None:
            stats = re.fullmatch(r"primary=(ru|en|uk|) samples=(\d+) refined=(\d+)", line)
            if not stats:
                raise Failure("Не удалось проверить статистику распознавания.")
        else:
            raise Failure("Неожиданный ответ программы распознавания.")
    if not stats or int(stats[2]) != samples or int(stats[3]) != samples:
        raise Failure("Программа не подтвердила обработку всей записи в обоих проходах.")
    for word in words:
        if not isinstance(word.get("text"), str) or not isinstance(word.get("join", False), bool):
            raise Failure("Некорректный формат слова.")
        if word.get("missingOpening", False) is not False:
            # There is no confirmation step before a CLI export.
            raise Failure("Не удалось проверить начало записи. Повторите запись или задайте язык явно.")
    return {"text": transcript(words), "language": stats[1], "samples": samples,
            "refined": int(stats[3]), "words": words}


def recognize(args):
    engine = args.engine.resolve()
    if not engine.is_file():
        raise Failure("Не найден smoke. Соберите его для этой ОС или укажите --engine.")
    models = [(args.models / name).resolve() for name in MODELS]
    if not all(path.is_file() for path in models):
        raise Failure("Распакуйте все четыре модели в build/models или укажите --models.")
    with tempfile.TemporaryDirectory(prefix="syllaba-") as directory:
        work = Path(directory)
        samples = prepare_audio(args.audio, args.raw, work / "audio.pcm")
        # The C example uses narrow fopen. Keep the audio name relative to a
        # private working directory and avoid non-ASCII argv on Windows.
        if os.name == "nt":
            for i, path in enumerate(models):
                if not str(path).isascii():
                    shutil.copyfile(path, work / MODELS[i])
                    models[i] = Path(MODELS[i])
        env = os.environ.copy()
        env["SYLLABA_LID"] = str(models[3])
        env.pop("SYLLABA_REFINE_LANGUAGE", None)
        if args.refine_language:
            env["SYLLABA_REFINE_LANGUAGE"] = args.refine_language
        command = [engine, *models[:3], args.language, "audio.pcm"]
        if args.refine_beam or args.quiet_speech:
            command.extend(["", args.refine_beam or "4"])
        if args.quiet_speech:
            command.append("quiet")
        with subprocess.Popen(command, cwd=work, env=env, stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                              encoding="utf-8") as process:
            try:
                result = read_output(process.stdout, args.live, samples)
                if process.wait():
                    raise Failure("Ошибка программы распознавания. Проверьте сборку и файлы моделей.")
            except BaseException:
                process.kill()
                raise
    return result


def timestamp(ms, separator):
    seconds, ms = divmod(ms, 1000)
    minutes, seconds = divmod(seconds, 60)
    hours, minutes = divmod(minutes, 60)
    return f"{hours:02}:{minutes:02}:{seconds:02}{separator}{ms:03}"


def cues(result):
    # TinyASR supplies absolute, model-estimated word times in seconds. A
    # paragraph marker has zero duration and is never a subtitle by itself.
    group = []
    duration = result["samples"] / RATE
    start = end = 0
    for word in result["words"]:
        if not word["text"].strip():
            if group and "\n" in word["text"]:
                yield start, end, transcript(group)
                group = []
            continue
        a, b = word.get("start"), word.get("end")
        if (not all(type(t) in (float, int) and math.isfinite(t) for t in (a, b))
                or not 0 <= a < b <= duration + 0.045):
            raise Failure("У слова нет достоверных границ времени для субтитров.")
        # One analysis frame can extend just beyond the last PCM sample.
        left, right = round(a * 1000), round(min(b, duration) * 1000)
        if left < end or right <= left:
            raise Failure("Границы слов для субтитров пересекаются или пусты.")
        if group and not word.get("join") and (
            left - end >= 750 or right - start > 5500 or len(transcript(group)) >= 60
            or group[-1]["text"].endswith((".", "!", "?", "…"))
        ):
            yield start, end, transcript(group)
            group = []
        if not group:
            start = left
        end = right
        group.append(word)
    if group:
        yield start, end, transcript(group)


def render(result, fmt):
    if fmt == "json":
        return json.dumps(result, ensure_ascii=False, allow_nan=False) + "\n"
    if fmt == "text":
        return result["text"] + "\n"
    vtt = fmt == "vtt"
    sep = "." if vtt else ","
    blocks = ["WEBVTT\n\n"] if vtt else []
    for index, (start, end, text) in enumerate(cues(result), 1):
        if not vtt:
            blocks.append(f"{index}\n")
        blocks.append(f"{timestamp(start, sep)} --> {timestamp(end, sep)}\n")
        blocks.append(html.escape(" ".join(text.splitlines()), quote=False) + "\n\n")
    return "".join(blocks)


def main(argv=None):
    args = arguments(argv)
    try:
        output = render(recognize(args), args.format)
        sys.stdout.write(output)
    except Failure as exc:
        print(f"Syllaba — {exc}", file=sys.stderr)
        return 1
    except OSError as exc:
        print(f"Syllaba — ошибка файла или запуска программы ({exc.errno}).", file=sys.stderr)
        return 1
    except (ValueError, KeyError, TypeError, OverflowError, RecursionError):
        print("Syllaba — неверный формат данных распознавания.", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130
    return 0


if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8")
    raise SystemExit(main())
