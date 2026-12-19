import { CaseSensitive, ChevronRight, FilePlus, FolderPlus, ListCollapse, Regex, WholeWord, X, type LucideIcon } from 'lucide-react'
import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type MouseEvent } from 'react'
import { decompileAll, follow, usesOf, duplicate, exportFile, finishNaming, loadStrings, openFile, remove, revert, startNaming, startRename } from '../actions'
import { api, type Hit } from '../api'
import { flush } from '../docs'
import { readHits, readSymbol, rows as lines, simpleName, typeNames, type Symbol } from '../symbols'
import { get, set, useStore, type MenuItem } from '../store'
import { buildTree, className, findingPath, flatten, isClass, kindOf, parentOf, shownName, type Row } from '../tree'
import { copy, FileIcon, icon, List, Marked, openMenu, small, useRow } from './bits'
import { Outline } from './Outline'

export function fileMenu(path: string, folder: boolean): MenuItem[] {
  const state = get().jar?.entries.find((e) => e.path === path)?.state
  const items: MenuItem[] = []
  if (!folder) items.push({ label: 'Open', run: () => openFile(path, { keep: true }) }, null)
  items.push({ label: 'New file', keys: get().shortcuts.newFile, run: () => startNaming('file', path) }, { label: 'New folder', run: () => startNaming('folder', path) }, null)
  if (!folder) items.push({ label: 'Duplicate', run: () => void duplicate(path) })
  items.push({ label: 'Rename', keys: 'F2', run: () => startRename(path) }, { label: 'Delete', keys: 'Delete', danger: true, run: () => void remove([path]) }, null)
  items.push({ label: isClass(path) ? 'Copy class name' : 'Copy path', run: () => copy(isClass(path) ? className(path) : path) })
  if (!folder) items.push({ label: 'Export', run: () => void exportFile(path) })
  if (state === 'modified' || state === 'edited') items.push(null, { label: 'Compare with original', run: () => openFile(path, { diff: true }) }, { label: 'Restore original', run: () => void revert(path) })
  return items
}

function NameBox({ depth }: { depth: number }) {
  const naming = useStore((s) => s.naming)!
  const [value, setValue] = useState(naming.value)
  const [error, setError] = useState('')
  const input = useRef<HTMLInputElement>(null)
  const busy = useRef(false)
  useEffect(() => {
    const dot = naming.value.lastIndexOf('.')
    input.current!.focus()
    input.current!.setSelectionRange(0, dot > 0 ? dot : naming.value.length)
  }, [naming])
  const done = async (leaving: boolean) => {
    if (busy.current) return
    busy.current = true
    const problem = await finishNaming(input.current?.value ?? value)
    busy.current = false
    if (problem && leaving) set({ naming: null })
    else setError(problem)
  }
  const folder = naming.mode === 'folder' || (naming.mode === 'rename' && !get().jar?.entries.some((e) => e.path === naming.path))
  return (
    <div className="row naming" style={{ paddingLeft: 8 + depth * 14 }}>
      <span className="twist" />
      <FileIcon kind={folder ? 'folder' : kindOf(value.replace(/\.java$/, '.class'))} />
      <input
        ref={input}
        value={value}
        spellCheck={false}
        aria-label="Name"
        aria-invalid={!!error}
        onChange={(e) => {
          setValue(e.target.value)
          setError('')
        }}
        onBlur={() => void done(true)}
        onKeyDown={(e) => {
          e.stopPropagation()
          if (e.key === 'Enter') void done(false)
          if (e.key === 'Escape') {
            busy.current = true
            set({ naming: null })
          }
        }}
      />
      {error && <div className="name-error" role="alert">{error}</div>}
    </div>
  )
}

const states: Record<string, string> = { added: 'added', modified: 'modified', edited: 'edited, not built', inside: 'has changes' }
const letters: Record<string, string> = { added: 'A', modified: 'M', edited: 'E' }

