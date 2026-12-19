import { open as pickFile } from '@tauri-apps/plugin-dialog'
import { ArrowDown, ArrowLeft, ArrowUp, GripVertical, Plus, RefreshCw, Trash2 } from 'lucide-react'
import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { applyChange, ask, baseName, exportNames, fail, importNames, nameFormats, openFile, openProgram, persist, plural, renamedClasses, repair, toast } from '../actions'
import { api, type Script } from '../api'
import { flush } from '../docs'
import { choiceLines } from '../settings'
import { activeTab, get, set, useStore, type ToolSection } from '../store'
import { rows as lines, simpleName, typeNames } from '../symbols'
import { isClass, outerOf, parentOf, shownName } from '../tree'
import { List, small } from './bits'
import { CodeBox, DiffBox, Window } from './Window'

const tell = (problem: unknown) => String(problem).replace(/^Error: /, '')

function Page({ title, text, foot, children }: { title: string; text?: string; foot?: ReactNode; children: ReactNode }) {
  return (
    <div className="page">
      <div className="page-body">
        <h2>{title}</h2>
        {text && <p className="hint">{text}</p>}
        {children}
      </div>
      {foot && <div className="page-foot">{foot}</div>}
    </div>
  )
}

                     

const groups: [string, string][] = [['java', 'Compiled for'], ['use', 'What the code does'], ['sign', 'Worth a look'], ['entry', 'Where it starts'], ['native', 'Native methods'], ['large', 'Very large methods'], ['missing', 'Classes that aren’t in this JAR']]

function Overview() {
  const jar = useStore((s) => s.jar)
  const [facts, setFacts] = useState<string[][] | null>(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let live = true
    api.tool('summary').then(([text]) => live && (setFacts(lines(text).map((l) => l.split('\t'))), setError('')), (problem) => live && setError(tell(problem)))
    return () => {
      live = false
    }
  }, [jar])
  const of = (kind: string) => (facts ?? []).filter((f) => f[0] === kind)
  const damaged = of('sign').some((f) => f[1].startsWith('Damaged'))
  return (
    <Page title={jar!.name}>
      {error && <p className="hint bad">{error}</p>}
      {!facts && !error && <div className="center"><i className="spin large" /></div>}
      {facts && (
        <>
          <div className="tiles">{of('count').map(([, label, value]) => <div key={label}><b>{value}</b><small>{label}</small></div>)}</div>
          {groups.map(([kind, label]) => of(kind).length > 0 && (
            <section key={kind}>
              <h3>{label}</h3>
              {of(kind).map(([, text, detail, file, insn], i) => (
                file ? <button key={i} className="shortcut" onClick={() => openFile(file, { insn: Number(insn), keep: true })}><span className="name">{text}</span><small>{detail}</small></button>
                  : <div key={i} className="shortcut"><span className="name">{text}</span>{kind === 'sign' && damaged && text.startsWith('Damaged') && <button className="btn slim" onClick={() => void repair()}>Repair</button>}<small>{kind === 'java' || kind === 'missing' ? `${detail} ${detail === '1' ? 'class' : 'classes'}` : detail}</small></div>
              ))}
            </section>
          ))}
        </>
      )}
    </Page>
  )
}

                     

type Step = { id: string; group: string; title: string; about: string; on: boolean }
let steps: Step[] | null = null
let passes = 3

