                                                                                                          
import { modelOf } from './docs'
import { get } from './store'
import { fileName, isClass, parentOf } from './tree'

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

let indexed: { jar: unknown; names: Map<string, string[]> } = { jar: null, names: new Map() }
function classesNamed(name: string): string[] {
  const jar = get().jar
  if (indexed.jar !== jar) {
    const names = new Map<string, string[]>()
    for (const { path } of jar?.entries ?? []) {
      if (!isClass(path)) continue
      const simple = fileName(path).slice(0, -6)
      for (const key of new Set([simple, simple.slice(simple.lastIndexOf('$') + 1)])) {
        const list = names.get(key)
        if (list) list.push(path)
        else names.set(key, [path])
      }
    }
    indexed = { jar, names }
  }
  return indexed.names.get(name) ?? []
}

export function findClass(name: string, from: string, text: string): string | null {
  const options = classesNamed(name)
  if (!options.length) return null
  const imported = new RegExp(`^import (?:static )?([\\w.$]+\\.${escape(name)});`, 'm').exec(text)?.[1]
  const nested = from.lastIndexOf('!/')
  const archive = nested < 0 ? '' : from.slice(0, nested + 2)
  if (imported) {
    const path = imported.replaceAll('.', '/')
    const exact = options.find((o) => o === `${archive}${path}.class`) ?? options.find((o) => o.replaceAll('$', '/').endsWith(`${path}.class`))
    return exact ?? null
  }
  const near = options.find((o) => parentOf(o) === parentOf(from))
  return near ?? (options.length === 1 ? options[0] : null)
}

                                                                                 
export function declaration(text: string, name: string): { line: number; column: number } | null {
  const id = escape(name)
  const patterns = [
    new RegExp(`\\b(?:class|interface|enum|record|@interface)\\s+(${id})\\b`),
    new RegExp(`^\\s+(?!return\\b|new\\b|throw\\b|else\\b|case\\b)(?:(?:public|protected|private|static|final|abstract|native|synchronized|default|strictfp|<[^>]+>|@\\w+)\\s+)*[\\w$.<>\\[\\], ?&]+\\s(${id})\\s*\\([^;]*(?:\\{|;|\\)\\s*throws.*)?$`),
    new RegExp(`^\\s+(?:(?:public|protected|private|static|final|volatile|transient)\\s+)+[\\w$.<>\\[\\], ?&]+\\s(${id})\\s*(?:=|;)`),
    new RegExp(`^\\s+(?:public |protected |private )?(${id})\\s*\\(.*\\{\\s*$`),
    new RegExp(`^\\s{4}(?!return\\b)[\\w$.<>\\[\\], ?&]+\\s(${id})\\s*(?:=|;)`),
  ]
  const lines = text.split('\n')
  for (const pattern of patterns) {
    for (let i = 0; i < lines.length; i++) {
      const match = pattern.exec(lines[i])
      if (match) return { line: i + 1, column: match.index + match[0].lastIndexOf(name) + 1 }
    }
  }
  return null
}

export type Destination = { path: string; line?: number; column?: number; member?: string }

export function destination(path: string, line: number, column: number): Destination | null {
  const model = modelOf(path)
  const word = model?.getWordAtPosition({ lineNumber: line, column })
  if (!model || !word || !isClass(path)) return null
  const text = model.getValue()
  const before = model.getLineContent(line).slice(0, word.startColumn - 1)
  const owner = /([\w$]+)(?:\(\))?\.$/.exec(before)?.[1]
  if (/^import |^package /.test(before)) {
    const full = model.getLineContent(line).replace(/^import (?:static )?|;.*$/g, '')
    const found = classesNamed(word.word).find((o) => o.endsWith(`${full.replaceAll('.', '/')}.class`))
    return found ? { path: outer(found) } : null
  }
  if (owner && owner !== 'this') {
    const found = findClass(owner, path, text) ?? typeOf(owner, path, text)
    if (found) return outer(found) === path ? here(path, text, word.word) : { path: outer(found), member: word.word }
  }
  const found = /^[A-Z]/.test(word.word) || !before.endsWith('.') ? findClass(word.word, path, text) : null
  if (found && outer(found) !== path) return { path: outer(found), member: word.word }
  return owner && owner !== 'this' && !found ? null : here(path, text, word.word)
}

function here(path: string, text: string, name: string): Destination | null {
  const at = declaration(text, name)
  return at && { path, ...at }
}

                                                                                   
function typeOf(name: string, path: string, text: string): string | null {
  const type = new RegExp(`\\b([A-Z][\\w$]*)(?:<[^;=()]*>)?\\s+${escape(name)}\\b\\s*(?:[;=,):]|$)`, 'm').exec(text)?.[1]
  return type ? findClass(type, path, text) : null
}

const outer = (path: string) => {
  const start = path.lastIndexOf('/') + 1
  const dollar = path.indexOf('$', start + 1)
  const top = dollar < 0 ? path : `${path.slice(0, dollar)}.class`
  return get().jar?.entries.some((e) => e.path === top) ? top : path
}
