"""Checks Java to bytecode: python snippet.py"""
import os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Helper, load
from tools import LIB, changes, verify, written

h = Helper()
load(h, os.path.join(LIB, 'asm-9.11.1.jar'))
P = 'org/objectweb/asm/ByteVector.class'
for method, code in (('putByte(I)Lorg/objectweb/asm/ByteVector;', 'if (length > 5) { String extra = "big" + byteValue; System.out.println(extra); }\nfor (byte b : data) enlarge(b);'),
                     ('putByte(I)Lorg/objectweb/asm/ByteVector;', 'int x = "text";'), ('size()I', 'return data.length * 2;'), ('', 'List<String> a = new ArrayList<>(); a.forEach(s -> System.out.println(s));')):
    text = h.call('bytecode', P)[0].decode()
    names = re.search(r'public putByte.*?VARS (.*?)\n', text, re.S).group(1)
    problems, out = h.call('java2asm', P, method, code.replace('byteValue', names.split(', ')[1].split('=')[0]))
    print('>>', code.split('\n')[0], '\n', problems.decode(), out.decode())
    if method.startswith('putByte') and out:
        at = text.index('public putByte')
        at = text.index('VARS', at)
        at = text.index('\n', at) + 1
        new = text[:at] + out.decode() + text[at:]
        assert b'error' not in h.call('asm.check', P, new)[0], h.call('asm.check', P, new)[0].decode()
        files = changes(h.call('asm.build', '', P, new))[2]
        print(verify(written(os.path.join(LIB, 'asm-9.11.1.jar'), files, 'snip.jar')))
        line = new[:new.index('IF_ICMPLE')].count('\n') + 1
        print(h.call('asm.state', P, new, str(line))[0].decode())
