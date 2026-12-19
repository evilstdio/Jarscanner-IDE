import { Check, ChevronRight, Plus, Search, Trash2, X } from 'lucide-react'
import { useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { change, choose, follow, loadStrings, openFile, openJar, persist, refreshAccount, toast } from '../actions'
import { api, type Account } from '../api'
import { run, usable } from '../commands'
import { categories, commands, defaults, definitions, engineOptions, shortcutOf, spaced, type Category, type Command, type Definition } from '../settings'
import { get, set, useStore, type Menu as MenuType, type MenuItem } from '../store'
import { readSymbol, rows as lines, titleOf, type Symbol } from '../symbols'
import { className, isClass, kindOf, parentOf, shownName, visibleFiles } from '../tree'
import { FileIcon, List, Marked, small } from './bits'
import { Window } from './Window'

const planName = ({ plan_name, plan }: Account) => plan_name || (plan ? `${plan[0].toUpperCase()}${plan.slice(1)} plan` : 'Active')

                  

function Items({ items, x, y, up, back }: { items: MenuItem[]; x: number; y: number; up?: boolean; back?: () => void }) {
  const box = useRef<HTMLDivElement>(null)
  const [place, setPlace] = useState({ left: x, top: y, ready: false })
  const [at, setAt] = useState(-1)
  const [sub, setSub] = useState<{ index: number; x: number; y: number } | null>(null)
  useLayoutEffect(() => {
    const { offsetWidth: w, offsetHeight: h } = box.current!
    const top = up ? y - h : y
    setPlace({ left: Math.max(4, Math.min(x, innerWidth - w - 4)), top: Math.max(4, Math.min(top, innerHeight - h - 4)), ready: true })
  }, [x, y, up, items])
  useEffect(() => {
    if (!sub) box.current?.focus()
  }, [sub, place.ready])
  const openSub = (index: number) => {
    const row = box.current!.children[index].getBoundingClientRect()
    setSub({ index, x: row.right + 3, y: row.top - 5 })
  }
  const pick = (entry: MenuItem, index: number) => {
    if (!entry || entry.disabled) return
    if (entry.items) return openSub(index)
    set({ menu: null })
    entry.run?.()
  }
  const keys = (e: KeyboardEvent) => {
    e.stopPropagation()
    const step = (by: number) => {
      for (let i = 1; i <= items.length; i++) {
        const next = (at + by * i + items.length * 2 + (at < 0 && by < 0 ? 1 : 0)) % items.length
        if (items[next] && !items[next]!.disabled) return setAt(next)
      }
    }
    if (e.key === 'ArrowDown') step(1)
    else if (e.key === 'ArrowUp') step(-1)
    else if (e.key === 'Enter' || e.key === ' ') pick(items[at], at)
    else if (e.key === 'ArrowRight' && items[at]?.items) openSub(at)
    else if (e.key === 'ArrowLeft' && back) back()
    else if (e.key === 'Escape') set({ menu: null })
    else return
    e.preventDefault()
  }
  const anyChecked = items.some((i) => i?.checked !== undefined)
  return (
    <>
      <div ref={box} className="menu" role="menu" tabIndex={-1} style={{ left: place.left, top: place.top, visibility: place.ready ? undefined : 'hidden' }} onKeyDown={keys}>
        {items.map((entry, i) =>
          entry ? (
            <button
              key={i}
              role={entry.checked === undefined ? 'menuitem' : 'menuitemcheckbox'}
              aria-checked={entry.checked}
              disabled={entry.disabled}
              className={`${at === i || sub?.index === i ? 'on' : ''} ${entry.danger ? 'danger' : ''}`}
              tabIndex={-1}
              onMouseEnter={() => {
                setAt(i)
                if (entry.items && !entry.disabled) openSub(i)
                else setSub(null)
              }}
              onClick={() => pick(entry, i)}
            >
              {anyChecked && <span className="check">{entry.checked && <Check {...small} />}</span>}
              <span className="name">{entry.label}</span>
              {entry.keys && <kbd>{spaced(entry.keys)}</kbd>}
              {entry.items && <ChevronRight {...small} />}
            </button>
          ) : <hr key={i} />,
        )}
      </div>
      {sub && items[sub.index]?.items && <Items items={items[sub.index]!.items!} x={sub.x} y={sub.y} back={() => setSub(null)} />}
    </>
  )
}

export function Menu() {
  const menu = useStore((s) => s.menu)
  useEffect(() => {
    if (!menu) return
    const before = document.activeElement as HTMLElement | null
    const close = (e: Event) => {
      const target = e.target as HTMLElement
      if (target.closest?.('.menu') || (menu.owner && target.closest?.('[data-menu]'))) return
      set({ menu: null })
    }
    const gone = () => set({ menu: null })
    addEventListener('pointerdown', close, true)
    addEventListener('blur', gone)
    addEventListener('resize', gone)
    return () => {
      removeEventListener('pointerdown', close, true)
      removeEventListener('blur', gone)
      removeEventListener('resize', gone)
      if (before?.isConnected && document.activeElement === document.body) before.focus()
    }
  }, [menu])
  return menu && <Items key={`${menu.owner}${menu.x}:${menu.y}`} {...(menu as MenuType)} />
}

                           

                                                                                                             
export function score(name: string, query: string): number {
  const text = name.toLowerCase()
  const at = text.indexOf(query)
  if (at >= 0) return 1000 - at - (text.length - query.length) / 4 + (at === 0 ? 300 : /[A-Z]/.test(name[at]) || /\W/.test(name[at - 1] ?? '') ? 150 : 0)
  let points = 100
  let from = 0
  for (const letter of query) {
    const next = text.indexOf(letter, from)
    if (next < 0) return 0
    points += next === from && from > 0 ? 8 : /[A-Z]/.test(name[next]) ? 12 : -Math.min(next - from, 6)
    from = next + 1
  }
  return Math.max(1, points - text.length / 4)
}

type Pick = { key: string; label: string; detail?: string; keys?: string; icon?: React.ReactNode; find: string; run: () => void }

export function Palette() {
  const { palette, jar, strings, shortcuts } = useStore()
  const [query, setQuery] = useState('')
  const [at, setAt] = useState(0)
  const [members, setMembers] = useState<Symbol[]>([])
  useEffect(() => {
    const find = query.trim()
    if (palette !== 'files' || !/^[^\s>:/.]{2,}$/.test(find)) return setMembers([])
    let live = true
    const timer = setTimeout(() => void api.tool('members', find).then(([text]) => live && setMembers(lines(text).map(readSymbol)), () => live && setMembers([])), 150)
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [palette, query])
  useEffect(() => {
    setQuery(palette === 'commands' ? '>' : '')
    setAt(0)
    if (palette === 'files') void loadStrings()
  }, [palette])
  const files = useMemo(() => (jar ? visibleFiles(jar).map((e) => e.path) : []), [jar])
  const picks = useMemo((): Pick[] => {
    if (!palette) return []
    if (palette === 'link') {
      const link = query.trim()
      return /^https?:\/\/\S+\.\S+/i.test(link) ? [{ key: 'link', label: link, find: '', run: () => void openJar(link) }] : []
    }
    if (query.startsWith('>')) {
      const find = query.slice(1).trim().toLowerCase()
      return (Object.keys(commands) as Command[])
        .filter((id) => usable(id) && id !== 'commands')
        .map((id) => ({ id, points: find ? score(commands[id][0], find) : 1 }))
        .filter((c) => c.points > 0)
        .sort((a, b) => b.points - a.points)
        .map(({ id }) => ({ key: id, label: commands[id][0], keys: shortcuts[id], find, run: () => run(id) }))
    }
    const line = /^:(\d+)$/.exec(query)
    const tab = get().tabs.find((t) => t.id === get().active)
    if (line && tab) return [{ key: 'line', label: `Go to line ${line[1]}`, find: '', run: () => openFile(tab.path, { line: Number(line[1]) }) }]
    const find = query.trim().toLowerCase().replace(/\.(java|class)$/, '')
    const named = files
      .map((path) => ({ path, points: !find ? 1 : find.includes('/') || find.includes('.') ? (path.toLowerCase().replaceAll('/', '.').includes(find.replaceAll('/', '.')) ? 500 - path.length : 0) : score(shownName(path), find) }))
      .filter((f) => f.points > 0)
      .sort((a, b) => b.points - a.points)
      .slice(0, 100)
      .map(({ path }) => ({ key: path, label: shownName(path), detail: isClass(path) ? className(parentOf(path)) : parentOf(path), icon: <FileIcon kind={kindOf(path)} />, find, run: () => openFile(path, { keep: true }) }))
                                                                        
    const own = members
      .map((m) => ({ m, points: score(m.name, find) }))
      .filter((m) => m.points > 0)
      .sort((a, b) => b.points - a.points)
      .slice(0, 60)
      .map(({ m }) => ({ key: `${m.kind}${m.owner}${m.name}${m.desc}`, label: titleOf(m).replace(/^new /, ''), detail: className(`${m.owner}.class`), icon: <b className={`mark ${m.kind}`}>{m.kind === 'method' ? 'M' : 'F'}</b>, find, run: () => void follow(m) }))
    if (find.length < 3) return [...named, ...own]
    const texts = (strings ?? [])
      .filter((s) => s.text.toLowerCase().includes(query.trim().toLowerCase()))
      .slice(0, 50)
      .map((s, i) => ({ key: `s${i}`, label: s.text.replace(/\s+/g, ' ').slice(0, 160), detail: `text in ${shownName(s.files[0])}`, find: query.trim(), run: () => openFile(s.files[0], { text: s.text }) }))
    return [...named, ...own, ...texts]
  }, [palette, query, files, strings, shortcuts, members])
  if (!palette) return null
  const choose = (pick?: Pick) => {
    set({ palette: null })
    pick?.run()
  }
  const keys = (e: KeyboardEvent) => {
    const steps: Record<string, number> = { ArrowDown: 1, ArrowUp: -1, PageDown: 10, PageUp: -10 }
    if (e.key === 'Enter') choose(picks[at])
    else if (e.key === 'Escape') set({ palette: null })
    else if (steps[e.key]) setAt((i) => (Math.abs(steps[e.key]) === 1 ? (i + steps[e.key] + picks.length) % Math.max(1, picks.length) : Math.max(0, Math.min(picks.length - 1, i + steps[e.key]))))
    else return
    e.preventDefault()
  }
  return (
    <div className="veil" onPointerDown={(e) => e.target === e.currentTarget && set({ palette: null })}>
      <div className="palette" role="dialog" aria-label="Go to">
        <div className="palette-input">
          <Search {...small} />
          <input
            autoFocus
            value={query}
            spellCheck={false}
            placeholder={palette === 'link' ? 'Paste a link to a JAR, then press Enter. It is kept in memory only' : 'Class, method, field, file or string. Type > for commands, : for a line'}
            onChange={(e) => {
              setQuery(e.target.value)
              setAt(0)
            }}
            onKeyDown={keys}
            onBlur={() => document.hasFocus() && set({ palette: null })}
          />
        </div>
        {picks.length > 0 ? (
          <div className="palette-list" style={{ height: Math.min(picks.length, 12) * 30 + 8 }} onPointerDown={(e) => e.preventDefault()}>
            <List
              count={picks.length}
              row={30}
              scrollTo={at}
              render={(i) => {
                const pick = picks[i]
                if (!pick) return null
                return (
                  <button key={pick.key} className={`row ${i === at ? 'on' : ''}`} onMouseMove={() => at !== i && setAt(i)} onClick={() => choose(pick)}>
                    {pick.icon}
                    <span className="name"><Marked text={pick.label} find={pick.find} />{pick.detail && <small>{pick.detail}</small>}</span>
                    {pick.keys && <kbd>{spaced(pick.keys)}</kbd>}
                  </button>
                )
              }}
            />
          </div>
        ) : <p className="empty">{palette === 'link' ? 'The link should start with https:// and lead to the file itself' : 'Nothing found'}</p>}
      </div>
    </div>
  )
}

                                   

export function Dialog() {
  const dialog = useStore((s) => s.dialog)
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!dialog) return
    const before = document.activeElement as HTMLElement | null
    box.current?.querySelector<HTMLElement>('.main, .danger')?.focus()
    return () => before?.focus?.()
  }, [dialog])
  if (!dialog) return null
  const keys = (e: KeyboardEvent) => {
    e.stopPropagation()
    if (e.key === 'Escape') dialog.answer(null)
    if (e.key !== 'Tab') return
    const buttons = [...box.current!.querySelectorAll('button')]
    const next = (buttons.indexOf(document.activeElement as HTMLButtonElement) + (e.shiftKey ? -1 : 1) + buttons.length) % buttons.length
    buttons[next].focus()
    e.preventDefault()
  }
  return (
    <div className="veil dark">
      <div ref={box} className="dialog" role="alertdialog" aria-labelledby="dialog-title" aria-describedby="dialog-text" onKeyDown={keys}>
        <h2 id="dialog-title">{dialog.title}</h2>
        <p id="dialog-text">{dialog.text}</p>
        <div className="actions">
          {dialog.buttons.map((b) => <button key={b.value} className={`btn ${b.kind ?? ''}`} onClick={() => dialog.answer(b.value || null)}>{b.label}</button>)}
        </div>
      </div>
    </div>
  )
}

