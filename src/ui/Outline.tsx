import { ArrowDownAZ, X } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { follow, openFile, plural, renameSymbol, usesOf } from '../actions'
import { api } from '../api'
import { activeTab, useStore } from '../store'
import { rows as lines, simpleName, titleOf, typeNames, type Symbol } from '../symbols'
import { isClass, shownName } from '../tree'
import { copy, icon, List, Marked, openMenu, useRow } from './bits'

type Member = Symbol & { access: number; insn: number }
type Entry = { member: Member; depth: number } | { title: string } | { relative: string; file: string; depth: number }

const letters = { class: 'C', method: 'M', field: 'F' }

                                                    
function describe(m: Member): [string, string] {
  if (m.kind === 'class') return [simpleName(m.owner), '']
  const types = typeNames(m.desc)
  if (m.kind === 'field') return [m.name, types[0]]
  const inside = `(${types.slice(0, -1).join(', ')})`
  if (m.name === '<init>') return [simpleName(m.owner) + inside, '']
  return m.name === '<clinit>' ? ['static code', ''] : [m.name + inside, types.at(-1)!]
}

function NewName({ symbol, done }: { symbol: Symbol; done: () => void }) {
  const [value, setValue] = useState(symbol.kind === 'class' ? simpleName(symbol.owner) : symbol.name)
  const [error, setError] = useState('')
  const finish = async () => {
    const problem = await renameSymbol(symbol, value)
    if (problem) setError(problem)
    else done()
  }
  return (
    <div className="naming grow">
      <input autoFocus value={value} spellCheck={false} aria-label="New name" aria-invalid={!!error} onFocus={(e) => e.target.select()} onBlur={done} onClick={(e) => e.stopPropagation()}
        onChange={(e) => (setValue(e.target.value), setError(''))}
        onKeyDown={(e) => {
          e.stopPropagation()
          if (e.key === 'Enter') void finish()
          if (e.key === 'Escape') done()
        }} />
      {error && <div className="name-error" role="alert">{error}</div>}
    </div>
  )
}

                                                                  
export function Outline() {
  const { jar, side } = useStore()
  const tab = useStore(activeTab)
  const path = tab && isClass(tab.path) ? tab.path : ''
  const [members, setMembers] = useState<Member[]>([])
  const [relatives, setRelatives] = useState<{ relative: string; file: string; depth: number }[]>([])
  const [filter, setFilter] = useState('')
  const [sorted, setSorted] = useState(false)
  const [naming, setNaming] = useState<Member | null>(null)
  const [error, setError] = useState('')
  const row = useRow()
  const shown = side === 'outline'
  useEffect(() => {
    setNaming(null)
    if (!shown || !path) return setMembers([]), setRelatives([])
    let live = true
    void (async () => {
      try {
        const [text] = await api.tool('outline', path)
        if (!live) return
        const all = lines(text).map((line): Member => {
          const [kind, owner, name, desc, access, insn] = line.split('\t')
          return { kind: kind as Symbol['kind'], owner, name, desc, access: Number(access), insn: Number(insn) }
        })
        setMembers(all)
        setError('')
        const [tree] = all.length ? await api.tool('hierarchy', all[0].owner) : ['']
        if (live) setRelatives(lines(tree).map((l) => l.split('\t')).map(([depth, relative, file]) => ({ relative, file, depth: Number(depth) })))
      } catch (problem) {
        if (live) setError(String(problem))
      }
    })()
    return () => {
      live = false
    }
  }, [path, jar, shown])
  const entries = useMemo((): Entry[] => {
    const find = filter.toLowerCase()
    const types = members.filter((m) => m.kind === 'class')
    const order = (a: Member, b: Member) => (sorted ? describe(a)[0].localeCompare(describe(b)[0], 'en', { numeric: true }) : 0)
    const top = types[0]?.owner ?? ''
    const list: Entry[] = types.flatMap((type) => {
                                             
      const own = members.filter((m) => m.kind !== 'class' && m.owner === type.owner && !(m.access & 0x1000) && (!find || describe(m)[0].toLowerCase().includes(find)))
      const depth = type.owner === top ? 0 : type.owner.slice(top.length).split('$').length - 1
      if (find && !own.length && !simpleName(type.owner).toLowerCase().includes(find)) return []
      return [{ member: type, depth }, ...[...own.filter((m) => m.kind === 'field').sort(order), ...own.filter((m) => m.kind === 'method').sort(order)].map((member) => ({ member, depth: depth + 1 }))]
    })
    const near = relatives.filter((r) => r.relative !== 'java/lang/Object' && (!find || r.relative.toLowerCase().includes(find)))
    const parents = near.filter((r) => r.depth < 0).map((r) => ({ ...r, depth: 0 }))
    const children = near.filter((r) => r.depth > 0).map((r) => ({ ...r, depth: r.depth - 1 }))
    return [...list, ...(parents.length ? [{ title: 'Extends and implements' }, ...parents] : []), ...(children.length ? [{ title: 'Extended by' }, ...children] : [])]
  }, [members, relatives, filter, sorted])
  return (
    <>
      <div className="side-head">
        <h2 title={path}>{path ? shownName(path) : 'Outline'}</h2>
        <div className="tools"><button aria-label="Sort by name" title="Sort by name" aria-pressed={sorted} onClick={() => setSorted(!sorted)}><ArrowDownAZ {...icon} /></button></div>
      </div>
      <div className="search-box">
        <input value={filter} placeholder="Filter methods and fields" spellCheck={false} onChange={(e) => setFilter(e.target.value)} />
        {filter && <button aria-label="Clear" onClick={() => setFilter('')}><X {...icon} /></button>}
      </div>
      <p className={`note ${error ? 'bad' : ''}`}>{error || (path ? `${plural(members.filter((m) => m.kind === 'method').length, 'method')}, ${plural(members.filter((m) => m.kind === 'field').length, 'field')}` : 'Open a class to see what is in it')}</p>
      <List className="hits outline" count={entries.length} row={row} render={(i) => {
        const entry = entries[i]
        if (!entry) return null
        if ('title' in entry) return <div key={entry.title} className="row heading">{entry.title}</div>
        if ('relative' in entry) {
          return (
            <button key={`${i}${entry.relative}`} className="row" style={{ paddingLeft: 8 + entry.depth * 14 }} title={entry.relative} disabled={!entry.file} onClick={() => openFile(entry.file)}>
              <b className="mark class">C</b>
              <span className="name">{simpleName(entry.relative)}<small>{entry.relative.slice(0, Math.max(0, entry.relative.lastIndexOf('/'))).replaceAll('/', '.')}</small></span>
            </button>
          )
        }
        const { member, depth } = entry
        const [name, type] = describe(member)
        const key = `${member.kind}${member.owner}.${member.name}${member.desc}`
        if (naming === member) return <div key={key} className="row" style={{ paddingLeft: 8 + depth * 14 }}><b className={`mark ${member.kind}`}>{letters[member.kind]}</b><NewName symbol={member} done={() => setNaming(null)} /></div>
        const go = (bytecode = false) => void follow(member, bytecode)
        return (
          <button key={key} className="row" style={{ paddingLeft: 8 + depth * 14 }} title={`${titleOf(member)}${type ? `: ${type}` : ''}`} onClick={() => go()}
            onKeyDown={(e) => e.key === 'F2' && setNaming(member)}
            onContextMenu={(e) => openMenu(e, [
              { label: 'Go to', run: () => go() },
              { label: 'Show bytecode', run: () => go(true) },
              { label: 'Find usages', run: () => void usesOf(member) },
              null,
              { label: 'Rename', keys: 'F2', disabled: member.name.startsWith('<'), run: () => setNaming(member) },
              null,
              { label: 'Copy name', run: () => copy(member.kind === 'class' ? member.owner.replace(/[/$]/g, '.') : member.name) },
              { label: 'Copy for bytecode', run: () => copy(member.kind === 'class' ? member.owner : `${member.owner}.${member.name} ${member.desc}`) },
            ])}>
            <b className={`mark ${member.kind} ${member.access & 2 ? 'hollow' : ''}`}>{letters[member.kind]}</b>
            <span className="name"><Marked text={name} find={filter} />{type && <small>{type}</small>}</span>
          </button>
        )
      }} />
    </>
  )
}
