                                                                                            
import { api, type Issue } from './api'
import { monaco } from './monaco'
import { get, set } from './store'
import type { Symbol } from './symbols'

type Model = monaco.editor.ITextModel

                             

                                          
export const classLine = (line: string): string | null => /^(?!VERSION|\/\/|[@}\s])(?:\S+ )*?(?:class|interface|enum|record|annotation|module) (\S+)/.exec(line)?.[1] ?? null

const header = /(\S+?)(\(\S*\)\S+)(?: .*)?$/
export type Method = { owner: string; name: string; desc: string; from: number; to: number }

export function ownerAt(model: Model, line: number): string | null {
  for (let i = line; i > 0; i--) {
    const found = classLine(model.getLineContent(i))
    if (found) return found
  }
  return null
}

export function methodAt(model: Model, line: number): Method | null {
  let from = Math.min(line, model.getLineCount())
  for (; from > 0; from--) {
    const text = model.getLineContent(from)
    if (/^ {4}\S.*\{\s*$/.test(text)) break
    if (from !== line && (text === '    }' || classLine(text))) return null
  }
  const found = from > 0 && header.exec(model.getLineContent(from).replace(/\s*\{\s*$/, ''))
  if (!found) return null
  let to = from + 1
  while (to < model.getLineCount() && model.getLineContent(to) !== '    }') to++
  const owner = ownerAt(model, from)
  return owner ? { owner, name: found[1], desc: found[2], from, to } : null
}

                                                                    
export function symbolAt(model: Model, at: monaco.IPosition): Symbol | null {
  const text = model.getLineContent(at.lineNumber)
  const column = at.column - 1
  const code = text.replace(/"(?:[^"\\]|\\.)*"/g, (s) => ' '.repeat(s.length)).replace(/\s\/\/.*$/, '')
  if (column > code.length) return null
  const member = /^\s*(INVOKE(?:VIRTUAL|SPECIAL|STATIC|INTERFACE)|GETFIELD|PUTFIELD|GETSTATIC|PUTSTATIC)\s+(\S+)\.([^\s.]+) (\S+)/.exec(code)
  if (member) {
    const [all, op, owner, name, desc] = member
    const start = all.length - desc.length - 1 - name.length
    if (column >= start && column <= start + name.length) return { kind: op.startsWith('INVOKE') ? 'method' : 'field', owner, name, desc }
  }
  const declared = /^ {4}\S/.test(code) && !/^ {4}@/.test(code) ? ownerAt(model, at.lineNumber) : null
  if (declared) {
    const method = header.exec(code.replace(/\s*\{\s*$/, ''))
    const field = method ? null : /^\s+(?:[a-z]+ )*(\S+) (\[*(?:L\S+;|[ZBCSIJFD]))(?: = .*)?$/.exec(code)
    const found = method ?? field
    if (found) {
      const start = method ? method.index : code.indexOf(` ${found[1]} ${found[2]}`) + 1
      if (column >= start && column <= start + found[1].length) return { kind: method ? 'method' : 'field', owner: declared, name: found[1], desc: found[2] }
    }
  }
  for (const token of code.matchAll(/[^\s()[\];,"*]+/g)) {
    if (column < token.index || column > token.index + token[0].length) continue
    let name = token[0]
    const after = code[token.index + name.length]
    if (after === ';') name = /^[ZBCSIJFDV]*L(.+)$/.exec(token[0])?.[1] ?? name
    else name = name.replace(/\.[^/]*$/, '')
    if (name.includes('/') || classLine(text) === name) return { kind: 'class', owner: name, name: '', desc: '' }
  }
  return null
}

                     

export async function problems(path: string, text: string): Promise<Issue[]> {
  const [found] = await api.tool('asm.check', path, text)
  return found.split('\n').filter(Boolean).map((line) => {
    const [severity, row, from, to, message] = line.split('\t')
    return { severity: severity as Issue['severity'], path, line: Number(row), from: Number(from), to: Number(to), message, bytecode: true }
  })
}

export function mark(model: Model, issues: Issue[]) {
  if (model.isDisposed()) return
  monaco.editor.setModelMarkers(model, 'asm', issues.filter((i) => i.line <= model.getLineCount()).map((i) => {
    const first = model.getLineFirstNonWhitespaceColumn(i.line) || 1
    return {
      severity: i.severity === 'error' ? monaco.MarkerSeverity.Error : monaco.MarkerSeverity.Warning,
      message: i.message,
      startLineNumber: i.line,
      startColumn: Math.max(i.from, first),
      endLineNumber: i.line,
      endColumn: Math.max(first + 1, Math.min(i.to, model.getLineMaxColumn(i.line))),
    }
  }))
}

const timers = new Map<Model, number>()
export function checkSoon(path: string, model: Model) {
  clearTimeout(timers.get(model))
  timers.set(model, window.setTimeout(async () => {
    timers.delete(model)
    if (model.isDisposed()) return
    const version = model.getVersionId()
    const found = await problems(path, model.getValue()).catch(() => null)
    if (found && !model.isDisposed() && model.getVersionId() === version) mark(model, found)
  }, 350))
}

                                

let asked = 0
export function showFrame(path: string, model: Model, line: number) {
  const id = ++asked
  window.setTimeout(async () => {
    if (id !== asked || model.isDisposed()) return
    const [text] = await api.tool('asm.state', path, model.getValue(), String(line)).catch(() => [''])
    if (id !== asked) return
    if (!text) return set({ frame: null })
    const lines = text.split('\n').filter(Boolean)
    const cut = lines.indexOf('vars')
    set({
      frame: {
        line,
        never: lines[0] === 'never',
        stack: cut < 0 ? [] : lines.slice(1, cut),
        vars: cut < 0 ? [] : lines.slice(cut + 1).map((l) => l.split('\t') as [string, string, string]),
      },
    })
  }, 120)
}

                  

export type Jump = { from: number; to: number; lane: number }
const lanes = 5

                                                                                                                
export function jumps(model: Model): Jump[] {
  const all: Jump[] = []
  let labels = new Map<string, number>()
  let found: [number, string][] = []
  const finish = () => {
    const placed: Jump[] = []
    const wanted = found.map(([from, label]) => ({ from, to: labels.get(label) ?? 0 })).filter((j) => j.to).sort((a, b) => Math.abs(a.to - a.from) - Math.abs(b.to - b.from))
    for (const { from, to } of wanted.slice(0, 1500)) {
      const top = Math.min(from, to)
      const end = Math.max(from, to)
      let lane = 0
      while (lane < lanes - 1 && placed.some((p) => p.lane === lane && p.to !== to && Math.min(p.from, p.to) <= end && Math.max(p.from, p.to) >= top)) lane++
      placed.push({ from, to, lane })
    }
    all.push(...placed)
    labels = new Map()
    found = []
  }
  let inSwitch = 0
  model.getLinesContent().forEach((text, i) => {
    if (text === '    }') return finish()
    const label = /^\s*([\w$]+):\s*$/.exec(text)
    if (label) return void labels.set(label[1], i + 1)
    const jump = /^\s*(?:IF\w*|GOTO|JSR)\s+([\w$]+)/.exec(text)
    if (jump) return void found.push([i + 1, jump[1]])
    if (/^\s*(?:TABLE|LOOKUP)SWITCH\b/.test(text)) return void (inSwitch = i + 1)
    if (inSwitch && /^\s*\}/.test(text)) return void (inSwitch = 0)
    const target = inSwitch ? /^\s*\S+:\s*([\w$]+)\s*$/.exec(text) : null
    if (target) found.push([i + 1, target[1]])
  })
  finish()
  return all
}

const svg = 'http://www.w3.org/2000/svg'

                                                                                                     
export function drawJumps(editor: monaco.editor.IStandaloneCodeEditor): () => void {
  const layer = document.createElementNS(svg, 'svg')
  layer.setAttribute('class', 'jumps')
  layer.setAttribute('aria-hidden', 'true')
  editor.getContainerDomNode().append(layer)
  let list: Jump[] = []
  let timer = 0
  let frame = 0
  const draw = () => {
    frame = 0
    const { decorationsLeft, decorationsWidth, height } = editor.getLayoutInfo()
    layer.style.left = `${decorationsLeft}px`
    layer.setAttribute('width', String(decorationsWidth))
    layer.setAttribute('height', String(height))
    const model = editor.getModel()
    if (!model) return layer.replaceChildren()
    const line = editor.getOption(monaco.editor.EditorOption.lineHeight)
    const scroll = editor.getScrollTop()
    const middle = (n: number) => Math.round(editor.getTopForLineNumber(n) - scroll + line / 2) + 0.5
    const cursor = editor.getPosition()?.lineNumber ?? 0
    const right = decorationsWidth - 5
    const parts: SVGElement[] = []
    for (const { from, to, lane } of list) {
      if (Math.max(from, to) > model.getLineCount()) continue
      const a = middle(from)
      const b = middle(to)
      if (Math.max(a, b) < 0 || Math.min(a, b) > height) continue
      const x = right - 7 - lane * 6 + 0.5
      const path = document.createElementNS(svg, 'path')
      path.setAttribute('d', `M${right} ${a}H${x}V${b}H${right}M${right - 3.5} ${b - 3}L${right} ${b}L${right - 3.5} ${b + 3}`)
      if (from === cursor || to === cursor) path.setAttribute('class', 'on')
      parts.push(path)
    }
                                                     
    layer.replaceChildren(...parts.filter((p) => !p.hasAttribute('class')), ...parts.filter((p) => p.hasAttribute('class')))
  }
  const soon = () => void (frame ||= requestAnimationFrame(draw))
  const read = () => {
    const model = editor.getModel()
    list = model ? jumps(model) : []
    soon()
  }
  const later = () => {
    clearTimeout(timer)
    timer = window.setTimeout(read, 200)
  }
  const off = [editor.onDidScrollChange(soon), editor.onDidLayoutChange(soon), editor.onDidChangeCursorPosition(soon), editor.onDidChangeModelContent(later), editor.onDidChangeModel(read), editor.onDidChangeHiddenAreas(soon)]
  read()
  return () => {
    off.forEach((o) => o.dispose())
    clearTimeout(timer)
    cancelAnimationFrame(frame)
    layer.remove()
  }
}

                        

const plain = 'NOP ACONST_NULL ICONST_M1 ICONST_0 ICONST_1 ICONST_2 ICONST_3 ICONST_4 ICONST_5 LCONST_0 LCONST_1 FCONST_0 FCONST_1 FCONST_2 DCONST_0 DCONST_1 IALOAD LALOAD FALOAD DALOAD AALOAD BALOAD CALOAD SALOAD IASTORE LASTORE FASTORE DASTORE AASTORE BASTORE CASTORE SASTORE POP POP2 DUP DUP_X1 DUP_X2 DUP2 DUP2_X1 DUP2_X2 SWAP IADD LADD FADD DADD ISUB LSUB FSUB DSUB IMUL LMUL FMUL DMUL IDIV LDIV FDIV DDIV IREM LREM FREM DREM INEG LNEG FNEG DNEG ISHL LSHL ISHR LSHR IUSHR LUSHR IAND LAND IOR LOR IXOR LXOR I2L I2F I2D L2I L2F L2D F2I F2L F2D D2I D2L D2F I2B I2C I2S LCMP FCMPL FCMPG DCMPL DCMPG IRETURN LRETURN FRETURN DRETURN ARETURN RETURN ARRAYLENGTH ATHROW MONITORENTER MONITOREXIT'.split(' ')
const variable = 'ILOAD LLOAD FLOAD DLOAD ALOAD ISTORE LSTORE FSTORE DSTORE ASTORE IINC RET'.split(' ')
const jumping = 'IFEQ IFNE IFLT IFGE IFGT IFLE IF_ICMPEQ IF_ICMPNE IF_ICMPLT IF_ICMPGE IF_ICMPGT IF_ICMPLE IF_ACMPEQ IF_ACMPNE IFNULL IFNONNULL GOTO JSR'.split(' ')
const typed = 'NEW ANEWARRAY CHECKCAST INSTANCEOF MULTIANEWARRAY'.split(' ')
const members = 'GETSTATIC PUTSTATIC GETFIELD PUTFIELD INVOKEVIRTUAL INVOKESPECIAL INVOKESTATIC INVOKEINTERFACE'.split(' ')
const others = 'BIPUSH SIPUSH LDC NEWARRAY INVOKEDYNAMIC TABLESWITCH LOOKUPSWITCH TRYCATCH VARS'.split(' ')
const opcodes = [...plain, ...variable, ...jumping, ...typed, ...members, ...others]
const withMore = new Set([...variable, ...jumping, ...typed, ...members, ...others])

function labelsOf(model: Model, line: number): string[] {
  const method = methodAt(model, line)
  if (!method) return []
  const found: string[] = []
  for (let i = method.from + 1; i < method.to; i++) {
    const label = /^\s*([\w$]+):\s*$/.exec(model.getLineContent(i))
    if (label) found.push(label[1])
  }
  return found
}

function variablesOf(model: Model, line: number): string[] {
  const method = methodAt(model, line)
  const found = new Set<string>()
  if (method) {
    for (let i = method.from + 1; i < method.to; i++) {
      const text = model.getLineContent(i)
      const all = /^\s*VARS (.*)$/.exec(text)
      if (all) for (const part of all[1].split(',')) found.add(part.split('=')[0].trim())
      const used = i !== line && /^\s*[ILFDA](?:LOAD|STORE) (\S+)/.exec(text)
      if (used) found.add(used[1])
    }
  }
  return [...found]
}

const { CompletionItemKind: Kind } = monaco.languages

monaco.languages.registerCompletionItemProvider('bytecode', {
  triggerCharacters: ['.', '/', ' '],
  async provideCompletionItems(model, at) {
    const before = model.getLineContent(at.lineNumber).slice(0, at.column - 1)
    const inside = methodAt(model, at.lineNumber)
    if (!inside || at.lineNumber === inside.from) return { suggestions: [] }
    const token = /\S*$/.exec(before)![0]
    const span = (length: number) => new monaco.Range(at.lineNumber, at.column - length, at.lineNumber, at.column)
    const again = { id: 'editor.action.triggerSuggest', title: '' }
    const list = (names: string[], kind: monaco.languages.CompletionItemKind) => ({ suggestions: names.map((name, i) => ({ label: name, kind, insertText: name, range: span(token.length), sortText: String(i).padStart(5, '0') })) })

    if (/^\s*\S*$/.test(before)) {
      if (!token) return { suggestions: [] }
      const snippets = get().snippets.map((s) => ({ label: s.name, kind: Kind.Snippet, insertText: s.text, range: span(token.length), documentation: s.text, detail: 'Snippet' }))
      const codes = opcodes.map((name) => ({ label: name, kind: Kind.Keyword, insertText: withMore.has(name) ? `${name} ` : name, range: span(token.length), command: withMore.has(name) ? again : undefined }))
      return { suggestions: [...codes, ...snippets] }
    }
    const parts = /^\s*(\S+)\s+(.*)$/.exec(before)
    if (!parts) return { suggestions: [] }
    const [, code, args] = parts
    if (variable.includes(code) && !args.includes(' ')) return list(variablesOf(model, at.lineNumber), Kind.Variable)
    if (jumping.includes(code) || (code === 'TRYCATCH' && args.split(' ').length < 4)) return list(labelsOf(model, at.lineNumber), Kind.Reference)
    const isMember = members.includes(code)
    const dot = args.lastIndexOf('.')
    if (isMember && dot > 0 && !args.includes(' ')) {
      const [text] = await api.tool('complete', args.slice(0, dot)).catch(() => [''])
      const method = code.startsWith('INVOKE')
      const fixed = code.endsWith('STATIC')
      const typedName = args.slice(dot + 1)
      return {
        suggestions: text.split('\n').filter(Boolean).map((l) => l.split('\t')).filter(([kind, name, , access]) => (kind === 'method') === method && ((Number(access) & 8) !== 0) === fixed && (code === 'INVOKESPECIAL' || name !== '<init>'))
          .map(([, name, desc], i) => ({ label: { label: name, description: desc }, kind: method ? Kind.Method : Kind.Field, insertText: `${name} ${desc}`, filterText: name, range: span(typedName.length), sortText: String(i).padStart(5, '0') })),
      }
    }
    if ((isMember || typed.includes(code) || code === 'TRYCATCH') && !/[()]/.test(args)) {
      if (args.includes(' ') && code !== 'TRYCATCH') return { suggestions: [] }
      const array = /^\[*L?/.exec(token)![0].startsWith('[') ? /^\[*L?/.exec(token)![0] : ''
      const typedName = token.slice(array.length)
                                                                                             
      const start = at.column - typedName.length
      const now = () => (model.isDisposed() || at.lineNumber > model.getLineCount() ? '' : /^[^\s.;]*/.exec(model.getLineContent(at.lineNumber).slice(start - 1))![0])
      let asked = ''
      let text = ''
      let tries = 0
      do {
        asked = now()
        ;[text] = await api.tool('classes', asked).catch(() => [''])
      } while (asked !== now() && ++tries < 5)
      return {
        incomplete: true,
        suggestions: text.split('\n').filter(Boolean).map((name, i) => ({
          label: { label: name.slice(name.lastIndexOf('/') + 1), description: name.slice(0, Math.max(0, name.lastIndexOf('/'))) },
          kind: Kind.Class,
          filterText: asked.includes('/') ? name : `${name.slice(name.lastIndexOf('/') + 1)} ${name}`,
          insertText: isMember ? `${name}.` : array ? `${name};` : name,
          command: isMember ? again : undefined,
          range: span(typedName.length),
          sortText: String(i).padStart(5, '0'),
        })),
      }
    }
    return { suggestions: [] }
  },
})
