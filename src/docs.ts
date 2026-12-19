                                                                                                                       
import { api, type Content } from './api'
import { checkSoon } from './bytecode'
import { languageOf, monaco } from './monaco'
import { choiceLines } from './settings'
import { get, set, type Doc } from './store'
import { isClass } from './tree'

const models = new Map<string, monaco.editor.ITextModel>()
const bytecodes = new Map<string, { source: string; model: monaco.editor.ITextModel; lines: string }>()
const pending = new Map<string, number>()
const loading = new Map<string, { id: number; done: Promise<void> }>()
let loads = 0
let quiet = false
let writing: Promise<unknown> = Promise.resolve()

export const modelOf = (path: string) => models.get(path)
export const bytecodeOf = (path: string) => bytecodes.get(path)

const setDoc = (path: string, doc: Doc) => set((s) => ({ docs: { ...s.docs, [path]: doc } }))

function show(path: string, text: string) {
  let model = models.get(path)
  if (!model) {
    const eol = monaco.editor.EndOfLineSequence
    model = monaco.editor.createModel(text, languageOf(path), monaco.Uri.from({ scheme: 'jar', path: `/${models.size}/${path}`, query: String(Date.now()) }))
    if (!text.includes('\r\n')) model.setEOL(eol.LF)
    model.updateOptions({ bracketColorizationOptions: { enabled: false, independentColorPoolPerBracketType: false } })
    models.set(path, model)
    model.onDidChangeContent(() => {
      if (quiet) return
      clearTimeout(pending.get(path))
      pending.set(path, window.setTimeout(() => void push(path), 300))
      keepTab(path)
    })
  } else if (model.getValue(undefined, true) !== text) {
    quiet = true
    model.setValue(text)
    quiet = false
  }
  return model
}

                                             
function keepTab(path: string) {
  const tab = get().tabs.find((t) => t.path === path && t.preview)
  if (tab) set((s) => ({ tabs: s.tabs.map((t) => (t === tab ? { ...t, preview: false } : t)) }))
}

function push(path: string): Promise<unknown> {
  clearTimeout(pending.get(path))
  pending.delete(path)
  const model = models.get(path)
  if (!model) return writing
  const text = model.getValue(undefined, true)
  writing = writing
    .then(() => api.writeFile(path, text))
    .then((jar) => {
      const doc = get().docs[path]
                                                                           
      if (doc?.code) setDoc(path, { ...doc, code: { ...doc.code, edited: jar.entries.some((e) => e.path === path && e.state === 'edited') || !doc.code.lines } })
      set({ jar })
    })
    .catch((error) => set({ toast: { text: String(error), kind: 'bad', id: Date.now() } }))
  return writing
}

                                                                                  
export async function flush() {
  for (const path of [...pending.keys()]) void push(path)
  await writing
}

export function load(path: string, force = false): Promise<void> {
  const known = get().docs[path]
  if (!force && known && known.status !== 'error') return loading.get(path)?.done ?? Promise.resolve()
  const { engine, fallback, timeLimit } = get().settings
  const options = choiceLines(get().choices)
  if (!known || known.status === 'error') setDoc(path, { status: 'loading' })
  const id = ++loads
  const current = () => loading.get(path)?.id === id
  const run = async () => {
    try {
      if (isClass(path)) {
        const code = await api.decompile(path, engine, fallback, timeLimit, options)
        if (!current()) return
        show(path, code.text)
        setDoc(path, { status: 'ready', code })
      } else {
        const content: Content = await api.readFile(path)
        if (!current()) return
        if (content.kind === 'text') show(path, content.text)
        setDoc(path, { status: 'ready', content })
      }
    } catch (error) {
      if (current()) setDoc(path, { status: 'error', error: String(error) })
    } finally {
      if (current()) loading.delete(path)
    }
  }
                                                                             
  const done = Promise.resolve().then(run)
  loading.set(path, { id, done })
  return done
}

export async function loadBytecode(path: string) {
  const code = await api.bytecode(path)
  const old = bytecodes.get(path)
                                                  
  if (old && (old.source === code.text || get().bytecode.includes(path))) return old
  if (old) {
    old.source = code.text
    old.lines = code.lines
    fill(path, code.text)
    return old
  }
  const model = monaco.editor.createModel(code.text, 'bytecode')
  const entry = { source: code.text, model, lines: code.lines }
  model.updateOptions({ bracketColorizationOptions: { enabled: false, independentColorPoolPerBracketType: false } })
  bytecodes.set(path, entry)
  model.onDidChangeContent(() => {
    if (quiet) return
    const changed = model.getValue() !== entry.source
    if (changed !== get().bytecode.includes(path)) set((s) => ({ bytecode: changed ? [...s.bytecode, path] : s.bytecode.filter((p) => p !== path) }))
    keepTab(path)
    checkSoon(path, model)
  })
  return entry
}

function fill(path: string, text: string) {
  const model = bytecodes.get(path)!.model
  quiet = true
  model.setValue(text)
  quiet = false
  monaco.editor.setModelMarkers(model, 'asm', [])
}

                                                      
export function dropBytecode(path: string, reset = true) {
  set((s) => ({ bytecode: s.bytecode.filter((p) => p !== path) }))
  const entry = bytecodes.get(path)
  if (entry && reset) fill(path, entry.source)
}

                                                                                           
export async function refresh() {
  const jar = get().jar
  const files = new Set(jar?.entries.map((e) => e.path))
  for (const path of get().bytecode) if (!files.has(path)) forget(path, true)
  for (const path of Object.keys(get().docs)) {
    if (!files.has(path)) forget(path)
    else if (!pending.has(path)) void load(path, true)
  }
  set((s) => {
    const tabs = s.tabs.filter((t) => files.has(t.path) || t.diff)
    return { tabs, strings: null, active: tabs.some((t) => t.id === s.active) ? s.active : (tabs.at(-1)?.id ?? '') }
  })
}

                                                                          
export function forget(path: string, all = false) {
  clearTimeout(pending.get(path))
  pending.delete(path)
  loading.delete(path)
  models.get(path)?.dispose()
  models.delete(path)
  if (all || !get().bytecode.includes(path)) {
    bytecodes.get(path)?.model.dispose()
    bytecodes.delete(path)
  }
  set((s) => {
    const docs = { ...s.docs }
    delete docs[path]
    return all ? { docs, bytecode: s.bytecode.filter((p) => p !== path) } : { docs }
  })
}

export function forgetAll() {
  for (const path of new Set([...models.keys(), ...bytecodes.keys(), ...loading.keys(), ...Object.keys(get().docs)])) forget(path, true)
}

export const textOf = (path: string) => models.get(path)?.getValue() ?? ''