function Clean() {
  const { jar, busy, active } = useStore()
  const [list, setList] = useState<Step[]>(steps ?? [])
  const [times, setTimes] = useState(String(passes))
  const [where, setWhere] = useState<'all' | 'package' | 'class'>('all')
  const [view, setView] = useState<'java' | 'bytecode'>('java')
  const [preview, setPreview] = useState<{ before: string; after: string; note: string } | null>(null)
  const [looking, setLooking] = useState(false)
  const [error, setError] = useState('')
  const [drag, setDrag] = useState('')
  const tab = activeTab()
  const path = tab && isClass(tab.path) ? tab.path : ''
  const keep = (next: Step[]) => setList((steps = next))
  useEffect(() => {
    if (steps) return
    api.tool('tools').then(([text]) => {
      const all = lines(text).map((l) => l.split('\t'))
                                                                                       
      const rank = (n: string) => (Number(n) < 0 ? 999 : Number(n))
      keep(all.sort((a, b) => rank(a[4]) - rank(b[4])).map(([id, group, title, about, order]) => ({ id, group, title, about, on: Number(order) >= 0 })))
    }, (problem) => setError(tell(problem)))
  }, [])
  useEffect(() => setPreview(null), [active, jar])
  const chosen = list.filter((s) => s.on).map((s) => s.id).join('\n')
  const count = Math.max(1, Math.min(50, Math.round(Number(times)) || 1))
  const look = async (as = view) => {
    setLooking(true)
    setError('')
    await flush()
    await api.tool('clean.preview', as, path, chosen, String(count)).then(([before, after, note]) => setPreview({ before, after, note }), (problem) => setError(tell(problem)))
    setLooking(false)
  }
  const apply = async () => {
    const paths = where === 'all' ? [] : jar!.entries.map((e) => e.path).filter((p) => isClass(p) && (where === 'package' ? parentOf(p) === parentOf(path) : p === path || outerOf(p) === path))
    setPreview(null)
    setError('')
    await applyChange(() => api.apply('clean', [chosen, String(count), paths.join('\n')], 'Clean up code'), 'Cleaning up', {}, setError)
  }
  const move = (from: number, to: number) => {
    if (to < 0 || to >= list.length || from === to) return
    const next = [...list]
    next.splice(to, 0, ...next.splice(from, 1))
    keep(next)
  }
  const changed = preview && preview.before !== preview.after
  return (
    <Page
      title={preview ? `Preview of ${shownName(path)}` : 'Clean up obfuscated code'}
      text={preview ? undefined : 'The steps run from top to bottom, again and again until nothing changes. Drag them to change the order. You can undo the result.'}
      foot={(
        <>
          {preview ? (
            <>
              <button className="btn" onClick={() => setPreview(null)}><ArrowLeft {...small} />Back to the steps</button>
              <div className="switch" role="group" aria-label="View">
                {(['java', 'bytecode'] as const).map((v) => <button key={v} aria-pressed={view === v} onClick={() => (setView(v), void look(v))}>{v === 'java' ? 'Java' : 'Bytecode'}</button>)}
              </div>
            </>
          ) : (
            <>
              <label>At most <input className="short" inputMode="numeric" value={times} onChange={(e) => (setTimes(e.target.value), (passes = Number(e.target.value) || 1))} onBlur={() => setTimes(String(count))} /> rounds</label>
              <button className="btn" disabled={!path || !chosen || looking} title={path ? undefined : 'Open a class to preview it'} onClick={() => void look()}>{looking ? 'Working' : 'Preview'}</button>
            </>
          )}
          <span className="grow" />
          <select aria-label="Where" value={where} onChange={(e) => setWhere(e.target.value as typeof where)}>
            <option value="all">Whole JAR</option>
            <option value="package" disabled={!path}>This package</option>
            <option value="class" disabled={!path}>This class</option>
          </select>
          <button className="btn main" disabled={!chosen || !!busy} onClick={() => void apply()}>{busy || 'Clean up'}</button>
        </>
      )}
    >
      {error && <p className="hint bad">{error}</p>}
      {preview ? (
        <>
          <p className="hint">{changed ? lines(preview.note).join(', ') : 'These steps don’t change this class.'}</p>
          <DiffBox before={preview.before} after={preview.after} language={view} />
        </>
      ) : (
        <div className="steps">
          {list.map((step, i) => (
            <div
              key={step.id}
              className={`step ${drag === step.id ? 'dragged' : ''}`}
              draggable
              onDragStart={(e) => {
                e.dataTransfer.effectAllowed = 'move'
                setDrag(step.id)
              }}
              onDragEnd={() => setDrag('')}
              onDragOver={(e) => {
                const from = list.findIndex((s) => s.id === drag)
                if (from < 0) return
                e.preventDefault()
                if (from !== i) move(from, i)
              }}
            >
              <GripVertical {...small} className="grip" />
              <label>
                <input type="checkbox" checked={step.on} onChange={(e) => keep(list.map((s) => (s === step ? { ...s, on: e.target.checked } : s)))} />
                <span><b>{step.title}</b><small>{step.about}</small></span>
              </label>
              <small className="kind">{step.group}</small>
              <button className="square" aria-label={`Move ${step.title} up`} disabled={!i} onClick={() => move(i, i - 1)}><ArrowUp {...small} /></button>
              <button className="square" aria-label={`Move ${step.title} down`} disabled={i === list.length - 1} onClick={() => move(i, i + 1)}><ArrowDown {...small} /></button>
            </div>
          ))}
        </div>
      )}
    </Page>
  )
}

                  