function Files() {
  const { jar, open, selected, settings, naming, report } = useStore()
  const row = useRow()
  const nodes = useMemo(() => (jar ? buildTree(jar) : []), [jar])
  const all = useMemo(() => flatten(nodes, open, settings.compactPackages, settings.showExtension), [nodes, open, settings.compactPackages, settings.showExtension])
  const flagged = useMemo(() => {
    const map = new Map<string, string>()
    for (const finding of report?.findings ?? []) {
      const path = jar && findingPath(jar, finding.file)
      if (!path || !['critical', 'high', 'medium'].includes(finding.severity)) continue
      if (finding.severity !== 'medium') map.set(path, 'bad')
      else if (!map.has(path)) map.set(path, 'warn')
    }
    return map
  }, [report, jar])

                                                                                   
  let rows: (Row | 'name')[] = all
  let depth = 0
  if (naming && naming.mode !== 'rename') {
    const parent = naming.parent.replace(/!$/, '')
    const at = all.findIndex((r) => r.node.path === parent)
    depth = at < 0 ? 0 : all[at].depth + 1
    rows = [...all.slice(0, at + 1), 'name', ...all.slice(at + 1)]
  }
  const index = all.findIndex((r) => r.node.path === selected)
  const nameRow = rows.indexOf('name')

  const toggle = (path: string, to?: boolean) =>
    set((s) => {
      const next = new Set(s.open)
      if (to ?? !next.has(path)) next.add(path)
      else next.delete(path)
      return { open: next }
    })
  const keys = (e: KeyboardEvent) => {
    const current = all[index]
    const go = (i: number) => all[i] && set({ selected: all[i].node.path })
    const act: Record<string, () => unknown> = {
      ArrowDown: () => go(index + 1),
      ArrowUp: () => go(Math.max(0, index - 1)),
      Home: () => go(0),
      End: () => go(all.length - 1),
      ArrowRight: () => current?.node.children && (current.open ? go(index + 1) : toggle(current.node.path, true)),
      ArrowLeft: () => (current?.open ? toggle(current.node.path, false) : go(all.findLastIndex((r, i) => i < index && r.depth < (current?.depth ?? 0)))),
      Enter: () => current && (current.node.children ? toggle(current.node.path) : openFile(current.node.path, { keep: true })),
      F2: () => current && startRename(current.node.path),
      Delete: () => current && remove([current.node.path]),
    }
    if (!act[e.key] || e.ctrlKey || e.altKey) return
    e.preventDefault()
    act[e.key]()
  }
  const menu = (e: MouseEvent, path: string, folder: boolean) => {
    e.stopPropagation()
    set({ selected: path })
    openMenu(e, fileMenu(path, folder))
  }
  return (
    <>
      <div className="side-head">
        <h2 title={jar?.path}>{jar?.name}</h2>
        <div className="tools">
          <button aria-label="New file" title="New file" onClick={() => startNaming('file')}><FilePlus {...icon} /></button>
          <button aria-label="New folder" title="New folder" onClick={() => startNaming('folder')}><FolderPlus {...icon} /></button>
          <button aria-label="Collapse all" title="Collapse all" onClick={() => set({ open: new Set() })}><ListCollapse {...icon} /></button>
        </div>
      </div>
      <List
        className="tree"
        role="tree"
        label="Files in this JAR"
        focusable
        count={rows.length}
        row={row}
        scrollTo={nameRow >= 0 ? nameRow : index}
        onKeyDown={keys}
        onContextMenu={(e) => openMenu(e, [{ label: 'New file', run: () => startNaming('file', '') }, { label: 'New folder', run: () => startNaming('folder', '') }])}
        render={(i) => {
          const entry = rows[i]
          if (!entry) return null
          if (entry === 'name') return <NameBox key="name" depth={depth} />
          const { node, label, open: isOpen } = entry
          if (naming?.mode === 'rename' && naming.path === node.path) return <NameBox key="name" depth={entry.depth} />
          const folder = !!node.children
          const mark = flagged.get(node.path)
          return (
            <div
              key={node.path}
              role="treeitem"
              aria-selected={node.path === selected}
              aria-expanded={folder ? isOpen : undefined}
              aria-level={entry.depth + 1}
              title={states[node.state] ? `${label} (${states[node.state]})` : label}
              className={`row ${node.path === selected ? 'on' : ''} ${node.state ? `is-${node.state}` : ''}`}
              style={{ paddingLeft: 8 + entry.depth * 14 }}
              onClick={() => {
                set({ selected: node.path })
                if (folder) toggle(node.path)
                else openFile(node.path)
              }}
              onDoubleClick={() => !folder && openFile(node.path, { keep: true })}
              onContextMenu={(e) => menu(e, node.path, folder)}
            >
              {Array.from({ length: entry.depth }, (_, d) => <i key={d} className="guide" style={{ left: 15 + d * 14 }} />)}
              <span className={`twist ${isOpen ? 'open' : ''}`}>{folder && <ChevronRight {...small} />}</span>
              <FileIcon kind={node.kind} open={isOpen} />
              <span className="name">{label}</span>
              {mark && <i className={`dot ${mark}`} title="Has scan findings" />}
              {letters[node.state] && <b className="badge">{letters[node.state]}</b>}
            </div>
          )
        }}
      />
    </>
  )
}