export function Toast() {
  const message = useStore((s) => s.toast)
  const [over, setOver] = useState(false)
  useEffect(() => {
    if (!message || over) return
    const timer = setTimeout(() => set({ toast: null }), message.kind === 'bad' ? 8000 : 4500)
    return () => clearTimeout(timer)
  }, [message, over])
  if (!message) return null
  return (
    <div className={`toast ${message.kind}`} role="status" onMouseEnter={() => setOver(true)} onMouseLeave={() => setOver(false)}>
      <span>{message.text}</span>
      {message.action && <button className="link" onClick={() => (set({ toast: null }), message.action!.run())}>{message.action.label}</button>}
      <button className="square" aria-label="Dismiss" onClick={() => set({ toast: null })}><X {...small} /></button>
    </div>
  )
}

                     

function Field({ definition: d }: { definition: Definition }) {
  const value = useStore((s) => s.settings[d.key])
  const [draft, setDraft] = useState(String(value))
  const [error, setError] = useState('')
  useEffect(() => setDraft(String(value)), [value])
  const id = `set-${d.key}`
  const type = (text: string) => {
    setDraft(text)
    if (!d.range) return change(d.key, text)
    const number = Number(text)
    const fine = text.trim() !== '' && Number.isInteger(number) && number >= d.range[0] && number <= d.range[1]
    setError(fine ? '' : `Use a number from ${d.range[0]} to ${d.range[1]}`)
    if (fine) change(d.key, number)
  }
  return (
    <div className={`field ${value !== defaults[d.key] ? 'modified' : ''}`}>
      <div className="field-head">
        <label htmlFor={id}>{d.title}</label>
        {value !== defaults[d.key] && <button className="link" onClick={() => (setError(''), change(d.key, defaults[d.key]))}>Reset</button>}
      </div>
      {typeof value === 'boolean' ? (
        <label className="check-line"><input id={id} type="checkbox" checked={value} onChange={(e) => change(d.key, e.target.checked)} /><span>{d.text}</span></label>
      ) : (
        <>
          <p>{d.text}</p>
          {d.options ? <select id={id} value={String(value)} onChange={(e) => change(d.key, e.target.value)}>{d.options.map((o) => <option key={o}>{o}</option>)}</select>
            : <input id={id} className={d.range ? 'short' : ''} value={draft} inputMode={d.range ? 'numeric' : undefined} spellCheck={false} aria-invalid={!!error} onChange={(e) => type(e.target.value)} onBlur={() => (setDraft(String(value)), setError(''))} />}
          {error && <p className="bad" role="alert">{error}</p>}
        </>
      )}
    </div>
  )
}