const what: [string, string][] = [['classes', 'Classes'], ['packages', 'Packages'], ['methods', 'Methods'], ['fields', 'Fields']]
const when: [string, string][] = [['illegal', 'Names Java code can’t use'], ['keywords', 'Java keywords, such as if or do'], ['space', 'Names with spaces or invisible characters'], ['foreign', 'Names with letters outside the English alphabet'], ['all', 'Every name']]
let rules: Record<string, string> = { classes: 'true', packages: 'true', methods: 'true', fields: 'true', illegal: 'true', keywords: 'true', space: 'true', foreign: 'false', all: 'false', shorter: '', longer: '', only: '', never: '' }

                                              
const nameRow = (line: string): [string, string, string] => {
  const p = line.split('\t')
  if (p[0] === 'c') return ['Class', p[1].replaceAll('/', '.'), p[2].replaceAll('/', '.')]
  const types = p[0] === 'm' ? `(${typeNames(p[3]).slice(0, -1).join(', ')})` : ''
  return [p[0] === 'm' ? 'Method' : 'Field', `${simpleName(p[1])}.${p[2]}${types}`, p[4]]
}

function Names() {
  const { jar, busy } = useStore()
  const [now, setNow] = useState(rules)
  const [found, setFound] = useState<string[] | null>(null)
  const [error, setError] = useState('')
  const [format, setFormat] = useState(nameFormats[0])
  useEffect(() => setFound(null), [jar])
  const put = (key: string, value: string) => {
    setNow((rules = { ...rules, [key]: value }))
    setFound(null)
  }
  const look = async (): Promise<string[]> => {
    setError('')
    await flush()
    return api.tool('names', Object.entries(rules).map(([k, v]) => `${k}=${v}`).join('\n')).then(([text]) => lines(text), (problem) => (setError(tell(problem)), []))
  }
  const apply = async () => {
    const mapping = (found ?? (await look())).join('\n')
    if (!mapping) return void (rules && toast('No name fits these rules'))
    await applyChange(() => api.apply('rename', [`${mapping}\n`], 'Replace names'), 'Renaming', renamedClasses(mapping), setError)
  }
  const box = ([key, label]: [string, string]) => <label key={key} className="check-line"><input type="checkbox" checked={now[key] === 'true'} onChange={(e) => put(key, String(e.target.checked))} /><span>{label}</span></label>
  const text = (key: string, label: string, hint: string, short = false) => (
    <label className="line-field"><span>{label}</span><input className={short ? 'short' : ''} inputMode={short ? 'numeric' : undefined} value={now[key]} placeholder={hint} spellCheck={false} onChange={(e) => put(key, e.target.value)} /></label>
  )
  return (
    <Page
      title={found ? plural(found.length, 'new name') : 'Replace unreadable names'}
      text={found ? undefined : 'Gives numbered names such as Class12 to everything that fits the rules. Every use is updated, and you can undo it.'}
      foot={(
        <>
          {found ? <button className="btn" onClick={() => setFound(null)}><ArrowLeft {...small} />Back to the rules</button> : <button className="btn" onClick={() => void look().then((f) => setFound(f))}>Preview</button>}
          <span className="grow" />
          <button className="btn main" disabled={!!busy || found?.length === 0} onClick={() => void apply()}>{busy || 'Rename'}</button>
        </>
      )}
    >
      {error && <p className="hint bad">{error}</p>}
      {found ? (
        found.length ? (
          <List className="table" count={found.length} row={26} render={(i) => {
            if (!found[i]) return null
            const [kind, from, to] = nameRow(found[i])
            return <div key={i} className="row names-row"><small>{kind}</small><span className="name mono" title={from}>{from}</span><span className="name mono" title={to}>{to}</span></div>
          }} />
        ) : !error && <p className="empty">No name fits these rules</p>
      ) : (
        <>
          <div className="columns">
            <section><h3>What to rename</h3>{what.map(box)}</section>
            <section><h3>Which names</h3>{when.map(box)}</section>
          </div>
          <section>
            <h3>More rules</h3>
            {text('shorter', 'Names shorter than', '3', true)}
            {text('longer', 'Names longer than', '60', true)}
            {text('only', 'Also names that match', 'Regular expression, such as ^net/example/')}
            {text('never', 'Never names that match', 'Regular expression, such as ^org/library/')}
          </section>
          <section>
            <h3>Names in a file</h3>
            <p className="hint">Use a list of names from another tool, or save the names you gave here.</p>
            <div className="button-line">
              <button className="btn" disabled={!!busy} onClick={() => void importNames()}>Import names</button>
              <span className="grow" />
              <select aria-label="Format" value={format} onChange={(e) => setFormat(e.target.value)}>{nameFormats.map((f) => <option key={f}>{f}</option>)}</select>
              <button className="btn" disabled={!jar!.named} title={jar!.named ? undefined : 'Nothing was renamed yet'} onClick={() => void exportNames(format)}>Export names</button>
            </div>
          </section>
        </>
      )}
    </Page>
  )
}

                      

