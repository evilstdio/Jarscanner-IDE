"""Checks the cleaning, searching and comparing tools: python clean.py"""
import os, re, subprocess, sys, time, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Helper, load, HERE
from tools import LIB, WORK, changes, verify, written

JDK = os.path.join(os.path.expanduser('~'), '.cache', 'jarscanner-ide', 'jdk-25.0.5.1+2', 'bin')
TEST = os.path.join(os.path.expanduser('~'), '.cache', 'jarscanner-ide', 'test')


def run(*args):
    out = subprocess.run([os.path.join(JDK, 'java'), *args], capture_output=True, text=True)
    return (out.stdout + out.stderr).strip()


def puzzle(helper):
    out = os.path.join(WORK, 'puzzle')
    subprocess.run([os.path.join(JDK, 'javac'), '-g', '-d', out, os.path.join(HERE, 'samples', 'Puzzle.java')], check=True)
    jar = os.path.join(WORK, 'puzzle.jar')
    with zipfile.ZipFile(jar, 'w') as z:
        for name in os.listdir(out):
            z.write(os.path.join(out, name), name)
    before = run('-cp', jar, 'Puzzle')
    load(helper, jar)
    note, _, files = changes(helper.call('clean', '', '', '5', ''))
    after = run('-Xverify:all', '-cp', written(jar, files, 'clean-puzzle.jar'), 'Puzzle')
    print('puzzle works the same:', before == after)
    if before != after:
        print(before, '\n---\n', after)
    print('   ', note.replace('\n', ', '))
    old, new, note = helper.call('clean.preview', 'CFR', 'Puzzle.class', 'calls constants statics predicates dead gotos variables trycatch', '5')
    text = new.decode()
    print(text[text.index('static int flow'):])


def library(helper, name, main):
    jar = os.path.join(LIB, name)
    names = load(helper, jar)
    start = time.time()
    note, _, files = changes(helper.call('clean', '', '', '3', ''))
    print(name, len(names), 'classes,', len(files), 'changed,', round(time.time() - start, 1), 's:', note.replace('\n', ', '))
    others = [os.path.join(LIB, o) for o in os.listdir(LIB) if o != name]
    made = written(jar, files, 'clean-' + name)
    print('   ', verify(made, *others))
    if main:
        outs = []
        for j in (jar, made):
            target = os.path.join(WORK, 'out')
            run('-cp', os.pathsep.join([j, *others]), *main, target)
            files = sorted(os.path.join(d, f) for d, _, fs in os.walk(target) for f in fs)
            outs.append(''.join(open(f, encoding='utf-8', errors='replace').read() for f in files))
            for f in files:
                os.remove(f)
        print('    does the same work after cleaning:', outs[0] == outs[1], len(outs[0]), 'characters')


def similar(helper, name):
    jar = os.path.join(LIB, name)
    names = load(helper, jar)
    rows = helper.call('names', 'all=true\nclasses=true\npackages=true\nmethods=true\nfields=true')[0].decode()
    note, total, files = changes(helper.call('rename', '', rows))
    print(name, note)
    made = written(jar, files, 'other-' + name)
    print('   ', verify(made, *[os.path.join(LIB, o) for o in os.listdir(LIB) if o != name]))
    truth = {}
    for line in total.splitlines():
        p = line.split('\t')
        truth[(p[0], p[1]) if p[0] == 'c' else tuple(p[:4])] = p[-1]
                                                                          
    old = []
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if n.endswith('.class'):
                old += [n, z.read(n)]
    load(helper, made)
    start = time.time()
    good = bad = members = wrong = 0
    owner = None
    back = {v: k[1] for k, v in truth.items() if k[0] == 'c'}
    for line in helper.call('similar', '60', *old)[0].decode().splitlines():
        p = line.split('\t')
        if p[0] == 'c':
            owner = back.get(p[1], p[1])
            good, bad = (good + 1, bad) if owner == p[2] else (good, bad + 1)
        else:
            found = [v for k, v in truth.items() if len(k) == 4 and k[0] == p[0] and k[1] == owner and k[2] == p[3]] if members + wrong < 400 else None
            if found is not None:
                members, wrong = (members + 1, wrong) if p[1] in found or p[1] == p[3] else (members, wrong + 1)
    print('    found again:', good, 'classes right,', bad, 'wrong,', len(names), 'in all;', members, 'members right,', wrong, 'wrong;', round(time.time() - start, 1), 's')


