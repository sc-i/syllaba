"""Integration with all four real models. The only audio is one second of zeros."""
from pathlib import Path
import json
import subprocess
import sys
import tempfile

with tempfile.TemporaryDirectory() as d:
    sample = Path(d) / 'silence.pcm'
    sample.write_bytes(bytes(32000))
    for language in ('ru', 'en', 'uk', 'auto'):
        command = [sys.executable, '-B', 'desktop/syllaba.py', str(sample),
                   '--raw', '--json', '--language', language, '--quiet-speech']
        result = json.loads(subprocess.check_output(command, timeout=90))
        if result['samples'] != 16000 or result['text'].strip():
            raise SystemExit('Unexpected silence result for '+language)
        print(language, '16000 samples, empty transcript')