type Group = { path: string; hits: Hit[] }
function group(hits: Hit[]): Group[] {
  const map = new Map<string, Hit[]>()
  for (const hit of hits) {
    const list = map.get(hit.path)
    if (list) list.push(hit)
    else map.set(hit.path, [hit])
  }
  return [...map].map(([path, list]) => ({ path, hits: list }))
}

const kinds: Record<string, string> = { string: 'text', call: 'uses', class: 'class', method: 'calls', field: 'reads', number: 'number', case: 'case', code: '' }

export function Hits({ hits, find }: { hits: Hit[]; find: string }) {
  const row = useRow()
  const [shut, setShut] = useState<Set<string>>(new Set())
  const rows = useMemo(() => group(hits).flatMap((g): (Group | Hit)[] => [g, ...(shut.has(g.path) ? [] : g.hits)]), [hits, shut])
  const go = (hit: Hit) => {
    if (hit.insn) openFile(hit.path, { insn: hit.insn, bytecode: hit.kind === 'code' })
    else if (hit.line) openFile(hit.path, { line: hit.line, text: find })
    else openFile(hit.path, { text: hit.kind === 'string' ? hit.text.replace(/^…/, '') : hit.text.slice(hit.text.lastIndexOf('.') + 1) })
  }
  const toggle = (path: string) =>
    setShut((s) => {
      const next = new Set(s)
      if (!next.delete(path)) next.add(path)
      return next
    })
  return (
    <List
      className="hits"
      count={rows.length}
      row={row}
      render={(i) => {
        const entry = rows[i]
        if ('hits' in entry) {
          return (
            <button key={`g${entry.path}`} className="row group" title={entry.path} onClick={() => toggle(entry.path)}>
              <span className={`twist ${shut.has(entry.path) ? '' : 'open'}`}><ChevronRight {...small} /></span>
              <FileIcon kind={kindOf(entry.path)} />
              <span className="name">{shownName(entry.path)} <small>{parentOf(entry.path).replaceAll('/', '.')}</small></span>
              <b className="count">{entry.hits.length}</b>
            </button>
          )
        }
        return (
          <button key={i} className="row hit" title={entry.text} onClick={() => go(entry)}>
            {(entry.line || kinds[entry.kind] !== '') && <small>{entry.line || (kinds[entry.insn === undefined ? entry.kind : ''] ?? entry.kind)}</small>}
            <span className="name mono"><Marked text={entry.text} find={find} /></span>
          </button>
        )
      }}
    />
  )
}

type Mode = 'text' | 'names' | 'numbers' | 'code'
const modes: [Mode, string][] = [['text', 'Text'], ['names', 'Names'], ['numbers', 'Numbers'], ['code', 'Code']]
const hints: Record<Mode, [string, string]> = {
  text: ['Search in all files', 'In classes you haven’t opened, this finds text and the names they use. '],
  names: ['Method or field name', 'Finds methods and fields by a part of their name. Right-click one for its usages.'],
  numbers: ['1337, 0x1F, 10..20 or >= 5', 'Finds numbers in the code, also as part of a range.'],
  code: ['INVOKE* java/lang/Runtime.exec', 'One instruction per line. * stands for anything, and a line with ... skips up to 20 instructions.'],
}