function Key() {
  const { hasKey, account, accountError } = useStore()
  const [value, setValue] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const save = async () => {
    setBusy(true)
    setError('')
    try {
      set({ account: await api.saveKey(value), hasKey: true, accountError: '' })
      setValue('')
      toast('API key saved')
    } catch (problem) {
      setError(String(problem))
    }
    setBusy(false)
  }
  const forget = () => void api.forgetKey().then(refreshAccount, (problem) => setError(String(problem)))
  const usage = account?.usage
  return (
    <div className="field">
      <div className="field-head"><label htmlFor="api-key">Jarscanner API key</label></div>
      <p>Only needed for scanning. It is kept in your system's password store.</p>
      {hasKey ? (
        <div className="key-line">
          <span className={accountError ? 'bad' : ''}>{accountError || (account ? `${planName(account)}${usage?.scans_limit ? `, ${(usage.scans_used ?? 0).toLocaleString('en')} of ${usage.scans_limit.toLocaleString('en')} scans used` : ''}` : 'Checking')}</span>
          {accountError && <button className="btn" onClick={() => void refreshAccount()}>Check again</button>}
          <button className="btn" onClick={forget}>Remove</button>
        </div>
      ) : (
        <form className="key-line" onSubmit={(e) => (e.preventDefault(), void save())}>
          <input id="api-key" type="password" autoComplete="off" placeholder="Paste your key" value={value} onChange={(e) => setValue(e.target.value)} />
          <button className="btn main" disabled={!value.trim() || busy}>{busy ? 'Checking' : 'Save'}</button>
        </form>
      )}
      {error && <p className="bad" role="alert">{error}</p>}
    </div>
  )
}

