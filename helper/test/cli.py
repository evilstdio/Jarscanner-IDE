"""Checks the command line and the MCP server: python cli.py"""
import json, os, shutil, subprocess, sys, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import JARS, JAVA, HERE
from tools import LIB, WORK, verify
from clean import JDK

ASM = os.path.join(LIB, 'asm-9.11.1.jar')
CLI = [JAVA, '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-cp', JARS, 'org.jarscanner.ide.Cli']


def cli(*args, show=6):
    done = subprocess.run(CLI + list(args), capture_output=True, encoding='utf-8')
    text = (done.stdout + done.stderr).strip().split('\n')
    print('>', ' '.join(os.path.basename(a) for a in args), f'[{done.returncode}]')
    for line in text[:show]:
        print('   ', line[:170])
    return done.stdout


def main():
    out = os.path.join(WORK, 'cli')
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out)
    p = lambda n: os.path.join(out, n)
    cli('help', show=3)
    cli('nonsense')
    cli('summary', 'missing.jar')
    cli('summary', ASM)
    cli('classes', ASM, 'Visitor')
    cli('decompile', ASM, 'org.objectweb.asm.Label', show=4)
    cli('decompile', ASM, '-o', p('src'))
    open(p('label.jasm'), 'w', encoding='utf-8', newline='\n').write(cli('bytecode', ASM, 'org.objectweb.asm.Label', show=2))
    cli('assemble', ASM, 'org.objectweb.asm.Label', p('label.jasm'), '-o', p('same.jar'))
    cli('strings', ASM, 'java/lang')
    cli('numbers', ASM, '0xCAFEBABE')
    cli('code', ASM, 'INVOKEVIRTUAL java/lang/String.hashCode')
    cli('usages', ASM, 'putByte', show=3)
    cli('usages', ASM, 'Handler', show=3)
    cli('deobfuscate', ASM, '-o', p('clean.jar'))
    cli('autorename', ASM, '--rules', 'all=true', '-o', p('named.jar'), '--names', p('names.tiny'))
    cli('deobfuscate', ASM, '-o', p('clean.jar'))
    cli('compare', ASM, p('named.jar'), show=3)
    open(p('s.java'), 'w').write('log(workspace.classes().size());\nworkspace.delete("module-info.class");')
    cli('script', ASM, p('s.java'), '-o', p('script.jar'))
    for n in ('same.jar', 'clean.jar', 'named.jar', 'script.jar'):
        print(n, verify(p(n)))
                                                                    
    sys.argv = ['']
    from check import Helper
    blobs = []
    with zipfile.ZipFile(ASM) as z:
        for n in z.namelist():
            if n.endswith('.class') and n != 'module-info.class':
                blobs += [n, z.read(n)]
    h = Helper()
    with zipfile.ZipFile(p('app.apk'), 'w') as z:
        z.writestr('classes.dex', h.call('dex.write', b'', *blobs)[0])
        z.writestr('resources.arsc', b'x')
    cli('summary', p('app.apk'))
    text = cli('bytecode', p('app.apk'), 'org.objectweb.asm.Label', show=2)
    open(p('label.jasm'), 'w', encoding='utf-8', newline='\n').write(text.replace('public class', 'final public class', 1))
    cli('assemble', p('app.apk'), 'org.objectweb.asm.Label', p('label.jasm'), '-o', p('app2.apk'))
    cli('bytecode', p('app2.apk'), 'org.objectweb.asm.Label', show=3)

    requests = [('initialize', {'protocolVersion': '2025-06-18'}), ('tools/list', {}), ('tools/call', {'name': 'decompile', 'arguments': {'class': 'x'}}),
                ('tools/call', {'name': 'open_jar', 'arguments': {'path': ASM}}), ('tools/call', {'name': 'search', 'arguments': {'kind': 'strings', 'query': 'ASM'}}),
                ('tools/call', {'name': 'decompile', 'arguments': {'class': 'org.objectweb.asm.MethodWriter'}}), ('tools/call', {'name': 'decompile', 'arguments': {}}), ('what', {})]
    lines = ['{"jsonrpc":"2.0","method":"notifications/initialized"}'] + [json.dumps({'jsonrpc': '2.0', 'id': i, 'method': m, 'params': a}) for i, (m, a) in enumerate(requests)] + ['{broken']
    done = subprocess.run(CLI + ['mcp'], input='\n'.join(lines) + '\n', capture_output=True, encoding='utf-8')
    answers = [json.loads(line) for line in done.stdout.splitlines()]
    assert len(answers) == len(requests) + 1, len(answers)
    for a in answers:
        print(json.dumps(a)[:150], '…', len(json.dumps(a)))


main()