type Pair = { own: string; other: string; percent: number; members: string[][] }
let compared: { path: string; name: string; pairs: Pair[]; jar: string } | null = null
let likeness = 60

function Compare() {
  const { jar, busy, settings } = useStore()
  const [result, setResult] = useState(compared?.jar === jar!.path ? compared : null)
  const [percent, setPercent] = useState(String(likeness))
  const [working, setWorking] = useState(false)
  const [error, setError] = useState('')
  const [changedOnly, setChangedOnly] = useState(false)
  const [filter, setFilter] = useState('')
  const [open, setOpen] = useState<{ pair: Pair; before: string; after: string } | null>(null)
  const least = Math.max(1, Math.min(100, Math.round(Number(percent)) || 60))
  const compare = async (path?: string | null) => {
    path ??= await pickFile({ multiple: false, filters: [{ name: 'Java and Android files', extensions: ['jar', 'zip', 'war', 'apk', 'dex'] }] })
    if (!path) return
    setWorking(true)
    setError('')
    setOpen(null)
    await flush()
    try {
      const { name, text } = await api.similar(path, (likeness = least))
      const pairs: Pair[] = []
      for (const line of lines(text)) {
        const p = line.split('\t')
        if (p[0] === 'c') pairs.push({ own: p[1], other: p[2], percent: Number(p[3]), members: [] })
        else pairs.at(-1)?.members.push(p)
      }
      setResult((compared = { path, name, pairs, jar: jar!.path }))
    } catch (problem) {
      setError(tell(problem))
    }
    setWorking(false)
  }
  const shown = useMemo(() => {
    const find = filter.toLowerCase()
    return (result?.pairs ?? []).filter((p) => (!changedOnly || p.percent < 100 || p.own !== p.other) && (!find || `${p.own} ${p.other}`.toLowerCase().replaceAll('/', '.').includes(find.replaceAll('/', '.'))))
  }, [result, changedOnly, filter])
  const total = useMemo(() => jar!.entries.filter((e) => isClass(e.path)).length, [jar])
  const pathOf = (name: string) => jar!.entries.find((e) => e.path === `${name}.class`)?.path ?? jar!.entries.find((e) => e.path.endsWith(`/${name}.class`))?.path
  const show = async (pair: Pair) => {
    const path = pathOf(pair.own)
    if (!path) return setError('This class has another name now. Compare again.')
    setWorking(true)
    setError('')
    try {
      const { engine, timeLimit } = settings
      const own = (await api.decompile(path, engine, settings.fallback, timeLimit, choiceLines(get().choices))).text
      setOpen({ pair, before: await api.otherSource(pair.other, engine, timeLimit), after: own })
    } catch (problem) {
      setError(tell(problem))
    }
    setWorking(false)
  }
  const take = async () => {
    const mapping = result!.pairs.flatMap((p) => [
      ...(p.own === p.other ? [] : [`c\t${p.own}\t${p.other}`]),
      ...p.members.filter((m) => m[1] !== m[3] && !m[1].startsWith('<')).map(([kind, name, desc, other]) => `${kind}\t${p.own}\t${name}\t${desc}\t${other}`),
    ]).join('\n')
    if (!mapping) return toast('The names are already the same')
    if (await applyChange(() => api.apply('rename', [`${mapping}\n`], `Use names from ${result!.name}`), 'Renaming', renamedClasses(mapping), setError)) setResult((compared = null))
  }
  return (
    <Page
      title={open ? simpleName(open.pair.own) : result ? `Compared with ${result.name}` : 'Compare with another JAR'}
      text={open ? `${open.pair.other.replaceAll('/', '.')} on the left, ${open.pair.own.replaceAll('/', '.')} from this JAR on the right. ${open.pair.percent}% alike.` : result ? `${plural(result.pairs.length, 'class')} of ${total.toLocaleString('en')} have a match.` : 'Finds classes that do the same, even when their names are different. Handy for comparing two versions, or an obfuscated JAR with a readable one.'}
      foot={(
        <>
          {open ? <button className="btn" onClick={() => setOpen(null)}><ArrowLeft {...small} />Back to the list</button>
            : <label>At least <input className="short" inputMode="numeric" value={percent} onChange={(e) => setPercent(e.target.value)} onBlur={() => setPercent(String(least))} /> % alike</label>}
          {working && <i className="spin" />}
          <span className="grow" />
          {result && !open && <button className="btn" disabled={working || !!busy || !result.pairs.length} title="Gives the classes, methods and fields here the names they have in the other JAR" onClick={() => void take()}>Use its names</button>}
          {result && !open && <button className="btn" disabled={working} onClick={() => void compare(result.path)}>Compare again</button>}
          {!open && <button className="btn main" disabled={working} onClick={() => void compare()}>Choose JAR</button>}
        </>
      )}
    >
      {error && <p className="hint bad">{error}</p>}
      {open ? <DiffBox before={open.before} after={open.after} language="java" /> : result && (
        <>
          <div className="filter-line">
            <input value={filter} placeholder="Filter classes" spellCheck={false} onChange={(e) => setFilter(e.target.value)} />
            <label className="check-line"><input type="checkbox" checked={changedOnly} onChange={(e) => setChangedOnly(e.target.checked)} /><span>Only differences</span></label>
          </div>
          <List className="table" count={shown.length} row={26} render={(i) => shown[i] && (
            <button key={shown[i].own} className="row names-row" onClick={() => void show(shown[i])}>
              <small>{shown[i].percent}%</small>
              <span className="name mono" title={shown[i].own}>{shown[i].own.replaceAll('/', '.')}</span>
              <span className="name mono" title={shown[i].other}>{shown[i].own === shown[i].other ? 'Same name' : shown[i].other.replaceAll('/', '.')}</span>
            </button>
          )} />
        </>
      )}
    </Page>
  )
}

                    

