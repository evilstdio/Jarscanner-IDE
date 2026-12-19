"""Checks scripts, plugins and running programs: python live.py"""
import io, os, struct, subprocess, sys, time, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import JARS, JAVA, HERE, Helper
from tools import LIB, WORK, changes
from clean import JDK


def runner(*blobs):
    data = struct.pack('>ii', 1, len(blobs))
    for b in blobs:
        b = b.encode() if isinstance(b, str) else b
        data += struct.pack('>i', len(b)) + b
    out = subprocess.run([JAVA, '-cp', JARS, 'org.jarscanner.ide.Runner'], input=data, capture_output=True).stdout
    ident, ok, count = struct.unpack('>ibi', out[:9])
    at, parts = 9, []
    for _ in range(count):
        n = struct.unpack('>i', out[at:at + 4])[0]
        parts.append(out[at + 4:at + 4 + n])
        at += 4 + n
    return ok, parts


def main():
    jar = []
    with zipfile.ZipFile(os.path.join(LIB, 'asm-9.11.1.jar')) as z:
        for n in z.namelist():
            if not n.endswith('/'):
                jar += [n, z.read(n)]
    for code in ('log(workspace.classes().size() + " classes");\nClassNode t = workspace.type("org.objectweb.asm.Label");\nt.sourceFile = "Hi.java";\nworkspace.update(t);\nworkspace.renameClass("org/objectweb/asm/Label", "org/objectweb/asm/Etikett");',
                 'int x = "a";', 'int[] a = {};\nlog(a[3]);',
                 '/** @name Whole */\nimport org.jarscanner.ide.Workspace;\npublic class Mine {\n  public void run(Workspace w) { w.log("hello " + w.files().size()); w.write("note.txt", "hi"); }\n}',
                 'workspace.clean();\nlog(workspace.source("org/objectweb/asm/Label").length() > 100);'):
        ok, parts = runner('script', '', code, '', *jar)
        print(ok, parts[0].decode().strip().replace('\n', ' | '), len(parts) // 2, 'files', parts[1].decode().strip() if ok else '')

               
    src = os.path.join(WORK, 'plugin')
    os.makedirs(src, exist_ok=True)
    open(os.path.join(src, 'Hello.java'), 'w').write('import org.jarscanner.ide.*; public class Hello implements Plugin { public String name() { return "Hello"; } public void run(Workspace w) { w.write("hello.txt", "x"); } }')
    subprocess.run([os.path.join(JDK, 'javac'), '-cp', JARS, '-d', src, os.path.join(src, 'Hello.java')], check=True)
    made = os.path.join(WORK, 'plugin.jar')
    with zipfile.ZipFile(made, 'w') as z:
        z.write(os.path.join(src, 'Hello.class'), 'Hello.class')
        z.writestr('META-INF/services/org.jarscanner.ide.Plugin', 'Hello\n')
    print(runner('plugins', '', made))
    ok, parts = runner('plugin', '', made, '0', *jar)
    print(ok, parts[0], parts[3:])

                                                             
    out = os.path.join(WORK, 'live')
    subprocess.run([os.path.join(JDK, 'javac'), '--release', '8', '-nowarn', '-d', out, os.path.join(HERE, 'samples', 'Live.java')], check=True, capture_output=True)
    program = subprocess.Popen([os.path.join(JDK, 'java'), '-cp', out, 'Live'], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    helper = Helper()
    time.sleep(1)
    found = helper.call('attach.list')[0].decode()
    print(found)
    assert f'{program.pid}\tLive' in found
    missing, data = helper.call('attach.open', str(program.pid))
    z = zipfile.ZipFile(io.BytesIO(data))
    print('not readable:', missing, z.namelist())
    helper.call('reset')
    helper.call('put', 'Live.class', z.read('Live.class'))
    text = helper.call('bytecode', 'Live.class')[0].decode().replace('LDC "before"', 'LDC "after"')
    files = changes(helper.call('asm.build', '', 'Live.class', text))[2]
    helper.call('attach.send', 'Live.class', files['Live.class'])
    time.sleep(.3)
    bad = text.replace('static word()', 'static words()').replace('Live.word ()', 'Live.words ()')
    files = changes(helper.call('asm.build', '', 'Live.class', bad))[2]
    print(helper.call('attach.send', 'Live.class', files['Live.class'], fail=True))
    helper.call('attach.close')
    print(program.communicate()[0].decode().split().count('after'), 'lines after the change; ended by itself with', program.returncode)


main()
