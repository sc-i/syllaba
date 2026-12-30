import sys
from pathlib import Path
import unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
from abi import elf,macho

class Abi(unittest.TestCase):
    def test_numeric(self):
        h='Class: ELF64\nMachine: Advanced Micro Devices X86-64\nType: DYN'
        self.assertEqual(elf(h,'Name: GLIBC_2.9\nName: GLIBC_2.39')['highest_glibc_symbol'],'2.39')
        for s in ('2.40','2.39.1','PRIVATE','2','ABI_DT_RELR'):
            with self.assertRaises(ValueError):
                elf(h, 'Name: GLIBC_'+s)
        with self.assertRaises(ValueError):
            elf(h.replace('X86-64','ARM'),'Name: GLIBC_2.38')
        with self.assertRaises(ValueError):
            elf(h,'')
    def test_apple(self):
        c='Load command 3\n cmd LC_BUILD_VERSION\n platform 1\n minos 15.0\n sdk 15.4'
        self.assertEqual(macho('arm64',c)['macos_min'],'15.0')
        for arch,cmd in [('arm64 x86_64',c),('x86_64',c),('arm64',c.replace('platform 1','platform 2')),
                         ('arm64',c.replace('15.0','15.1')),('arm64',c+c),('arm64','')]:
            with self.assertRaises(ValueError):
                macho(arch,cmd)