type Found = { hits: Hit[]; members: (Symbol & { file: string })[]; error: string }

function SearchAll() {
  const [mode, setMode] = useState<Mode>('text')
  const [queries, setQueries] = useState<Record<Mode, string>>({ text: '', names: '', numbers: '', code: '' })
  const [options, setOptions] = useState({ case: false, word: false, regex: false })
  const [again, setAgain] = useState(0)
  const [result, setResult] = useState<Found | null>(null)
  const jar = useStore((s) => s.jar)
  const row = useRow()
  const input = useRef<HTMLInputElement & HTMLTextAreaElement>(null)
  const query = queries[mode]
  const setQuery = (value: string) => setQueries((q) => ({ ...q, [mode]: value }))
  useEffect(() => {
    const element = input.current!
    const fill = (e: Event) => {
      setMode('text')
      setQueries((q) => ({ ...q, text: (e as CustomEvent<string>).detail }))
                                                                        
      setTimeout(() => input.current?.select())
    }
    element.addEventListener('fill', fill)
    return () => element.removeEventListener('fill', fill)
  }, [mode])
  useEffect(() => {
    if (query.trim().length < (mode === 'numbers' ? 1 : 2)) return setResult(null)
    let live = true
    const timer = setTimeout(async () => {
      await flush()
      const hits = (list: Hit[]): Found => ({ hits: list, members: [], error: '' })
      const work: Record<Mode, () => Promise<Found>> = {
        text: () => api.search(query, options).then(hits),
        names: () => api.tool('members', query.trim()).then(([text]) => ({ hits: [], error: '', members: lines(text).map((l) => ({ ...readSymbol(l), file: l.split('\t')[4] })) })),
        numbers: () => api.tool('find.numbers', query).then(([text]) => hits(readHits(text))),
        code: () => api.tool('find.code', query, String(options.regex)).then(([text]) => hits(readHits(text))),
      }
      const next = await work[mode]().catch((error) => ({ hits: [], members: [], error: String(error) }))
      if (live) setResult(next)
    }, 250)
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [query, options, again, mode, mode === 'text' ? null : jar])
  const option = (key: keyof typeof options, label: string, Icon: LucideIcon) => (
    <button aria-label={label} title={label} aria-pressed={options[key]} onClick={() => setOptions((o) => ({ ...o, [key]: !o[key] }))}><Icon {...icon} /></button>
  )
  const count = mode === 'names' ? (result?.members.length ?? 0) : (result?.hits.length ?? 0)
  const most = { text: 2000, names: 200, numbers: 5000, code: 5000 }[mode]
  const [hint, about] = hints[mode]
  return (
    <>
      <div className="side-head">
        <h2>Search</h2>
        <div className="switch" role="group" aria-label="Search for">
          {modes.map(([id, label]) => <button key={id} aria-pressed={mode === id} onClick={() => (setMode(id), setResult(null), setTimeout(() => input.current?.focus()))}>{label}</button>)}
        </div>
      </div>
      <div className={`search-box ${mode === 'code' ? 'tall' : ''}`}>
        {mode === 'code' ? <textarea id="search-all" ref={input} rows={3} value={query} placeholder={hint} spellCheck={false} aria-label="Instructions" onChange={(e) => setQuery(e.target.value)} />
          : <input id="search-all" key="line" ref={input} value={query} placeholder={hint} spellCheck={false} onChange={(e) => setQuery(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && setAgain((n) => n + 1)} />}
        {mode === 'text' && option('case', 'Match case', CaseSensitive)}
        {mode === 'text' && option('word', 'Whole word', WholeWord)}
        {(mode === 'text' || mode === 'code') && option('regex', 'Regular expression', Regex)}
      </div>
      <p className={`note ${result?.error ? 'bad' : ''}`}>
        {result?.error || (result ? (count >= most ? `First ${most.toLocaleString('en')} results. ` : `${count.toLocaleString('en')} result${count === 1 ? '' : 's'}. `) : about)}
        {mode === 'text' && !result?.error && <button className="link" onClick={() => void decompileAll().then(() => setAgain((n) => n + 1))}>Decompile all to search every line</button>}
      </p>
      {mode === 'names' ? (
        <List className="hits outline" count={result?.members.length ?? 0} row={row} render={(i) => {
          const member = result!.members[i]
          if (!member) return null
          const types = typeNames(member.desc)
          const text = member.kind === 'method' ? `${member.name}(${types.slice(0, -1).join(', ')})` : member.name
          return (
            <button key={i} className="row" title={`${member.owner.replaceAll('/', '.')}.${text}`} onClick={() => void follow(member)} onContextMenu={(e) => openMenu(e, [{ label: 'Go to', run: () => void follow(member) }, { label: 'Find usages', run: () => void usesOf(member) }, { label: 'Show bytecode', run: () => void follow(member, true) }])}>
              <b className={`mark ${member.kind}`}>{member.kind === 'method' ? 'M' : 'F'}</b>
              <span className="name"><Marked text={text} find={query.trim()} /><small>{simpleName(member.owner)}</small></span>
            </button>
          )
        }} />
      ) : <Hits hits={result?.hits ?? []} find={mode === 'text' && !options.regex ? query : ''} />}
    </>
  )
}

function Strings() {
  const { strings, side } = useStore()
  const [filter, setFilter] = useState('')
  const row = useRow()
  useEffect(() => {
    if (!strings && side === 'strings') void loadStrings()
  }, [strings, side])
  const shown = useMemo(() => {
    const find = filter.toLowerCase()
    return (strings ?? []).filter((s) => !find || s.text.toLowerCase().includes(find))
  }, [strings, filter])
  const go = (path: string, text: string) => openFile(path, { text })
  return (
    <>
      <div className="side-head"><h2>Strings</h2></div>
      <div className="search-box">
        <input value={filter} placeholder="Filter strings" spellCheck={false} onChange={(e) => setFilter(e.target.value)} />
        {filter && <button aria-label="Clear" onClick={() => setFilter('')}><X {...icon} /></button>}
      </div>
      <p className="note">{!strings ? 'Reading strings' : filter ? `${shown.length.toLocaleString('en')} of ${strings.length.toLocaleString('en')}` : `${strings.length.toLocaleString('en')} different strings in the code`}</p>
      <List
        className="hits"
        count={shown.length}
        row={row}
        render={(i) => {
          const { text, files } = shown[i]
          const places = files.map((f) => ({ label: shownName(f), run: () => go(f, text) }))
          return (
            <button
              key={i}
              className="row string"
              title={text.slice(0, 500)}
              onClick={(e) => (files.length === 1 ? go(files[0], text) : openMenu(e, places))}
              onContextMenu={(e) => openMenu(e, [{ label: 'Copy', run: () => copy(text) }, null, ...places])}
            >
              <span className="name mono"><Marked text={text.replace(/\s+/g, ' ').slice(0, 300)} find={filter} /></span>
              {files.length > 1 && <b className="count">{files.length}</b>}
            </button>
          )
        }}
      />
    </>
  )
}

                                                                                     
export function Side() {
  const { side, jar, layout } = useStore()
  if (!jar) return null
  return (
    <>
      <aside className="side" hidden={side !== 'files'} style={{ width: layout.side }} aria-label="Files"><Files /></aside>
      <aside className="side" hidden={side !== 'search'} style={{ width: layout.side }} aria-label="Search"><SearchAll key={jar.path} /></aside>
      <aside className="side" hidden={side !== 'strings'} style={{ width: layout.side }} aria-label="Strings"><Strings key={jar.path} /></aside>
      <aside className="side" hidden={side !== 'outline'} style={{ width: layout.side }} aria-label="Outline"><Outline key={jar.path} /></aside>
    </>
  )
}
