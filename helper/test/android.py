"""Checks the Android tools: python android.py"""
import os, struct, subprocess, sys, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Helper, load, HERE
from tools import LIB, WORK, verify, written
from clean import JDK, run


def classes(jar):
    out = []
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if n.endswith('.class') and n != 'module-info.class':
                out += [n, z.read(n)]
    return out


def pool(texts):
    data, offsets = b'', []
    for t in texts:
        offsets.append(len(data))
        data += struct.pack('<H', len(t)) + t.encode('utf-16le') + b'\0\0'
    data += b'\0' * (-len(data) % 4)
    start = 28 + 4 * len(texts)
    return struct.pack('<HHIIIIII', 1, 28, start + len(data), len(texts), 0, 0, start, 0) + b''.join(struct.pack('<I', o) for o in offsets) + data


def node(kind, body):
    return struct.pack('<HHIii', kind, 16, 16 + len(body), 1, -1) + body


def manifest():
    texts = ['android', 'http://schemas.android.com/apk/res/android', 'manifest', 'package', 'org.example', 'application', 'debuggable', 'label']
    body = pool(texts)
    body += node(0x100, struct.pack('<ii', 0, 1))
    body += node(0x102, struct.pack('<iiHHHHHH', -1, 2, 20, 20, 1, 0, 0, 0) + struct.pack('<iiiHBBi', -1, 3, 4, 8, 0, 3, 4))
    body += node(0x102, struct.pack('<iiHHHHHH', -1, 5, 20, 20, 2, 0, 0, 0) + struct.pack('<iiiHBBi', 1, 6, -1, 8, 0, 0x12, -1) + struct.pack('<iiiHBBi', 1, 7, -1, 8, 0, 1, 0x7f010002))
    body += node(0x103, struct.pack('<ii', -1, 5)) + node(0x103, struct.pack('<ii', -1, 2)) + node(0x101, struct.pack('<ii', 0, 1))
    return struct.pack('<HHI', 3, 8, 8 + len(body)) + body


def main():
    helper = Helper()
    print(helper.call('axml', manifest())[0].decode())
    out = os.path.join(WORK, 'puzzle8')
    subprocess.run([os.path.join(JDK, 'javac'), '--release', '8', '-nowarn', '-g', '-d', out, os.path.join(HERE, 'samples', 'Puzzle.java')], check=True, capture_output=True)
    jar = os.path.join(WORK, 'puzzle8.jar')
    with zipfile.ZipFile(jar, 'w') as z:
        for n in os.listdir(out):
            z.write(os.path.join(out, n), n)
    dex = helper.call('dex.write', b'', *classes(jar))[0]
    back = helper.call('dex.read', dex)
    files = dict(zip([p.decode() for p in back[::2]], back[1::2]))
    assert len(files) == 2, list(files)
    made = written(jar, files, 'dex-puzzle.jar')
    a, b = run('-cp', jar, 'Puzzle'), run('-cp', made, 'Puzzle')
    print('puzzle through Android and back:', len(dex), 'bytes,', a == b)
    if a != b:
        print(a, '\n---\n', b)
                                              
    asm = classes(os.path.join(LIB, 'asm-9.11.1.jar'))
    dex = helper.call('dex.write', b'', *asm)[0]
    again = helper.call('dex.write', dex, 'org/objectweb/asm/Label.class', b'', 'Puzzle.class', dict(zip(classes(jar)[::2], classes(jar)[1::2]))['Puzzle.class'])[0]
    names = [p.decode() for p in helper.call('dex.read', again)[::2]]
    print('asm as dex:', len(dex), 'bytes,', len(asm) // 2, 'classes; after an edit', len(names), 'Label' not in ''.join(n for n in names if n.endswith('/Label.class')), 'Puzzle.class' in names)
    back = helper.call('dex.read', dex)
    files = dict(zip([p.decode() for p in back[::2]], back[1::2]))
    print('   ', verify(written(os.path.join(LIB, 'asm-9.11.1.jar'), files, 'dex-asm.jar')))
    helper.call('reset')
    helper.call('put', *back)
    print(helper.call('decompile', 'Vineflower', 'org/objectweb/asm/ByteVector.class')[0].decode()[:600])


main()