function Shortcuts({ find }: { find: string }) {
  const shortcuts = useStore((s) => s.shortcuts)
  const [recording, setRecording] = useState<Command | null>(null)
  const [error, setError] = useState<{ id: Command; text: string } | null>(null)
  const put = (id: Command, keys: string) => {
    set((s) => ({ shortcuts: { ...s.shortcuts, [id]: keys } }))
    setError(null)
    setRecording(null)
    persist()
  }
  useEffect(() => {
    if (!recording) return
    const press = (e: globalThis.KeyboardEvent) => {
      e.preventDefault()
      e.stopPropagation()
      if (e.key === 'Escape') return setRecording(null)
      if (e.key === 'Backspace' || e.key === 'Delete') return put(recording, '')
      const keys = shortcutOf(e)
      if (!keys) return
      if (!/Ctrl|Alt|^F\d|Shift\+F\d/.test(keys)) return setError({ id: recording, text: 'Use Ctrl, Alt or an F key' })
      const taken = (Object.keys(commands) as Command[]).find((id) => id !== recording && get().shortcuts[id] === keys)
      if (taken) return setError({ id: recording, text: `Already used by ${commands[taken][0]}` })
      if (/^Ctrl\+[ACVXYZ]$/.test(keys)) return setError({ id: recording, text: 'Used for editing text' })
      put(recording, keys)
    }
    const stop = () => setRecording(null)
    addEventListener('keydown', press, true)
    addEventListener('pointerdown', stop)
    return () => {
      removeEventListener('keydown', press, true)
      removeEventListener('pointerdown', stop)
    }
  }, [recording])
  const list = (Object.keys(commands) as Command[]).filter((id) => `${commands[id][0]} ${shortcuts[id]}`.toLowerCase().includes(find))
  return (
    <>
      {!find && <p className="hint">Click a shortcut, then press the new keys. Delete clears it, Esc cancels.</p>}
      {list.map((id) => (
        <div key={id} className="shortcut">
          <span>{commands[id][0]}</span>
          {error?.id === id && <small className="bad" role="alert">{error.text}</small>}
          {shortcuts[id] !== commands[id][1] && <button className="link" onClick={() => put(id, commands[id][1])}>Reset</button>}
          <button className={`key ${recording === id ? 'recording' : shortcuts[id] ? '' : 'none'}`} onClick={() => (setRecording(id), setError(null))}>{recording === id ? 'Press keys' : spaced(shortcuts[id]) || 'Not set'}</button>
        </div>
      ))}
    </>
  )
}

