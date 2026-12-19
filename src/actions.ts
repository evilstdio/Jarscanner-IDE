import { getCurrentWindow } from '@tauri-apps/api/window'
import { open as pickFile, save as pickTarget } from '@tauri-apps/plugin-dialog'
import { api, type Edit, type Jar } from './api'
import { mark, problems } from './bytecode'
import { bytecodeOf, dropBytecode, flush, forget, forgetAll, load, loadBytecode, modelOf, refresh, textOf } from './docs'
import { destination } from './java'
import { choiceLines, commands, definitions, readChoices, readSettings, readShortcuts, readSnippets, type Category, type Command, type SettingKey, type Settings } from './settings'
import { activeTab, get, layoutDefaults, set, type Dialog, type LogLine, type Panel, type Side, type Tab, type ToolSection, type View } from './store'
import { declaredAt, lineFor, localAt, readHits, symbolsAt, titleOf, type Symbol } from './symbols'
import { ancestors, fileName, isClass, outerOf, parentOf, shownName } from './tree'
import { currentEditor } from './ui/editorRef'

                     

export function toast(text: string, kind: '' | 'bad' = '', action?: { label: string; run: () => void }) {
  set({ toast: { text, kind, action, id: Date.now() + Math.random() } })
}
export const fail = (error: unknown) => toast(String(error).replace(/^Error: /, ''), 'bad')

export function log(text: string, kind: LogLine['kind'] = '') {
  const time = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' })
  set((s) => ({ log: [...s.log.slice(-999), { time, text, kind }] }))
}

export const ask = (dialog: Omit<Dialog, 'answer'>) =>
  new Promise<string | null>((resolve) => {
    get().dialog?.answer(null)
    set({ menu: null, palette: null, dialog: { ...dialog, answer: (value) => (set({ dialog: null }), resolve(value)) } })
  })

export const plural = (count: number, word: string) => `${count.toLocaleString('en')} ${word}${count === 1 ? '' : word.endsWith('s') ? 'es' : 's'}`

                                       

let saving = 0
export function persist() {
  clearTimeout(saving)
  saving = window.setTimeout(() => {
    const { settings, shortcuts, recent, layout, ready, choices, snippets, plugins } = get()
    if (!ready) return
    const changed = Object.fromEntries(definitions.filter((d) => settings[d.key] !== readSettings(null)[d.key]).map((d) => [d.key, settings[d.key]]))
    const keys = Object.fromEntries(Object.entries(shortcuts).filter(([id, value]) => commands[id as Command][1] !== value))
    api.saveSettings({ settings: changed, shortcuts: keys, recent, layout, choices, snippets, plugins }).catch(fail)
  }, 400)
}

export function change<K extends SettingKey>(key: K, value: Settings[K]) {
  if (get().settings[key] === value) return
  set((s) => ({ settings: { ...s.settings, [key]: value } }))
  persist()
  if (key === 'engine') void refresh()
}

                                                                                           
export function choose(engine: string, key: string, value: string) {
  set((s) => {
    const chosen = { ...s.choices[engine] }
    if (value) chosen[key] = value
    else delete chosen[key]
    return { choices: { ...s.choices, [engine]: chosen } }
  })
  persist()
  clearTimeout(choosing)
  choosing = window.setTimeout(() => get().jar && void refresh(), 500)
}
let choosing = 0

export async function start() {
  const saved = ((await api.loadSettings().catch(() => null)) ?? {}) as Record<string, unknown>
  const layout = { ...layoutDefaults }
  for (const key of Object.keys(layout) as (keyof typeof layout)[]) {
    const value = (saved.layout as typeof layout)?.[key]
    if (typeof value === 'number' && value > 0 && value < 4000) layout[key] = value
  }
  const recent = Array.isArray(saved.recent) ? saved.recent.filter((p): p is string => typeof p === 'string').slice(0, 10) : []
  set({ settings: readSettings(saved.settings), shortcuts: readShortcuts(saved.shortcuts), recent, layout, ready: true, choices: readChoices(saved.choices), snippets: readSnippets(saved.snippets), plugins: Array.isArray(saved.plugins) ? saved.plugins.filter((p): p is string => typeof p === 'string') : [] })
  void refreshAccount()
  const file = await api.startFile().catch(() => null)
  if (file) await openJar(file)
  else if (get().settings.reopen && recent[0] && !isLink(recent[0])) await openJar(recent[0], true)
}

                    

export const isLink = (path: string) => /^https?:\/\//i.test(path)
                                                  