const example = `// workspace is the opened JAR. Class names use slashes, such as a/b/Name.
for (String name : workspace.classes()) {
    log(name);
}
`
let opened = ''

function Scripts() {
  const { jar, busy, plugins } = useStore()
  const [list, setList] = useState<Script[] | null>(null)
  const [at, setAt] = useState(opened)
  const [name, setName] = useState('')
  const [error, setError] = useState('')
  const [known, setKnown] = useState<Record<string, [string, string, string][] | string>>({})
  const saving = useRef(0)
  const current = list?.find((s) => s.name === at)
  useEffect(() => {
    api.scripts().then((all) => {
      setList(all)
      if (!all.some((s) => s.name === opened)) setAt(all[0]?.name ?? '')
    }, (problem) => (setList([]), setError(tell(problem))))
  }, [])
  useEffect(() => {
    opened = at
    setName(at)
  }, [at])
  useEffect(() => {
    for (const path of plugins) if (!known[path]) void api.plugins(path).then((found) => setKnown((k) => ({ ...k, [path]: found })), (problem) => setKnown((k) => ({ ...k, [path]: tell(problem) })))
  }, [plugins])
  const add = async () => {
    const names = new Set(list?.map((s) => s.name))
    let title = 'New script'
    for (let i = 2; names.has(title); i++) title = `New script ${i}`
    await api.saveScript(title, example).then(() => (setList((l) => [...(l ?? []), { name: title, code: example }]), setAt(title)), (problem) => setError(tell(problem)))
  }
  const type = (code: string) => {
    if (!current || code === current.code) return
    setList((l) => l!.map((s) => (s.name === at ? { ...s, code } : s)))
    clearTimeout(saving.current)
    saving.current = window.setTimeout(() => void api.saveScript(at, code).catch(fail), 400)
  }
  const rename = async () => {
    const next = name.trim()
    if (!current || next === at) return setName(at)
    if (!next || list!.some((s) => s.name.toLowerCase() === next.toLowerCase() && s.name !== at)) return setError('Choose a name that isn’t used yet.'), setName(at)
    clearTimeout(saving.current)
    try {
      if (next.toLowerCase() !== at.toLowerCase()) await api.saveScript(next, current.code).then(() => api.deleteScript(at))
      else return setName(at)
      setList((l) => l!.map((s) => (s.name === at ? { ...s, name: next } : s)))
      setAt(next)
      setError('')
    } catch (problem) {
      setError(tell(problem))
      setName(at)
    }
  }
  const drop = async () => {
    if ((await ask({ title: `Delete ${at}?`, text: 'The script is deleted for good.', buttons: [{ label: 'Cancel', value: '' }, { label: 'Delete', value: 'yes', kind: 'danger' }] })) !== 'yes') return
    clearTimeout(saving.current)
    await api.deleteScript(at).then(() => {
      const rest = list!.filter((s) => s.name !== at)
      setList(rest)
      setAt(rest[0]?.name ?? '')
    }, (problem) => setError(tell(problem)))
  }
  const start = async () => {
    setError('')
    set({ panel: 'output' })
    await applyChange(() => api.runScript(at, current!.code), `Running ${at}`, {}, setError)
  }
  const install = async () => {
    const path = await pickFile({ multiple: false, filters: [{ name: 'Plugins', extensions: ['jar'] }] })
    if (!path || plugins.includes(path)) return
    const yes = await ask({ title: `Add ${baseName(path)}?`, text: 'A plugin is a program. It runs on this PC with the same rights as you, so only add ones you trust.', buttons: [{ label: 'Cancel', value: '' }, { label: 'Add plugin', value: 'yes', kind: 'main' }] })
    if (yes !== 'yes') return
    set((s) => ({ plugins: [...s.plugins, path] }))
    persist()
  }
  const running = busy.startsWith('Running ')
  return (
    <Page
      title="Scripts and plugins"
      text="Change the JAR with your own Java code. Scripts and plugins run on this PC with your rights, so only run ones you trust."
      foot={current && (
        <>
          <button className="btn danger" onClick={() => void drop()}><Trash2 {...small} />Delete</button>
          <span className="grow" />
          {running ? <button className="btn" onClick={() => void api.stopScript()}>Stop</button> : <button className="btn main" disabled={!jar || !!busy} title={jar ? undefined : 'Open a JAR first'} onClick={() => void start()}>Run</button>}
        </>
      )}
    >
      <div className="button-line">
        {list && list.length > 0 && <select aria-label="Script" value={at} onChange={(e) => setAt(e.target.value)}>{list.map((s) => <option key={s.name}>{s.name}</option>)}</select>}
        {current && <input aria-label="Name" value={name} spellCheck={false} onChange={(e) => setName(e.target.value)} onBlur={() => void rename()} onKeyDown={(e) => e.key === 'Enter' && e.currentTarget.blur()} />}
        <button className="btn" onClick={() => void add()}><Plus {...small} />New script</button>
      </div>
      {error && <pre className="trouble" role="alert">{error}</pre>}
      {current && <div className="script"><CodeBox key={at} value={current.code} language="java" label="Script" onChange={type} /></div>}
      {current && <p className="hint">Useful: workspace.classes(), type(name), update(node), source(name), bytecode(name), assemble(name, text), renameClass(old, new), clean(steps), read(path), write(path, bytes) and log(text).</p>}
      <section>
        <h3>Plugins</h3>
        {plugins.map((path) => (
          <div key={path}>
            {Array.isArray(known[path]) && (known[path] as [string, string, string][]).map(([number, title, about]) => (
              <div key={number} className="shortcut">
                <span className="name" title={about}>{title}<small> {about || baseName(path)}</small></span>
                <button className="btn slim" disabled={!jar || !!busy} onClick={() => (set({ panel: 'output' }), void applyChange(() => api.runPlugin(path, Number(number), title), `Running ${title}`, {}, setError))}>Run</button>
                <button className="square" aria-label={`Remove ${title}`} onClick={() => (set((s) => ({ plugins: s.plugins.filter((p) => p !== path) })), persist())}><Trash2 {...small} /></button>
              </div>
            ))}
            {typeof known[path] === 'string' && (
              <div className="shortcut">
                <span className="name" title={known[path] as string}>{baseName(path)}<small className="bad"> {known[path] as string}</small></span>
                <button className="square" aria-label={`Remove ${baseName(path)}`} onClick={() => (set((s) => ({ plugins: s.plugins.filter((p) => p !== path) })), persist())}><Trash2 {...small} /></button>
              </div>
            )}
          </div>
        ))}
        <div className="button-line"><button className="btn" onClick={() => void install()}><Plus {...small} />Add plugin</button></div>
      </section>
    </Page>
  )
}

                             