const credits: [string, string][] = [
  ['Vineflower', 'Apache 2.0'], ['CFR', 'MIT'], ['CafeDude', 'MIT'], ['dex2jar and dx', 'Apache 2.0'], ['SLF4J', 'MIT'], ['Procyon', 'Apache 2.0'], ['ASM', 'BSD 3-Clause'], ['Eclipse Compiler for Java', 'EPL 2.0'],
  ['Eclipse Temurin Java runtime', 'GPL 2.0 with Classpath Exception'], ['Monaco Editor', 'MIT'], ['Tauri', 'MIT or Apache 2.0'], ['React', 'MIT'], ['Lucide icons', 'ISC'], ['Host Grotesk and JetBrains Mono', 'OFL 1.1'],
]

function About() {
  return (
    <>
      <p className="hint">Jarscanner IDE 0.2.1. Opening, cleaning and building a JAR only reads it as data and never runs it. Your own scripts and plugins do run on this PC.</p>
      <h3>Built with</h3>
      <p className="hint">The full licence texts are in LICENSES.txt in the app’s folder.</p>
      {credits.map(([name, license]) => <div key={name} className="shortcut"><span>{name}</span><small>{license}</small></div>)}
    </>
  )
}

function EngineOptions({ engine }: { engine: string }) {
  const chosen = useStore((s) => s.choices[engine]) ?? {}
  const [open, setOpen] = useState(false)
  const [find, setFind] = useState('')
  const count = Object.keys(chosen).length
  const list = engineOptions[engine].filter(([key, title, text]) => `${key} ${title} ${text}`.toLowerCase().includes(find.trim().toLowerCase()))
  return (
    <div className="field">
      <button className="fold" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className={`twist ${open ? 'open' : ''}`}><ChevronRight {...small} /></span>
        <b>{engine} options</b>
        <small>{count ? `${count} changed` : `${engineOptions[engine].length} options`}</small>
      </button>
      {open && (
        <>
          <input className="option-filter" value={find} placeholder={`Filter ${engine} options`} spellCheck={false} onChange={(e) => setFind(e.target.value)} />
          {list.map(([key, title, text, type, usual]) => (
            <div key={key} className={`option ${key in chosen ? 'modified' : ''}`}>
              <label htmlFor={`o-${key}`}><b>{title}</b><small>{text}</small></label>
              {type === 'bool' ? (
                <select id={`o-${key}`} value={chosen[key] ?? ''} onChange={(e) => choose(engine, key, e.target.value)}>
                  <option value="">{usual === 'Automatic' || !['On', 'Off'].includes(usual) ? 'Automatic' : `${usual} (usual)`}</option>
                  <option value={engine === 'CFR' ? 'true' : '1'}>On</option>
                  <option value={engine === 'CFR' ? 'false' : '0'}>Off</option>
                </select>
              ) : <input id={`o-${key}`} value={chosen[key] ?? ''} placeholder={usual || 'Empty'} inputMode={type === 'int' ? 'numeric' : undefined} spellCheck={false} onChange={(e) => (type !== 'int' || /^\d{0,9}$/.test(e.target.value)) && choose(engine, key, e.target.value)} />}
            </div>
          ))}
          {!list.length && <p className="empty">No option matches that</p>}
        </>
      )}
    </div>
  )
}

