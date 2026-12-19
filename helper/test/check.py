"""Checks the Java helper end to end: python check.py [jar ...]. Uses harmless library JARs by default."""
import os, struct, subprocess, sys, time, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(HERE, '..', '..', 'src-tauri')
JAVA = os.path.join(APP, 'runtime', 'bin', 'java.exe' if os.name == 'nt' else 'java')
JARS = os.path.join(APP, 'resources', 'helper', '*')


class Helper:
    def __init__(self):
        self.process = subprocess.Popen([JAVA, '-Xmx2g', '-cp', JARS, 'org.jarscanner.ide.Main'],
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=None if os.environ.get('LOUD') else subprocess.DEVNULL)

    def call(self, *blobs, fail=False):
        data = struct.pack('>ii', 7, len(blobs))
        for blob in blobs:
            blob = blob.encode() if isinstance(blob, str) else blob
            data += struct.pack('>i', len(blob)) + blob
        self.process.stdin.write(data)
        self.process.stdin.flush()
        ident, ok, count = struct.unpack('>ibi', self.process.stdout.read(9))
        assert ident == 7
        out = [self.process.stdout.read(struct.unpack('>i', self.process.stdout.read(4))[0]) for _ in range(count)]
        if not ok and not fail:
            raise RuntimeError(out[0].decode())
        return out


def load(helper, jar):
    blobs = []
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if name.endswith('.class'):
                blobs += [name, z.read(name)]
    helper.call('reset')
    helper.call('put', *blobs)
    return blobs[::2]


def main():
    helper = Helper()
    asm = os.path.join(HERE, '..', 'lib', 'asm-9.11.1.jar')
    load(helper, asm)
    target = 'org/objectweb/asm/Type.class'
    for engine in ('Vineflower', 'CFR', 'Procyon'):
        start = time.time()
        source, lines = helper.call('decompile', engine, target)
        assert b'class Type' in source, engine
        print(engine, len(source), 'chars', len(lines.split()), 'line links', round(time.time() - start, 2), 's')
    text, lines = helper.call('bytecode', target)
    assert b'INVOKEVIRTUAL' in text
    print('bytecode', text.count(b'\n'), 'lines', len(lines.split()), 'links')

                                                       
    java, links = helper.call('decompile', 'Vineflower', target)
    java = java.decode().split('\n')
    code = text.decode().split('\n')
    where = {int(i): int(l) for l, i in (p.split(b':') for p in lines.split())}
    good = total = 0
    for pair in links.split():
        line, insn = map(int, pair.split(b':'))
        if 'RETURN' in code[where[insn] - 1]:
            total += 1
            good += any(w in java[line - 1] for w in ('return', '}', ';'))
    print('linked returns', good, 'of', total)
    assert total and good == total

                                                                       
    passed = failed = 0
    for path in ('org/objectweb/asm/Type.class', 'org/objectweb/asm/Label.class', 'org/objectweb/asm/ByteVector.class',
                 'org/objectweb/asm/signature/SignatureReader.class'):
        source = helper.call('decompile', 'Vineflower', path)[0]
        out = helper.call('compile', 'auto', path, source)
        if out[0] and b'error' in out[0]:
            failed += 1
            print(path, out[0].decode()[:400])
        else:
            passed += 1
            assert out[3].decode() == path and out[4][:4] == b'\xca\xfe\xba\xbe'
    print('recompiled', passed, 'failed', failed)

    out = helper.call('compile', 'auto', 'a/Bad.class', 'package a;\nclass Bad {\n  int x() { return "no"; }\n}\n')
    print('error text:', out[0].decode().strip())
    assert b'error\ta/Bad.class\t3\t20\t24\t' in out[0]
    out = helper.call('compile', '17', 'a/New.class', 'package a;\npublic record New(int x) { static class In {} }\n')
    assert out[3:][::2] == [b'a/New$In.class', b'a/New.class'] or len(out) == 7, out[3:][::2]

    helper.call('del', 'org/objectweb/asm/Label.class')
    assert b'no longer' in helper.call('decompile', 'CFR', 'org/objectweb/asm/Label.class', fail=True)[0]
    helper.call('put', 'x/Broken.class', b'\xca\xfe\xba\xbegarbage')
    for engine in ('Vineflower', 'CFR', 'Procyon'):
        print(engine, 'on a broken class:', helper.call('decompile', engine, 'x/Broken.class', fail=True)[0].decode()[:90])

    for jar in sys.argv[1:]:
        names = [n for n in load(helper, jar) if '$' not in n]
        step = max(1, len(names) // 25)
        bad, built, start = 0, 0, time.time()
        for name in names[::step]:
            try:
                source = helper.call('decompile', 'Vineflower', name)[0]
            except RuntimeError as error:
                bad += 1
                print('  ', name, error)
                continue
            try:
                out = helper.call('compile', 'auto', name, source)
                built += b'error\t' not in out[0]
            except RuntimeError as error:
                print('   compile', name, error)
        count = len(names[::step])
        print(os.path.basename(jar), count, 'classes,', bad, 'not decompiled,', built, 'rebuilt unchanged,',
              round(time.time() - start, 1), 's')
    helper.process.stdin.close()
    print('exit', helper.process.wait(10))


if __name__ == '__main__':
    main()