function Programs() {
  const busy = useStore((s) => s.busy)
  const [list, setList] = useState<[string, string][] | null>(null)
  const [error, setError] = useState('')
  const look = () => {
    setList(null)
    api.programs().then((all) => (setList(all), setError('')), (problem) => (setList([]), setError(tell(problem))))
  }
  useEffect(look, [])
  return (
    <Page title="Running programs" text="Look inside a Java program while it runs, change its methods and send them back. This loads a small helper into that program, so don’t use it on something you don’t trust: scan its JAR instead.">
      <div className="button-line"><button className="btn" onClick={look}><RefreshCw {...small} />Look again</button></div>
      {error && <p className="hint bad">{error}</p>}
      {!list ? <p className="empty">Looking for Java programs</p> : !list.length && !error ? <p className="empty">No Java program is running</p> : list.map(([id, name]) => (
        <div key={id} className="shortcut">
          <span className="name" title={name}>{name}</span>
          <small>Process {id}</small>
          <button className="btn slim" disabled={!!busy} onClick={() => void openProgram(id, name)}>Open</button>
        </div>
      ))}
    </Page>
  )
}

                       

const sections: Record<ToolSection, { label: string; page: () => ReactNode; jar: boolean }> = {
  Overview: { label: 'Overview', page: () => <Overview />, jar: true },
  'Clean up': { label: 'Clean up code', page: () => <Clean />, jar: true },
  Names: { label: 'Names', page: () => <Names />, jar: true },
  Compare: { label: 'Compare JARs', page: () => <Compare />, jar: true },
  Scripts: { label: 'Scripts and plugins', page: () => <Scripts />, jar: false },
  'Running programs': { label: 'Running programs', page: () => <Programs />, jar: false },
}

export function ToolsWindow() {
  const { tools, jar } = useStore()
  useEffect(() => {
    if (tools && !jar && sections[tools].jar) set({ tools: null })
  }, [tools, jar])
  if (!tools || (!jar && sections[tools].jar)) return null
  return (
    <Window title="Tools" className="tool-window" close={() => set({ tools: null })}>
      <nav aria-label="Tools">
        {(Object.keys(sections) as ToolSection[]).map((id) => <button key={id} aria-current={tools === id} disabled={!jar && sections[id].jar} onClick={() => set({ tools: id })}>{sections[id].label}</button>)}
      </nav>
      <div className="settings-body" key={`${tools}${jar?.path}`}>{sections[tools].page()}</div>
    </Window>
  )
}

