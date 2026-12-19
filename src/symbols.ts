                                                                                                             
import { api, type Hit } from './api'
import { classLine, symbolAt as symbolInBytecode } from './bytecode'
import { bytecodeOf, modelOf } from './docs'
import { monaco } from './monaco'
import { get } from './store'

export type Symbol = { kind: 'class' | 'method' | 'field'; owner: string; name: string; desc: string }

export const lineFor = (s: Symbol) => [s.kind, s.owner, s.name, s.desc].join('\t')
export const readSymbol = (line: string): Symbol => {
  const [kind, owner, name = '', desc = ''] = line.split('\t')
  return { kind: kind as Symbol['kind'], owner, name, desc }
}
export const rows = (text: string | undefined) => (text ?? '').split('\n').filter(Boolean)

const primitives: Record<string, string> = { V: 'void', Z: 'boolean', B: 'byte', C: 'char', S: 'short', I: 'int', J: 'long', F: 'float', D: 'double' }
export const simpleName = (name: string) => name.slice(Math.max(name.lastIndexOf('/'), name.lastIndexOf('$', name.length - 2)) + 1)

                                                                        
export const typeNames = (desc: string): string[] =>
  [...desc.matchAll(/(\[*)(?:L([^;]+);|([VZBCSIJFD]))/g)].map(([, array, name, plain]) => (name ? simpleName(name) : primitives[plain]) + '[]'.repeat(array.length))

export function titleOf(s: Symbol): string {
  if (s.kind === 'class') return simpleName(s.owner)
  if (s.kind === 'field') return `${simpleName(s.owner)}.${s.name}`
  const types = typeNames(s.desc).slice(0, -1).join(', ')
  return s.name === '<init>' ? `new ${simpleName(s.owner)}(${types})` : `${simpleName(s.owner)}.${s.name === '<clinit>' ? 'static' : s.name}(${types})`
}

const keywords = new Set('abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while yield true false null var record'.split(' '))
const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

                                                                                                                               
                                                                                                    
function methodLines(model: monaco.editor.ITextModel, line: number): [number, number] | null {
  const deep = (n: number) => /^ */.exec(model.getLineContent(n))![0].length
  let from = line
  for (; from > 1; from--) {
    const text = model.getLineContent(from)
    if (/\)[^;]*\{\s*$/.test(text) && !/^\s*(?:\}\s*)?(?:if|else|for|while|switch|catch|try|synchronized|do|return)\b/.test(text) && !text.includes('->') && !/\bnew\b/.test(text)) break
  }
  if (from <= 1) return null
  let to = from + 1
  while (to < model.getLineCount() && !(model.getLineContent(to).trim().startsWith('}') && deep(to) <= deep(from))) to++
  return [from, to]
}

                                                                                                             
export function localAt(model: monaco.editor.ITextModel, at: monaco.IPosition): { line: number; column: number; from: number; to: number; name: string } | null {
  const word = model.getWordAtPosition(at)
  if (!word || keywords.has(word.word)) return null
  const text = model.getLineContent(at.lineNumber)
  if (/\.\s*$/.test(text.slice(0, word.startColumn - 1)) || /^\s*\(/.test(text.slice(word.endColumn - 1))) return null
  const method = methodLines(model, at.lineNumber)
  if (!method || at.lineNumber > method[1]) return null
  const [from, to] = method
  const declared = new RegExp(`(?:^|[\\s(,])(?!(?:return|new|throw|case|else|instanceof|assert|package|import|goto)\\b)[A-Za-z_$][\\w$.]*(?:<[^;=]*>)?(?:\\[\\])*(?:\\.\\.\\.)?\\s+(${escape(word.word)})\\s*(?=[=;:,)]|&&|\\|\\||->)`)
                                                    
  const lambda = new RegExp(`(?:^|[\\s(,])(${escape(word.word)})\\s*(?:(?:,[^()]*)?\\)\\s*)?->`)
  for (let line = at.lineNumber; line >= from; line--) {
    const text = model.getLineContent(line)
    const found = declared.exec(text) ?? lambda.exec(text)
    if (found) return { line, column: found.index + found[0].lastIndexOf(word.word) + 1, from, to, name: word.word }
  }
  return null
}

let known = new Map<string, Promise<Symbol[]>>()
let knownFor: unknown = null

                                                                                                      
export async function symbolsAt(path: string, at: monaco.IPosition, inBytecode: boolean): Promise<Symbol[]> {
  if (inBytecode) {
    const model = bytecodeOf(path)?.model
    const found = model && symbolInBytecode(model, at)
    return found ? [found] : []
  }
  const model = modelOf(path)
  const word = model?.getWordAtPosition(at)
  if (!model || !word || keywords.has(word.word) || /^\d/.test(word.word) || localAt(model, at)) return []
  const { jar, docs } = get()
  if (knownFor !== jar) {
    known = new Map()
    knownFor = jar
  }
  const code = docs[path]?.code
  const links = code && !code.edited ? code.lines : ''
  const key = `${path}\n${word.word}\n${at.lineNumber}\n${links.length}`
  let answer = known.get(key)
  if (!answer) {
    answer = api.tool('symbol', path, word.word, String(at.lineNumber), links).then(([text]) => rows(text).map(readSymbol), () => [])
    known.set(key, answer)
  }
  return answer
}

                                                                                                    
export async function declaredAt(symbol: Symbol): Promise<{ path: string; insn: number } | null> {
  const [text] = await api.tool('declared', lineFor(symbol))
  const [path, insn] = text.trimEnd().split('\t')
  return path ? { path, insn: Number(insn) } : null
}

                                                
export const readHits = (text: string | undefined): Hit[] =>
  rows(text).map((line) => {
    const [path, kind, insn, what] = line.split('\t')
    return { path, kind, text: what, line: 0, insn: Number(insn) }
  })

                               

const pairs = (lines: string) => lines.split(' ').filter(Boolean).map((p) => p.split(':').map(Number) as [number, number])

                                                                                
export function lineOfInsn(lines: string, insn: number, after = false): number {
  let best: [number, number] | null = null
  for (const [line, at] of pairs(lines)) {
    if (after ? at >= insn && (!best || at < best[1] || (at === best[1] && line < best[0])) : at <= insn && (!best || at > best[1])) best = [line, at]
  }
  return best?.[0] ?? 0
}

const range = (line: number, column: number, length: number) => new monaco.Range(line, column, line, column + length)

                                         
export function findInJava(model: monaco.editor.ITextModel, lines: string, symbol: Symbol, insn: number): monaco.Range | null {
  const type = simpleName(symbol.owner)
  const all = model.getLinesContent()
  const start = Math.max(0, all.findIndex((l) => new RegExp(`\\b(?:class|interface|enum|record)\\s+${escape(type)}\\b`).test(l)))
  const at = (index: number, name: string) => range(index + 1, all[index].search(new RegExp(`(?<![\\w$])${escape(name)}(?![\\w$])`)) + 1, name.length)
  if (symbol.kind === 'class') return all[start]?.includes(type) ? at(start, type) : null
  if (symbol.kind === 'field') {
    const id = escape(symbol.name)
    const patterns = [new RegExp(`^\\s+(?!return\\b|throw\\b|goto\\b)[\\w$.<>\\[\\], ?&@]+\\s${id}\\s*(?:=|;|,)`), new RegExp(`^\\s+${id}\\s*(?:[(,;{]|$)`)]
    for (const pattern of patterns) {
      const found = all.findIndex((l, i) => i >= start && pattern.test(l))
      if (found >= 0) return at(found, symbol.name)
    }
    return null
  }
  if (symbol.name === '<clinit>') {
    const found = all.findIndex((l, i) => i >= start && /^\s+static\s*\{/.test(l))
    return found < 0 ? null : range(found + 1, 1, 0)
  }
  const name = symbol.name === '<init>' ? type : symbol.name
  const header = new RegExp(`(?<![\\w$.])${escape(name)}\\s*\\([^;]*$|(?<![\\w$.])${escape(name)}\\s*\\(.*\\)\\s*(?:throws [\\w$., ]+)?;$`)
  const isHeader = (l: string) => header.test(l) && !/\b(?:new|return|throw|else|if|while|for)\b/.test(l.split(name)[0]) && !/=/.test(l.split(name)[0])
  const first = insn && lines ? lineOfInsn(lines, insn, true) : 0
  if (first) for (let i = first - 1; i >= Math.max(0, first - 40); i--) if (isHeader(all[i])) return at(i, name)
                                                                              
  const wanted = typeNames(symbol.desc).length - 1
  const found = all.map((l, i) => (i >= start && isHeader(l) ? i : -1)).filter((i) => i >= 0)
  const count = (l: string) => {
    const inside = l.slice(l.indexOf('(', l.indexOf(name)) + 1).replace(/<[^()]*>/g, '').split(')')[0].trim()
    return inside ? inside.split(',').length : 0
  }
  const best = found.find((i) => count(all[i]) === wanted) ?? found[0]
  return best === undefined ? null : at(best, name)
}

export function findInBytecode(model: monaco.editor.ITextModel, symbol: Symbol): monaco.Range | null {
  const all = model.getLinesContent()
  const start = all.findIndex((l) => classLine(l) === symbol.owner)
  if (start < 0) return null
  if (symbol.kind === 'class') return range(start + 1, all[start].indexOf(symbol.owner) + 1, symbol.owner.length)
  const what = symbol.kind === 'method' ? symbol.name + symbol.desc : `${symbol.name} ${symbol.desc}`
  for (let i = start + 1; i < all.length && all[i] !== '}'; i++) {
    const column = all[i].startsWith('    ') && !all[i].startsWith('     ') ? ` ${all[i]} `.indexOf(` ${what} `) : -1
    if (column >= 0) return range(i + 1, column + 1, symbol.name.length)
  }
  return null
}
