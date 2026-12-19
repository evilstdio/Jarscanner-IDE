"""Checks the editing tools on library JARs: python tools.py. The changed libraries are verified by Java itself."""
import os, re, subprocess, sys, tempfile, time, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Helper, load, HERE, JAVA

LIB = os.path.join(HERE, '..', 'lib')
WORK = tempfile.mkdtemp(prefix='jarscanner-ide-')


def changes(out):
    return out[0].decode(), out[2].decode(), dict(zip([p.decode() for p in out[3::2]], out[4::2]))


def written(jar, files, name):
    """The JAR with the changed files in place."""
    path = os.path.join(WORK, name)
    with zipfile.ZipFile(jar) as old, zipfile.ZipFile(path, 'w') as new:
        for entry in old.namelist():
            if entry not in files and not entry.startswith('META-INF/versions') and entry != 'module-info.class' and not entry.endswith('/'):
                new.writestr(entry, old.read(entry))
        for entry, data in files.items():
            if data:
                new.writestr(entry, data)
    return path


VERIFY = '''
import java.util.*; import java.util.zip.*;
public class Verify {
    public static void main(String[] a) throws Exception {
        int ok = 0, bad = 0;
        for (var e : Collections.list(new ZipFile(a[0]).entries())) {
            String n = e.getName();
            if (!n.endsWith(".class") || n.startsWith("META-INF") || n.equals("module-info.class")) continue;
            try { Class.forName(n.substring(0, n.length() - 6).replace('/', '.'), false, Verify.class.getClassLoader()).getDeclaredMethods();
                  java.lang.invoke.MethodHandles.lookup();
                  sun.misc.Unsafe.class.getName();
                  Class<?> c = Class.forName(n.substring(0, n.length() - 6).replace('/', '.'), false, Verify.class.getClassLoader());
                  java.lang.invoke.MethodHandles.privateLookupIn(c, java.lang.invoke.MethodHandles.lookup()).ensureInitialized(c); ok++; }
            catch (VerifyError | ClassFormatError | IncompatibleClassChangeError x) { bad++; if (bad < 8) System.out.println(n + ": " + x.toString().split("Current Frame")[0]); }
            catch (Throwable x) { ok++; }
        }
        System.out.println(ok + " classes fine, " + bad + " refused");
    }
}
'''


def verify(jar, *others):
    source = os.path.join(WORK, 'Verify.java')
    open(source, 'w').write(VERIFY)
    jdk = os.path.join(os.path.expanduser('~'), '.cache', 'jarscanner-ide', 'jdk-25.0.5.1+2', 'bin')
    if not os.path.exists(os.path.join(WORK, 'Verify.class')):
        subprocess.run([os.path.join(jdk, 'javac'), '-nowarn', source], check=True, capture_output=True)
    out = subprocess.run([os.path.join(jdk, 'java'), '-Xverify:all', '-cp', os.pathsep.join([jar, WORK, *others]), 'Verify', jar],
                         capture_output=True, text=True)
    return out.stdout.strip() or out.stderr[-600:]


def families(names):
    have = set(names)
    return [n for n in names if '$' not in n.rsplit('/', 1)[-1][1:] or n[:n.index('$', n.rindex('/') + 2)] + '.class' not in have]


def assemble(helper, name):
    jar = os.path.join(LIB, name)
    names = load(helper, jar)
    files, same, failed, start = {}, 0, 0, time.time()
    for path in families(names):
        text = helper.call('bytecode', path)[0].decode()
        if changes(helper.call('asm.build', '', path, text))[2] == {}:
            same += 1
                                                                                          
        forced = re.sub(r'(?m)^(    \S.*\(.*\{)$', r'\1\n        NOP', text)
        problems = helper.call('asm.check', path, forced)[0].decode()
        if 'error\t' in problems:
            failed += 1
            print('  ', path, problems.split('\n')[0])
            continue
        files.update(changes(helper.call('asm.build', '', path, forced))[2])
    print(name, len(files), 'classes assembled,', same, 'of', len(families(names)), 'unchanged when nothing was edited,', failed, 'failed,', round(time.time() - start, 1), 's')
    others = [os.path.join(LIB, o) for o in os.listdir(LIB) if o != name]
    print('   ', verify(written(jar, files, 'asm-' + name), *others))


def rename(helper, name, again):
    jar = os.path.join(LIB, name)
    names = load(helper, jar)
    rows, seen = [], 0
    for path in names:
        for line in helper.call('outline', path)[0].decode().splitlines():
            kind, owner, member, desc, access, _ = line.split('\t')
            seen += 1
            if kind == 'class' and '$' not in owner:
                rows.append(f'c\t{owner}\tq/z/K{seen}')
            elif kind != 'class' and not member.startswith(('<', 'lambda', 'values', 'valueOf')):
                rows.append(f'{kind[0]}\t{owner}\t{member}\t{desc}\tr{seen}')
    start = time.time()
    note, total, files = changes(helper.call('rename', '', '\n'.join(rows)))
    print(name, note, round(time.time() - start, 1), 's')
    print('   ', verify(written(jar, files, 'renamed-' + name), *[os.path.join(LIB, o) for o in os.listdir(LIB) if o != name]))
    for style in ('Tiny v2', 'Tiny v1', 'SRG', 'TSRG', 'ProGuard', 'Enigma'):
        text = helper.call('mapping.export', style, total)[0]
        back = helper.call('mapping.read', text)[0].decode()
        a, b = set(total.splitlines()), set(back.splitlines())
        classes = {r for r in a if r[0] == 'c'}
        print('   ', style, len(text), 'bytes, read back', len(a & b), 'of', len(a), 'rows,', len(classes & b), 'of', len(classes), 'classes')


def main():
    helper = Helper()
    for name in ('asm-9.11.1.jar', 'asm-util-9.11.1.jar', 'procyon-compilertools-0.6.0.jar', 'vineflower-1.12.0.jar', 'dex-translator-2.4.39.jar'):
        assemble(helper, name)
    for name in ('asm-9.11.1.jar', 'procyon-compilertools-0.6.0.jar', 'vineflower-1.12.0.jar'):
        rename(helper, name, True)


if __name__ == '__main__':
    main()
