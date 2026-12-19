"""Collects the licence texts of everything that ships in the app into src-tauri/resources/LICENSES.txt."""
import json, os, re, subprocess, sys
root = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
os.chdir(root)
read = lambda p: open(p, encoding='utf-8', errors='replace').read().replace('\r\n', '\n').strip()
texts = {}  # text -> names
def add(name, text): texts.setdefault(text, []).append(name)
def folder(name, path, license):
    files = [f for f in sorted(os.listdir(path)) if re.match(r'(?i)(licen[sc]e|copying|notice|third.?party)', f) and os.path.isfile(os.path.join(path, f))]
    for f in files: add(name, read(os.path.join(path, f)))
    if not files: add(name, f'Licence: {license}. The package has no licence file of its own.')

H = 'helper/licenses/'
add('ASM 9.11.1', read(H + 'ASM.txt'))
add('CFR 0.152', read(H + 'CFR.txt'))
apache = read(H + 'Vineflower.txt')
add('Vineflower 1.12.0 (https://github.com/Vineflower/vineflower)', apache)
add('Procyon 0.6.0 (https://github.com/mstrobel/procyon)', apache)
add('dex2jar 2.4.39, with parts of Android dx (https://github.com/ThexXTURBOXx/dex2jar)', apache)
add('dex2jar 2.4.39 notice', read(H + 'dex2jar-NOTICE.txt'))
add('CafeDude 2.6.7', read(H + 'CafeDude.txt'))
add('SLF4J 2.0.17', read(H + 'SLF4J.txt'))
add('Eclipse Compiler for Java 3.46.0, unmodified. Source: https://github.com/eclipse-jdt/eclipse.jdt.core', read(H + 'EPL-2.0.txt'))
add('Eclipse Temurin 25.0.5.1+2, unmodified. Source: https://github.com/adoptium/jdk25u', 'GPL 2.0 with Classpath Exception. The full texts are in the folder runtime/legal.')

seen, queue = set(), [(k, root) for k in json.load(open('package.json'))['dependencies']]
while queue:
    name, _ = queue.pop()
    if name in seen: continue
    seen.add(name)
    path = os.path.join('node_modules', name)
    if not os.path.isdir(path): continue
    info = json.load(open(os.path.join(path, 'package.json'), encoding='utf-8'))
    folder(f"{name} {info['version']}", path, info.get('license'))
    queue += [(d, root) for d in info.get('dependencies', {})]

meta = json.loads(subprocess.run(['cargo', 'metadata', '--format-version', '1', '--filter-platform', 'x86_64-pc-windows-msvc' if os.name == 'nt' else 'x86_64-unknown-linux-gnu', '--manifest-path', 'src-tauri/Cargo.toml'], capture_output=True, check=True).stdout)
packages = {p['id']: p for p in meta['packages']}
links = {n['id']: [d['pkg'] for d in n['deps'] if any(k['kind'] is None for k in d['dep_kinds'])] for n in meta['resolve']['nodes']}
own = meta['resolve']['root']
todo, crates = [own], set()
while todo:
    i = todo.pop()
    if i in crates: continue
    crates.add(i); todo += links[i]
for i in sorted(crates - {own}, key=lambda i: packages[i]['name']):
    p = packages[i]
    folder(f"{p['name']} {p['version']}", os.path.dirname(p['manifest_path']), p['license'])

out = 'src-tauri/resources/LICENSES.txt'
with open(out, 'w', encoding='utf-8', newline='\r\n') as f:
    f.write('Jarscanner IDE includes the software below. Each part keeps its own licence.\n')
    for text, names in texts.items():
        f.write('\n' + '=' * 80 + '\n' + '\n'.join(dict.fromkeys(names)) + '\n' + '-' * 80 + '\n' + text + '\n')
print(len(seen), 'npm packages,', len(crates) - 1, 'crates,', len(texts), 'texts,', os.path.getsize(out) // 1024, 'KB')
odd = sorted({packages[i]['license'] or '?' for i in crates - {own}})
print(odd)
