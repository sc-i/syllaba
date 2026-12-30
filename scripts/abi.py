"""Check the executable extracted from the CLI tarball on its target platform."""
from pathlib import Path
import json
import os
import platform
import re
import subprocess
import sys
import tarfile
import tempfile
from inspect_dist import CLI, inspect, check

def numbers(version):
    parts = tuple(map(int,version.split('.')))
    return parts + (0,) * (3-len(parts))

def elf(header, versions):
    check(re.search(r'Class:\s+ELF64\b',header) and re.search(r'Machine:\s+Advanced Micro Devices X86-64\b',header)
          and re.search(r'Type:\s+(EXEC|DYN)\b',header), 'Expected x86-64 ELF')
    requirements = re.findall(r'Name:\s+GLIBC_(\S+)',versions)
    check(requirements and all(re.fullmatch(r'\d+\.\d+(?:\.\d+)?',s) for s in requirements), 'Unrecognized libc dependency')
    highest = max(requirements,key=numbers)
    check(numbers(highest) <= numbers('2.39'),'Requires newer glibc')
    return {'arch':'x86_64','highest_glibc_symbol':highest}

def macho(arch, commands):
    check(arch.strip()=='arm64','Expected native arm64')
    builds = [s for s in re.split(r'Load command \d+',commands) if 'LC_BUILD_VERSION' in s]
    check(len(builds)==1 and re.search(r'platform\s+(?:1|MACOS|macos)\b',builds[0]), 'macOS binary required')
    mins = re.findall(r'\bminos\s+(\d+\.\d+(?:\.\d+)?)\b',builds[0])
    check(len(mins)==1 and numbers('11.0') <= numbers(mins[0]) <= numbers('15.0'), 'Unsupported macOS deployment target')
    return {'arch':'arm64','macos_min':mins[0]}

def verify(path, kind):
    env = dict(os.environ,LC_ALL='C')
    env.pop('SYLLABA_MODELS',None)
    def run(*cmd):
        return subprocess.check_output(cmd,text=True,env=env,timeout=90)
    machine = {'linux-x86_64':('Linux','x86_64'),'macos-arm64':('Darwin','arm64')}
    check(machine[kind]==(platform.system(), platform.machine()), 'Wrong native host')
    inspect(path)
    with tempfile.TemporaryDirectory() as work:
        root=Path(work)
        exe=root/'build/smoke'
        with tarfile.open(path,'r:gz') as t:
            for name in CLI:
                dst=root/name
                dst.parent.mkdir(exist_ok=True,parents=True)
                dst.write_bytes(t.extractfile('syllaba/'+name).read())
        exe.chmod(0o755)
        if kind=='linux-x86_64':
            result=elf(run('readelf','-h',exe),run('readelf','-W','--version-info',exe))
            runtime=os.confstr('CS_GNU_LIBC_VERSION')
            check(runtime.startswith('glibc ') and numbers(runtime.split()[1])>=numbers(result['highest_glibc_symbol']), 'Runtime too old')
            result['tested_on']=runtime
        else:
            result=macho(run('lipo','-archs',exe),run('otool','-l',exe))
            check(run('sysctl','-n','hw.optional.arm64').strip()=='1' and numbers(platform.mac_ver()[0]) >= numbers(result['macos_min']), 'Native Apple Silicon required')
            result['tested_on']=platform.mac_ver()[0]
        sample=root/'zero.pcm'
        sample.write_bytes(bytes(32000))
        for lang in ('ru','uk','en','auto'):
            out=json.loads(run(sys.executable,'-B',root/'desktop/syllaba.py',sample,'--raw','--language',lang,'--json'))
            check(out['samples']==16000 and not out['text'].strip(), 'Extracted CLI failed')
        print(json.dumps(result,sort_keys=True))
        return result
