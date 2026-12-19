import type { Entry, FileState, Jar } from './api'

export type Kind = 'class' | 'jar' | 'json' | 'image' | 'config' | 'text' | 'native' | 'binary' | 'code'
export type Node = {
                                                                             
  path: string
  name: string
  kind: Kind | 'folder'
  state: FileState | 'inside'
  children?: Node[]
}
export type Row = { node: Node; depth: number; open: boolean; label: string }

const collator = new Intl.Collator('en', { numeric: true, sensitivity: 'base' })

export const fileName = (path: string) => path.slice(path.lastIndexOf('/') + 1)
export const parentOf = (path: string) => {
  const folder = path.slice(0, Math.max(0, path.lastIndexOf('/')))
  return folder.endsWith('!') ? folder.slice(0, -1) : folder
}
export const isClass = (path: string) => path.endsWith('.class')
                                                                        
export const shownName = (path: string) => fileName(path).replace(/\.class$/, '.java')
                                        
export function outerOf(path: string): string | null {
  if (!isClass(path)) return null
  const start = path.lastIndexOf('/') + 1
  const dollar = path.indexOf('$', start + 1)
  return dollar < 0 ? null : `${path.slice(0, dollar)}.class`
}

export function kindOf(path: string): Kind {
  const name = fileName(path).toLowerCase()
  const end = name.slice(name.lastIndexOf('.') + 1)
  if (end === 'class') return 'class'
  if (['jar', 'zip', 'war', 'ear', 'jmod'].includes(end)) return 'jar'
  if (['json', 'json5', 'mcmeta'].includes(end)) return 'json'
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'ico', 'svg'].includes(end)) return 'image'
  if (['mf', 'yml', 'yaml', 'toml', 'properties', 'cfg', 'conf', 'ini', 'xml', 'sf', 'accesswidener'].includes(end)) return 'config'
  if (['java', 'kt', 'js', 'ts', 'lua', 'py', 'sh', 'bat', 'ps1', 'html', 'css', 'glsl', 'vsh', 'fsh', 'mcfunction'].includes(end)) return 'code'
  if (['dll', 'so', 'dylib', 'exe', 'jnilib'].includes(end)) return 'native'
  if (['txt', 'md', 'lang', 'csv', 'log'].includes(end) || !name.includes('.')) return 'text'
  return 'binary'
}

export function visibleFiles(jar: Jar): Entry[] {
  const paths = new Set(jar.entries.map((e) => e.path))
  return jar.entries.filter((entry) => {
    const outer = outerOf(entry.path)
    return !outer || !paths.has(outer)
  })
}

export function buildTree(jar: Jar): Node[] {
  const root: Node = { path: '', name: '', kind: 'folder', state: '', children: [] }
  const folders = new Map<string, Node>([['', root]])
  const containers = new Set(jar.containers)
  const files = visibleFiles(jar)

  const folder = (path: string): Node => {
    const known = folders.get(path)
    if (known) return known
    const node: Node = { path, name: fileName(path), kind: containers.has(path) ? 'jar' : 'folder', state: '', children: [] }
    folders.set(path, node)
    folder(parentOf(path)).children!.push(node)
    return node
  }
  for (const path of jar.folders) folder(path)
  for (const { path, state } of files) {
    if (containers.has(path)) {
      folder(path).state = state
      continue
    }
    const parent = folder(parentOf(path))
    parent.children!.push({ path, name: shownName(path), kind: kindOf(path), state })
    if (state) for (let at: Node | undefined = parent; at; at = at.path ? folders.get(parentOf(at.path)) : undefined) at.state ||= 'inside'
  }
  const sort = (node: Node) => {
    node.children!.sort((a, b) => Number(b.kind === 'folder') - Number(a.kind === 'folder') || collator.compare(a.name, b.name))
    for (const child of node.children!) if (child.children) sort(child)
  }
  sort(root)
  return root.children!
}

export function flatten(nodes: Node[], open: Set<string>, compact: boolean, showExtension: boolean): Row[] {
  const rows: Row[] = []
  const walk = (list: Node[], depth: number) => {
    for (let node of list) {
      let label = node.name
      if (compact && node.kind === 'folder') {
        while (node.children!.length === 1 && node.children![0].kind === 'folder') {
          node = node.children![0]
          label += `.${node.name}`
        }
      } else if (node.kind === 'class' && !showExtension) {
        label = label.replace(/\.java$/, '')
      }
      const isOpen = !!node.children && open.has(node.path)
      rows.push({ node, depth, open: isOpen, label })
      if (isOpen) walk(node.children!, depth + 1)
    }
  }
  walk(nodes, 0)
  return rows
}

export function ancestors(path: string): string[] {
  const list: string[] = []
  for (let at = parentOf(path); at; at = parentOf(at)) list.push(at)
  return list
}

                                             
export const className = (path: string) => {
  const nested = path.lastIndexOf('!/')
  return path.slice(nested < 0 ? 0 : nested + 2).replace(/\.class$/, '').replace(/[/$]/g, '.')
}

                                                            
                                                                                                              
export const fixedPart = (text: string) => text.split(/[\x01\x02]/).reduce((best, part) => (part.length > best.length ? part : best), '')
export const readable = (text: string) => text.replace(/[\x01\x02]+/g, '…').replace(/\s+/g, ' ').trim()

export function findingPath(jar: Jar, file?: string): string | null {
  if (!file) return null
  const paths = jar.entries.map((e) => e.path)
  const clean = file.replaceAll('\\', '/').replace(/\.java$/, '.class').replace(/^\/+/, '')
  const found = paths.find((p) => p === clean) ?? paths.find((p) => p.endsWith(`/${clean}`)) ?? paths.find((p) => clean.endsWith(`/${p}`) && p.includes('/'))
  if (!found) return null
  const outer = outerOf(found)
  return outer && paths.includes(outer) ? outer : found
}