def kotlin(helper):
    jar = os.path.join(TEST, 'kotlin-stdlib-2.0.21.jar')
    if not os.path.exists(jar):
        return
    names = load(helper, jar)
    rows = helper.call('names', 'all=true\nclasses=true\npackages=true\nmethods=true\nfields=true\nnever=^kotlin.Metadata')[0].decode()
    rows = '\n'.join(r for r in rows.splitlines() if 'kotlin/Metadata' not in r)
    note, total, files = changes(helper.call('rename', '', rows))
    load(helper, written(jar, files, 'kotlin.jar'))
    start = time.time()
    note, done, _ = changes(helper.call('clean', total, 'kotlin', '2', ''))
    left = {tuple(l.split('\t')[:-1]): l.split('\t')[-1] for l in done.splitlines()}
    was = {tuple(l.split('\t')[:-1]) for l in total.splitlines()}
    for kind in 'cmf':
        a = [k for k in was if k[0] == kind]
        print('    kotlin', kind, len(a), 'renamed,', sum(1 for k in a if k not in left), 'restored')
    print('   ', note, round(time.time() - start, 1), 's')


def finding(helper):
    load(helper, os.path.join(LIB, 'asm-9.11.1.jar'))
    for op, args in (('find.numbers', ['0xCAFEBABE']), ('find.numbers', ['65530..65540']), ('find.code', ['NEW java/lang/StringBuilder\nDUP\n...\nINVOKEVIRTUAL *toString', 'false']),
                     ('find.code', ['^LDC "L.*"$', 'true']), ('uses', ['method\torg/objectweb/asm/MethodVisitor\tvisitInsn\t(I)V']), ('members', ['visitmax']), ('hierarchy', ['org/objectweb/asm/MethodVisitor'])):
        out = helper.call(op, *args)[0].decode()
        print(op, args, '->', out.count('\n'), 'hits, first:', out.split('\n')[0].replace('\t', ' | '))
    print(helper.call('summary')[0].decode()[:700])
    out = helper.call('structure', 'org/objectweb/asm/Label.class')[0].decode()
    assert "can't be read" not in out and "isn't valid" not in out
    print(out[:300], '...', out[-200:])


def damaged(helper):
    """Nonsense that Java accepts: a broken attribute, and junk at the end."""
    with zipfile.ZipFile(os.path.join(LIB, 'asm-9.11.1.jar')) as z:
        data = z.read('org/objectweb/asm/Type.class')
    helper.call('reset')
                                                                                             
    bad = data.replace(b'\x01\x00\x0aSourceFile', b'\x01\x00\x19RuntimeVisibleAnnotations')
    helper.call('put', 'org/objectweb/asm/Type.class', bad)
    source = helper.call('decompile', 'Vineflower', 'org/objectweb/asm/Type.class')[0]
    print('damaged class decompiled:', b'getInternalName' in source, '|', helper.call('repair', '')[0].decode())


if __name__ == '__main__':
    helper = Helper()
    finding(helper)
    damaged(helper)
    puzzle(helper)
    library(helper, 'asm-9.11.1.jar', None)
    library(helper, 'asm-util-9.11.1.jar', None)
    library(helper, 'vineflower-1.12.0.jar', ['org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler', os.path.join(LIB, 'asm-9.11.1.jar')])
    library(helper, 'cfr-0.152.jar', ['org.benf.cfr.reader.Main', os.path.join(LIB, 'asm-9.11.1.jar'), '--outputdir'])
    similar(helper, 'asm-9.11.1.jar')
    similar(helper, 'vineflower-1.12.0.jar')
    kotlin(helper)