function Snippets() {
  const snippets = useStore((s) => s.snippets)
  const put = (next: typeof snippets) => {
    set({ snippets: next })
    persist()
  }
  return (
    <div className="field">
      <div className="field-head"><label>Snippets</label></div>
      <p>Instructions you use often. Type the name in the bytecode view and pick it from the list.</p>
      {snippets.map((snippet, i) => (
        <div key={i} className="snippet">
          <input aria-label="Snippet name" value={snippet.name} placeholder="Name" spellCheck={false} onChange={(e) => put(snippets.map((s, j) => (j === i ? { ...s, name: e.target.value } : s)))} />
          <button className="square" aria-label={`Delete ${snippet.name || 'snippet'}`} onClick={() => put(snippets.filter((_, j) => j !== i))}><Trash2 {...small} /></button>
          <textarea aria-label="Instructions" rows={Math.min(8, snippet.text.split('\n').length)} value={snippet.text} spellCheck={false} onChange={(e) => put(snippets.map((s, j) => (j === i ? { ...s, text: e.target.value } : s)))} />
        </div>
      ))}
      <button className="btn" onClick={() => put([...snippets, { name: '', text: '' }])}><Plus {...small} />Add snippet</button>
    </div>
  )
}

export function SettingsWindow() {
  const open = useStore((s) => s.window)
  const [find, setFind] = useState('')
  useEffect(() => {
    setFind('')
    if (open) document.querySelector<HTMLInputElement>('.settings-search input')?.focus()
  }, [open])
  if (!open) return null
  const query = find.trim().toLowerCase()
  const matching = (category: Category) => definitions.filter((d) => d.category === category && (!query || `${category} ${d.title} ${d.text} ${d.options?.join(' ') ?? ''}`.toLowerCase().includes(query)))
  const section = (category: Category) => {
    const fields = category === 'Common' ? definitions.filter((d) => d.common) : matching(category)
    const key = (category === 'Scanning' || category === 'Common') && (!query || 'scanning jarscanner api key'.includes(query))
    const keys = category === 'Shortcuts'
    const engines = category === 'Decompiler' && (!query || 'decompiler vineflower cfr options'.includes(query))
    const snippets = category === 'Bytecode' && (!query || 'bytecode snippets'.includes(query))
    if (query && !fields.length && !key && !engines && !snippets && !(keys && Object.entries(commands).some(([id, [name]]) => `${name} ${get().shortcuts[id as Command]}`.toLowerCase().includes(query)))) return null
    return (
      <section key={category}>
        <h2>{category === 'Common' ? 'Commonly used' : category === 'Shortcuts' ? 'Keyboard shortcuts' : category}</h2>
        {key && <Key />}
        {fields.map((d) => <Field key={d.key} definition={d} />)}
        {engines && Object.keys(engineOptions).map((e) => <EngineOptions key={e} engine={e} />)}
        {snippets && <Snippets />}
        {keys && <Shortcuts find={query} />}
        {category === 'About' && <About />}
      </section>
    )
  }
  const shown = query ? categories.slice(1, -1).map(section).filter(Boolean) : [section(open.category)]
  return (
    <Window title="Settings" close={() => set({ window: null })}>
      <div className="settings-search"><Search {...small} /><input value={find} placeholder="Search settings" spellCheck={false} onChange={(e) => setFind(e.target.value)} /></div>
      <nav aria-label="Settings groups">
        {categories.map((c) => <button key={c} aria-current={!query && open.category === c} onClick={() => (setFind(''), set({ window: { category: c } }))}>{c === 'Common' ? 'Commonly used' : c}</button>)}
      </nav>
      <div className="settings-body" key={query || open.category}>{shown.length ? shown : <p className="empty">No settings match that</p>}</div>
    </Window>
  )
}