export const baseName = (path: string) => (isLink(path) ? path.replace(/[?#].*$/, '').replace(/\/+$/, '') : path).split(/[\\/]/).at(-1) || path

                                                                                    
export async function leave(): Promise<boolean> {
  await flush()
  if (!get().jar?.unsaved && !get().bytecode.length) return true
  const choice = await ask({
    title: 'Save your changes?',
    text: `${get().jar!.name} has changes that aren’t in a saved copy yet. They are lost if you don’t save them.`,
    buttons: [{ label: 'Don’t save', value: 'drop', kind: 'danger' }, { label: 'Cancel', value: '' }, { label: 'Save copy', value: 'save', kind: 'main' }],
  })
  if (choice === 'save') return saveCopy()
  return choice === 'drop'
}

export async function chooseJar() {
  const path = await pickFile({ multiple: false, filters: [{ name: 'Java and Android files', extensions: ['jar', 'zip', 'war', 'ear', 'jmod', 'class', 'apk', 'aar', 'dex'] }, { name: 'All files', extensions: ['*'] }] })
  if (path) await openJar(path)
}

export async function openJar(path: string, silent = false) {
  if (!(await leave())) return
  await enter(() => (isLink(path) ? api.openLink(path) : api.openJar(path)), isLink(path) ? 'Downloading' : 'Opening', path, silent)
}

export async function openProgram(id: string, name: string) {
  if (!(await leave())) return
  await enter(() => api.openProgram(id, name), 'Reading the program')
  if (get().jar?.live) set({ tools: null })
}

async function enter(open: () => Promise<Jar>, busy: string, path?: string, silent = false) {
  set({ busy })
  try {
    const jar = await open()
    forgetAll()
    set((s) => ({
      frame: null, javaBox: false, jar, tabs: [], active: '', closed: [], target: null, naming: null, selected: '', report: null, issues: [], usages: null, strings: null, results: false,
      open: firstFolders(jar), log: [], panel: s.panel === 'output' || !s.panel ? s.panel : null, side: s.side ?? 'files',
      recent: path ? [path, ...s.recent.filter((p) => p !== path)].slice(0, 10) : s.recent,
    }))
    places = []
    place = -1
    persist()
    const classes = jar.entries.filter((e) => isClass(e.path)).length
    log(`Opened ${jar.path}`)
    log(`${plural(jar.entries.length, 'file')}, ${plural(classes, 'class')}${jar.containers.length ? `, ${plural(jar.containers.length, 'JAR')} inside` : ''}`)
    if (jar.unreadable.length) log(`${plural(jar.unreadable.length, 'file')} could not be read: ${jar.unreadable.slice(0, 20).join(', ')}`, 'warn')
    void getCurrentWindow().setTitle(`${jar.name} - Jarscanner IDE`)
  } catch (error) {
    set((s) => ({ recent: silent ? s.recent.filter((p) => p !== path) : s.recent }))
    if (!silent) fail(error)
  } finally {
    set({ busy: '' })
  }
}

                                                                
function firstFolders(jar: Jar): Set<string> {
  const open = new Set<string>()
  const main = jar.entries.find((e) => isClass(e.path) && !e.path.includes('!/') && !e.path.startsWith('META-INF/'))
  if (main && jar.entries.length < 400) ancestors(main.path).forEach((p) => open.add(p))
  return open
}

export async function closeJar() {
  if (!get().jar || !(await leave())) return
  await api.closeJar()
  forgetAll()
  set({ tools: null, frame: null, jar: null, tabs: [], active: '', report: null, results: false, panel: null, issues: [], usages: null, strings: null, log: [] })
  void getCurrentWindow().setTitle('Jarscanner IDE')
}

                            

let places: { id: string; path: string; line: number }[] = []
let place = -1

function remember() {
  const tab = activeTab()
  if (!tab || tab.diff) return
  const here = { id: tab.id, path: tab.path, line: get().cursor.line }
  const last = places[place]
  if (last?.id === here.id && Math.abs(last.line - here.line) < 8) {
    places[place] = here
    return
  }
  places = [...places.slice(0, place + 1), here].slice(-100)
  place = places.length - 1
}

export function travel(step: number) {
  if (step < 0 && place === places.length - 1) remember()
  const next = places[place + step]
  if (!next || !get().jar?.entries.some((e) => e.path === next.path)) return
  place += step
  openFile(next.path, { line: next.line, history: false })
}

type OpenOptions = { line?: number; column?: number; text?: string; insn?: number; symbol?: Symbol; bytecode?: boolean; keep?: boolean; history?: boolean; diff?: boolean }

export function openFile(path: string, options: OpenOptions = {}) {
  const outer = outerOf(path)
  if (outer && get().jar?.entries.some((e) => e.path === outer)) path = outer
  const id = options.diff ? `${path}?diff` : path
  if (options.history !== false) remember()
  set((s) => {
    let tabs = s.tabs
    if (!tabs.some((t) => t.id === id)) {
      const tab: Tab = { id, path, view: options.bytecode ? 'bytecode' : 'java', preview: !options.keep && !options.diff, diff: !!options.diff }
      const at = tabs.findIndex((t) => t.preview)
                                                                               
      if (tab.preview && at >= 0) {
        const old = tabs[at]
        queueMicrotask(() => release(old.path))
        tabs = tabs.map((t, i) => (i === at ? tab : t))
      } else {
        const here = tabs.findIndex((t) => t.id === s.active)
        tabs = [...tabs.slice(0, here + 1), tab, ...tabs.slice(here + 1)]
      }
    } else if (options.keep) {
      tabs = tabs.map((t) => (t.id === id ? { ...t, preview: false } : t))
    }
                                                                 
    const goes = options.line || options.text || options.symbol || options.insn !== undefined
    if (goes) tabs = tabs.map((t) => (t.id === id && t.view !== 'split' && isClass(path) ? { ...t, view: options.bytecode ? 'bytecode' : 'java' } : t))
    return {
      tabs, active: id, selected: path, palette: null,
      target: goes ? { path, line: options.line, column: options.column, text: options.text, insn: options.insn, symbol: options.symbol, bytecode: options.bytecode, nonce: Date.now() + Math.random() } : s.target?.path === path ? s.target : null,
    }
  })
  if (!options.diff) void load(path).then(() => place < 0 && remember())
}

                                                                                                         
function release(path: string) {
  void flush().then(() => {
    if (!get().tabs.some((t) => t.path === path)) forget(path)
  })
}

export function closeTabs(ids: string[]) {
  const gone = get().tabs.filter((t) => ids.includes(t.id))
  if (!gone.length) return
  set((s) => {
    const index = s.tabs.findIndex((t) => t.id === s.active)
    const tabs = s.tabs.filter((t) => !ids.includes(t.id))
    const active = tabs.some((t) => t.id === s.active) ? s.active : ((tabs[index] ?? tabs.at(-1))?.id ?? '')
    return { tabs, active, closed: [...s.closed, ...gone].slice(-30) }
  })
  for (const tab of gone) release(tab.path)
}

export function reopenTab() {
  const closed = [...get().closed]
  while (closed.length) {
    const tab = closed.pop()!
    if (get().jar?.entries.some((e) => e.path === tab.path)) {
      set({ closed })
      return openFile(tab.path, { keep: true, diff: tab.diff })
    }
  }
}

export function stepTab(step: number) {
  const { tabs, active } = get()
  if (!tabs.length) return
  const next = tabs[(tabs.findIndex((t) => t.id === active) + step + tabs.length) % tabs.length]
  openFile(next.path, { diff: next.diff })
}

                                                                                                    
function pick(found: Symbol[], then: (symbol: Symbol) => unknown) {
  if (found.length === 1) return void then(found[0])
  const editor = currentEditor()
  const at = editor?.getPosition()
  const spot = at && editor!.getScrolledVisiblePosition(at)
  const box = editor?.getDomNode()?.getBoundingClientRect()
  set({ menu: { x: (box?.left ?? 200) + (spot?.left ?? 0), y: (box?.top ?? 200) + (spot?.top ?? 0) + (spot?.height ?? 0) + 2, items: found.slice(0, 40).map((s) => ({ label: titleOf(s), run: () => void then(s) })) } })
}

                                                    
export async function symbolsHere(at?: { lineNumber: number; column: number } | null): Promise<Symbol[]> {
  const editor = currentEditor()
  const tab = activeTab()
  const place = at ?? editor?.getPosition()
  if (!editor || !tab || !place || !isClass(tab.path)) return []
  return symbolsAt(tab.path, place, editor.getModel()?.getLanguageId() === 'bytecode')
}

export async function follow(symbol: Symbol, bytecode = false) {
  try {
    const place = await declaredAt(symbol)
    if (place) openFile(place.path, { symbol, insn: place.insn, bytecode })
    else toast(`${titleOf(symbol)} isn’t part of this JAR`)
  } catch (error) {
    fail(error)
  }
}

                                      
export async function goDefinition(at: { lineNumber: number; column: number } | null) {
  const tab = activeTab()
  const model = currentEditor()?.getModel()
  if (!at || !tab || !model) return
  const bytecode = model.getLanguageId() === 'bytecode'
  const java = modelOf(tab.path)
  const local = !bytecode && java && localAt(java, at)
  if (local) return openFile(tab.path, { line: local.line, column: local.column })
  const found = /^import /.test(model.getLineContent(at.lineNumber)) ? [] : await symbolsHere(at)
  if (found.length) return pick(found, (s) => follow(s, bytecode))
  const to = !bytecode && destination(tab.path, at.lineNumber, at.column)
  if (to) openFile(to.path, { line: to.line, column: to.column, text: to.member && `\0${to.member}` })
}

export const changeView = (view: View) => set((s) => ({ tabs: s.tabs.map((t) => (t.id === s.active ? { ...t, view } : t)) }))

export function reveal(path: string) {
  set((s) => ({ side: 'files', selected: path, open: new Set([...s.open, ...ancestors(path)]) }))
}

                   

export const showSide = (side: Side) => {
  set((s) => ({ side: s.side === side ? null : side }))
  if (get().side === 'strings') void loadStrings()
}
export const openSide = (side: Side) => {
  set({ side })
  if (side === 'strings') void loadStrings()
}
export const showPanel = (panel: Panel) => set((s) => ({ panel: s.panel === panel ? null : panel }))

export async function loadStrings() {
  const { jar, strings } = get()
  if (!jar || strings) return
  await api.strings().then((list) => set({ strings: list }), fail)
}

                  

function applied(edit: Edit, undo = true) {
  set({ jar: edit.tree })
  if (edit.note && undo) log(edit.note)
}

export function startNaming(mode: 'file' | 'folder', at?: string) {
  const { jar, selected } = get()
  if (!jar) return
  const from = at ?? selected
  const entry = jar.entries.find((e) => e.path === from)
  const container = jar.containers.includes(from)
  const parent = container ? `${from}!` : entry ? folderOf(from) : from
  set((s) => ({
    side: 'files',
    open: new Set([...s.open, ...(container ? [from] : []), ...(parent && !container ? [parent] : []), ...ancestors(`${parent}/x`)]),
    naming: { mode, parent, value: mode === 'file' ? 'NewClass.java' : 'newfolder' },
  }))
}

                                                                                  
const folderOf = (path: string) => path.slice(0, Math.max(0, path.lastIndexOf('/')))
const within = (parent: string, name: string) => (parent ? `${parent}/${name}` : name)

export function startRename(path: string) {
  reveal(path)
  set({ naming: { mode: 'rename', path, parent: folderOf(path), value: shownName(path) } })
}

                                                                                    
export async function finishNaming(value: string): Promise<string> {
  const naming = get().naming
  const name = value.trim().replaceAll('\\', '/')
  if (!naming) return ''
  if (naming.mode === 'rename' && name === shownName(naming.path!)) {
    set({ naming: null })
    return ''
  }
  const path = within(naming.parent, name)
  try {
    await flush()
    if (naming.mode === 'rename') {
      const from = naming.path!
      const edit = await api.rename(from, path)
      const entry = edit.tree.entries.some((e) => e.path === edit.path)
      const move = (p: string) => (p === from ? edit.path : p.startsWith(`${from}/`) || p.startsWith(`${from}!/`) ? edit.path + p.slice(from.length) : p)
                                                                                     
      for (const p of Object.keys(get().docs)) if (move(p) !== p) forget(p)
      set((s) => ({
        naming: null, selected: edit.path, jar: edit.tree,
        tabs: s.tabs.map((t) => ({ ...t, path: move(t.path), id: move(t.path) + (t.diff ? '?diff' : '') })),
        active: s.active && move(s.active.replace(/\?diff$/, '')) + (s.active.endsWith('?diff') ? '?diff' : ''),
        open: new Set([...s.open].map(move)),
      }))
      for (const t of get().tabs) void load(t.path)
      await refresh()
      log(`Renamed ${shownName(from)} to ${entry ? shownName(edit.path) : fileName(edit.path)}${edit.note ? `. ${edit.note}` : ''}`)
      toast(edit.note ? `Renamed. ${edit.note}.` : 'Renamed', '', { label: 'Undo', run: undoFiles })
    } else {
      const edit = await api.create(naming.mode === 'folder' ? `${path}/` : path)
      applied(edit)
      set((s) => ({ naming: null, selected: edit.path, open: new Set([...s.open, ...ancestors(edit.path)]) }))
      if (naming.mode === 'file') openFile(edit.path, { keep: true })
    }
    return ''
  } catch (error) {
    return String(error)
  }
}

export async function remove(paths: string[]) {
  if (!get().jar || !paths.length) return
  const name = paths.length === 1 ? shownName(paths[0]) : plural(paths.length, 'item')
  if (get().settings.askDelete) {
    const choice = await ask({ title: `Delete ${name}?`, text: 'It is left out of the patched copy. The original JAR doesn’t change, and you can undo this.', buttons: [{ label: 'Cancel', value: '' }, { label: 'Delete', value: 'yes', kind: 'danger' }] })
    if (choice !== 'yes') return
  }
  try {
    await flush()
    set({ jar: await api.remove(paths), selected: parentOf(paths[0]) })
    await refresh()
    toast(`Deleted ${name}`, '', { label: 'Undo', run: undoFiles })
  } catch (error) {
    fail(error)
  }
}

export async function duplicate(path: string) {
  try {
    await flush()
    let source: string | undefined
    if (isClass(path)) {
      await load(path)
      source = textOf(path)
      if (!source) throw get().docs[path]?.error ?? 'This class can’t be read.'
    }
    const edit = await api.duplicate(path, source)
    applied(edit)
    openFile(edit.path, { keep: true })
  } catch (error) {
    fail(error)
  }
}

export async function undoFiles() {
  try {
    await flush()
    const edit = await api.undo()
    set({ jar: edit.tree })
    await refresh()
    toast(`Undone: ${edit.note}`)
  } catch (error) {
    fail(error)
  }
}

export async function revert(path: string) {
  try {
    await flush()
    set({ jar: await api.revert(path) })
    set((s) => ({ issues: s.issues.filter((i) => i.path !== path), tabs: s.tabs.filter((t) => !(t.diff && t.path === path)) }))
    await refresh()
    toast(`Restored ${shownName(path)}`, '', { label: 'Undo', run: undoFiles })
  } catch (error) {
    fail(error)
  }
}

export async function exportFile(path?: string) {
  const file = path ?? activeTab()?.path
  if (!file) return
  const to = await pickTarget({ defaultPath: fileName(file) })
  if (to) await api.exportFile(file, to).then(() => toast(`Saved ${fileName(file)}`), fail)
}

export async function addLibraries() {
  const picked = await pickFile({ multiple: true, filters: [{ name: 'Java archives', extensions: ['jar', 'zip'] }] })
  if (!picked?.length) return
  const libraries = [...new Set([...get().libraries, ...picked])]
  set({ busy: 'Reading libraries' })
  try {
    const count = Number(await api.setLibraries(libraries))
    set({ libraries })
    log(`Using ${plural(libraries.length, 'library JAR')} with ${plural(count, 'class')}`)
    toast(`${plural(picked.length, 'library JAR')} added`)
  } catch (error) {
    fail(error)
  } finally {
    set({ busy: '' })
  }
}

                           

export async function build(quiet = false): Promise<boolean> {
  if (!get().jar || get().busy) return false
  await flush()
  set({ busy: 'Building' })
  const started = performance.now()
  try {
    const { java } = get().settings
    const result = await api.build(java === 'Same as original' ? 'auto' : java)
    if (!result.built) {
      if (get().bytecode.length) return await assemble(quiet)
      if (!quiet) toast('Nothing to build. Your edits are already in.')
      return true
    }
    set((s) => ({ issues: result.issues, jar: result.tree ?? s.jar }))
    const errors = result.issues.filter((i) => i.severity === 'error').length
    const time = `${((performance.now() - started) / 1000).toFixed(1)} s`
    if (!result.ok) {
      log(`Build failed with ${plural(errors, 'error')}`, 'bad')
      set({ panel: 'problems' })
      const first = result.issues.find((i) => i.severity === 'error')!
      openFile(first.path, { line: first.line, column: first.from, keep: true })
      return false
    }
    log(`Built ${plural(result.built, 'class')} for Java ${result.java} in ${time}`, 'good')
    if (result.guessed !== '0') log(`${plural(Number(result.guessed), 'missing library type')} worked out from the original code`)
    set((s) => ({ strings: null, panel: s.panel === 'problems' && !result.issues.length ? null : s.panel }))
    if (get().bytecode.length) return await assemble(quiet)
    void refresh()
    if (!quiet) toast(`Built ${plural(result.built, 'class')}`)
    return true
  } catch (error) {
    log(`Build stopped: ${error}`, 'bad')
    fail(error)
    return false
  } finally {
    set({ busy: '' })
  }
}

                                         
async function assemble(quiet: boolean): Promise<boolean> {
  const paths = get().bytecode
  const texts = paths.map((path) => bytecodeOf(path)?.model.getValue() ?? '')
  const found = (await Promise.all(paths.map((path, i) => problems(path, texts[i])))).flat()
  paths.forEach((path) => {
    const entry = bytecodeOf(path)
    if (entry) mark(entry.model, found.filter((i) => i.path === path))
  })
  set((s) => ({ issues: [...s.issues.filter((i) => !i.bytecode), ...found] }))
  const first = found.find((i) => i.severity === 'error')
  if (first) {
    log(`Build failed with ${plural(found.filter((i) => i.severity === 'error').length, 'error')} in bytecode`, 'bad')
    set({ panel: 'problems' })
    openFile(first.path, { line: first.line, column: first.from, bytecode: true, keep: true })
    return false
  }
  for (const [i, path] of paths.entries()) {
    const edit = await api.apply('asm.build', [path, texts[i]], `Edit bytecode of ${shownName(path)}`)
    dropBytecode(path, false)
    set({ jar: edit.tree })
    await loadBytecode(path).catch(() => null)
  }
  set((s) => ({ strings: null, panel: s.panel === 'problems' && !s.issues.length ? null : s.panel }))
  log(`Built the bytecode of ${plural(paths.length, 'class')}`, 'good')
  await refresh()
  if (!quiet) toast(`Built ${plural(paths.length, 'class')}`)
  return true
}

export async function saveCopy(): Promise<boolean> {
  const jar = get().jar
  if (!jar) return false
  await flush()
  if (hasDrafts() && !(await build(true))) {
    toast('Fix the build errors first, then save.', 'bad')
    return false
  }
  const { suffix, dropSignatures } = get().settings
                                                                        
  const from = /^[a-z]:|^\\\\|^\//i.test(jar.path) ? jar.path : /\.\w{2,4}$/.test(jar.name) ? jar.name : `${jar.name.replace(/[\\/:*?"<>|]/g, ' ').trim() || 'program'}.jar`
  const dot = from.lastIndexOf('.')
  const cut = dot > Math.max(from.lastIndexOf('\\'), from.lastIndexOf('/')) ? dot : from.length
  const safe = suffix.replace(/[\\/:*?"<>|]/g, '') || '-patched'
  const target = await pickTarget({ defaultPath: `${from.slice(0, cut)}${safe}${from.slice(cut)}`, filters: [{ name: 'Java archive', extensions: [from.slice(dot + 1) || 'jar'] }] })
  if (!target) return false
  set({ busy: 'Saving' })
  try {
    if (!dropSignatures && get().jar!.changes.length && (await api.isSigned())) log('This JAR is signed and was edited, so Java may refuse to load the copy', 'warn')
    set({ jar: await api.saveCopy(target, dropSignatures) })
    log(`Saved ${target}`, 'good')
    if (jar.android) log('Android only installs this copy after you sign it, for example with apksigner', 'warn')
    toast(`Saved ${baseName(target)}${jar.android ? '. Sign it before installing.' : ''}`)
    return true
  } catch (error) {
    fail(error)
    return false
  } finally {
    set({ busy: '' })
  }
}

let stopDecompiling = false
export async function decompileAll() {
  const jar = get().jar
  if (!jar || get().busy) return
  stopDecompiling = false
  const { engine, fallback, timeLimit } = get().settings
  const options = choiceLines(get().choices)
  const paths = jar.entries.map((e) => e.path).filter((p) => isClass(p) && outerOf(p) === null)
  let failed = 0
  for (const [index, path] of paths.entries()) {
    if (stopDecompiling || get().jar?.path !== jar.path) break
    if (index % 10 === 0) set({ busy: `Decompiling ${index.toLocaleString('en')} of ${paths.length.toLocaleString('en')}` })
    await api.decompile(path, engine, fallback, timeLimit, options).catch(() => failed++)
  }
  set({ busy: '' })
  if (!stopDecompiling) log(`Decompiled ${plural(paths.length - failed, 'class')}${failed ? `, ${failed} failed` : ''}. Search now covers all code.`, failed ? 'warn' : 'good')
}
export const stopWork = () => {
  stopDecompiling = true
  if (get().busy.startsWith('Running ')) void api.stopScript()
}

export async function usesOf(symbol: Symbol) {
  const name = titleOf(symbol)
  set({ panel: 'usages', usages: { name, hits: [], loading: true } })
  const hits = await api.tool('uses', lineFor(symbol)).then(([text]) => readHits(text), (error) => (fail(error), []))
  if (get().usages?.name === name) set({ usages: { name, hits, loading: false } })
}

                                                   
export async function findUsages(name: string) {
  if (!name) return
  await flush()
  const found = await symbolsHere()
  if (found.length) return pick(found, usesOf)
  set({ panel: 'usages', usages: { name, hits: [], loading: true } })
  const hits = await api.usages(name).catch((error) => (fail(error), []))
  if (get().usages?.name === name) set({ usages: { name, hits, loading: false } })
}

                                      

export const hasDrafts = () => !!get().bytecode.length || !!get().jar?.changes.some((c) => c.kind === 'edited' || c.kind === 'new')

                                                                                                                        
export async function applyChange(work: () => Promise<Edit>, busy: string, renamed: Record<string, string> = {}, report: (problem: string) => void = fail): Promise<Edit | null> {
  if (get().busy) return toast(`${get().busy}. Try again when that’s done.`), null
  await flush()
  if (hasDrafts() && !(await build(true))) return toast('Fix the build errors first.', 'bad'), null
  set({ busy })
  const steps = get().jar?.steps
  try {
    const edit = await work()
    const lines = edit.note.split('\n').filter(Boolean)
    const move = (path: string) => {
      const start = path.lastIndexOf('!/') < 0 ? 0 : path.lastIndexOf('!/') + 2
      const name = path.slice(start).replace(/\.class$/, '')
      return isClass(path) && renamed[name] ? `${path.slice(0, start)}${renamed[name]}.class` : path
    }
    const files = new Set(edit.tree.entries.map((e) => e.path))
    set((s) => ({
      jar: edit.tree,
      selected: move(s.selected),
      tabs: s.tabs.map((t) => (files.has(move(t.path)) ? { ...t, path: move(t.path), id: t.id.replace(t.path, () => move(t.path)) } : t)),
      active: s.active && `${move(s.active.replace(/\?diff$/, ''))}${s.active.endsWith('?diff') ? '?diff' : ''}`,
    }))
    await refresh()
    for (const t of get().tabs) if (!t.diff) void load(t.path)
    lines.forEach((line) => log(line))
    toast(lines[0] ?? 'Nothing changed', '', edit.tree.steps !== steps && lines.length ? { label: 'Undo', run: undoFiles } : undefined)
    return edit
  } catch (error) {
    const problem = String(error).replace(/^Error: /, '')
    problem.split('\n').forEach((line) => log(line, 'bad'))
    report(problem)
    return null
  } finally {
    set({ busy: '' })
  }
}

const namePart = /^[\p{L}_$][\p{L}\p{N}_$]*$/u

                                                   
export const renamedClasses = (mapping: string): Record<string, string> =>
  Object.fromEntries(mapping.split('\n').filter((l) => l.startsWith('c\t')).map((l) => l.split('\t').slice(1, 3)))

                                                                                                                       
export async function renameSymbol(symbol: Symbol, value: string): Promise<string> {
  const name = value.trim()
  if (symbol.kind === 'class') {
    const old = symbol.owner
    const full = name.replaceAll('.', '/')
    const next = full.includes('/') ? full : old.slice(0, Math.max(old.lastIndexOf('/'), old.lastIndexOf('$', old.length - 2)) + 1) + name
    if (next === old) return ''
    if (!full.split('/').every((p) => namePart.test(p))) return `“${name}” isn’t a valid Java name.`
    const mapping = `c\t${old}\t${next}\n`
    await applyChange(() => api.apply('rename', [mapping], `Rename ${titleOf(symbol)}`), 'Renaming', nested(old, next))
    return ''
  }
  if (name === symbol.name) return ''
  if (!namePart.test(name)) return `“${name}” isn’t a valid Java name.`
  if (symbol.name.startsWith('<')) return 'Rename the class to rename its constructors.'
  const mapping = `${symbol.kind === 'method' ? 'm' : 'f'}\t${symbol.owner}\t${symbol.name}\t${symbol.desc}\t${name}\n`
  await applyChange(() => api.apply('rename', [mapping], `Rename ${symbol.name}`), 'Renaming')
  return ''
}

                                                     
function nested(old: string, next: string): Record<string, string> {
  const moves: Record<string, string> = { [old]: next }
  for (const { path } of get().jar?.entries ?? []) {
    const name = path.slice(path.lastIndexOf('!/') < 0 ? 0 : path.lastIndexOf('!/') + 2).replace(/\.class$/, '')
    if (name.startsWith(`${old}$`)) moves[name] = next + name.slice(old.length)
  }
  return moves
}

export async function importNames() {
  const path = await pickFile({ multiple: false, filters: [{ name: 'Lists of names', extensions: ['tiny', 'srg', 'tsrg', 'txt', 'map', 'mapping', 'enigma', 'csrg'] }, { name: 'All files', extensions: ['*'] }] })
  if (path) await applyChange(() => api.importNames(path), 'Renaming')
}

export const nameFormats = ['Tiny v2', 'Tiny v1', 'SRG', 'TSRG', 'ProGuard', 'Enigma']
export async function exportNames(format: string) {
  const end = format.startsWith('Tiny') ? 'tiny' : format === 'ProGuard' ? 'txt' : format === 'Enigma' ? 'mapping' : format.toLowerCase()
  const to = await pickTarget({ defaultPath: `${get().jar?.name.replace(/\.\w+$/, '') ?? 'names'}.${end}` })
  if (to) await api.exportNames(to, format).then(() => toast(`Saved ${baseName(to)}`), fail)
}

export const repair = () => applyChange(() => api.apply('repair', [], 'Repair classes'), 'Repairing')

export async function sendChanges() {
  if (!get().jar?.live) return
  await flush()
  if (hasDrafts() && !(await build(true))) return toast('Fix the build errors first.', 'bad')
  set({ busy: 'Sending' })
  try {
    const edit = await api.sendChanges()
    set({ jar: edit.tree })
    log(edit.note, 'good')
    toast(edit.note)
  } catch (error) {
    log(String(error), 'bad')
    fail(error)
  } finally {
    set({ busy: '' })
  }
}

export const openTools = (section: ToolSection) => set({ tools: section, menu: null })

                                                      
export async function editBytecode() {
  const tab = activeTab()
  const editor = currentEditor()
  const at = editor?.getPosition()
  if (!tab || tab.diff || !isClass(tab.path)) return
  if (editor?.getModel()?.getLanguageId() === 'bytecode' || !at) return changeView(tab.view === 'bytecode' ? 'java' : 'bytecode')
  const doc = get().docs[tab.path]?.code
  const pairs = doc && !doc.edited ? doc.lines.split(' ').map((p) => p.split(':').map(Number)) : []
  const near = pairs.filter(([line]) => line >= at.lineNumber && line <= at.lineNumber + 12).sort((a, b) => a[0] - b[0] || a[1] - b[1])[0]
  if (near) openFile(tab.path, { insn: near[1], bytecode: true, keep: true })
  else changeView('bytecode')
}

export async function insertJava() {
  const tab = activeTab()
  if (!tab || tab.diff || !isClass(tab.path)) return
  if (tab.view === 'java' || tab.view === 'structure') await editBytecode()
  set({ javaBox: true })
}

                     

export async function refreshAccount() {
  const hasKey = await api.hasKey().catch(() => false)
  set({ hasKey, account: null, accountError: '' })
  if (hasKey) await api.account().then((account) => set({ account }), (error) => set({ accountError: String(error) }))
}

export async function scan() {
  const jar = get().jar
  if (!jar || get().scanning) return
  if (!get().hasKey) {
    toast('Add your Jarscanner API key to scan.')
    return openSettings('Scanning')
  }
  if (get().settings.askUpload) {
    const choice = await ask({
      title: `Scan ${jar.name}?`,
      text: 'The original file is uploaded to Jarscanner and checked there. Scanned files may be shared for security research, so don’t upload anything confidential.',
      buttons: [{ label: 'Cancel', value: '' }, { label: 'Upload and scan', value: 'yes', kind: 'main' }],
    })
    if (choice !== 'yes') return
  }
  set((s) => ({ scanning: true, results: s.results || s.settings.openResults }))
  log(`Scanning ${jar.name}`)
  try {
    const report = await api.scan()
    if (get().jar?.path !== jar.path) return
    set({ report })
    log(`Scan finished: ${report.verdict}`, report.verdict === 'clean' ? 'good' : report.verdict === 'malicious' ? 'bad' : 'warn')
    if (report.usage) set((s) => ({ account: { ...s.account, usage: report.usage } }))
    if (!get().results) toast(`Scan finished: ${report.verdict}`, '', { label: 'Show', run: () => set({ results: true }) })
  } catch (error) {
    log(`Scan failed: ${error}`, 'bad')
    fail(error)
  } finally {
    set({ scanning: false })
  }
}

export const openSettings = (category: Category = 'Common') => set({ window: { category }, menu: null })
