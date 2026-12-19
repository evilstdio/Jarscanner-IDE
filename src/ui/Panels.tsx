import { ChevronRight, CircleCheck, CircleX, Folder, KeyRound, ListTree, Quote, ScanSearch, Search, Settings, ShieldAlert, ShieldCheck, TriangleAlert, Wrench, X } from 'lucide-react'
import { useEffect, useRef, useState, type MouseEvent } from 'react'
import { change, openFile, openSettings, revert, saveCopy, scan, showPanel, showSide } from '../actions'
import type { Finding } from '../api'
import { run } from '../commands'
import { dropBytecode } from '../docs'
import { get, set, useStore, type Panel } from '../store'
import { findingPath, readable, kindOf, parentOf, shownName } from '../tree'
import { densityItems, item, themeItems } from './Header'
import { copy, FileIcon, icon, openMenu, small } from './bits'
import { Hits } from './Side'

                      

export function Rail() {
  const { side, results, jar, report, shortcuts, menu, scanning, tools } = useStore()
  const bad = (report?.findings ?? []).filter((f) => ['critical', 'high', 'medium'].includes(f.severity)).length
  const gear = (e: MouseEvent<HTMLElement>) => {
    if (menu?.owner === 'gear') return set({ menu: null })
    const box = e.currentTarget.getBoundingClientRect()
    set({
      menu: {
        x: box.right + 6, y: box.bottom, up: true, owner: 'gear',
        items: [item('commands'), null, item('settings'), item('shortcuts'), item('apiKey'), null, { label: 'Theme', items: themeItems() }, { label: 'Layout density', items: densityItems() }],
      },
    })
  }
  return (
    <nav className="rail" aria-label="Panels">
      <button aria-label="Files" title={`Files (${shortcuts.toggleSide})`} aria-pressed={side === 'files' && !!jar} disabled={!jar} onClick={() => showSide('files')}><Folder {...icon} size={18} /></button>
      <button aria-label="Search" title={`Search (${shortcuts.searchAll})`} aria-pressed={side === 'search' && !!jar} disabled={!jar} onClick={() => (side === 'search' ? showSide('search') : run('searchAll'))}><Search {...icon} size={18} /></button>
      <button aria-label="Strings" title={`Strings (${shortcuts.showStrings})`} aria-pressed={side === 'strings' && !!jar} disabled={!jar} onClick={() => showSide('strings')}><Quote {...icon} size={18} /></button>
      <button aria-label="Outline" title={`Outline (${shortcuts.outline})`} aria-pressed={side === 'outline' && !!jar} disabled={!jar} onClick={() => showSide('outline')}><ListTree {...icon} size={18} /></button>
      <button aria-label="Scan results" title={`Scan results (${shortcuts.toggleResults})`} aria-pressed={results && !!jar} disabled={!jar} onClick={() => run('toggleResults')}>
        {scanning ? <i className="spin" /> : <ScanSearch {...icon} size={18} />}
        {bad > 0 && !scanning && <b className={report?.verdict === 'malicious' ? 'bad' : 'warn'}>{bad > 99 ? '99+' : bad}</b>}
      </button>
      <span className="grow" />
      <button aria-label="Tools" title="Tools" aria-pressed={!!tools} onClick={() => set({ tools: tools ? null : jar ? 'Overview' : 'Scripts' })}><Wrench {...icon} size={18} /></button>
      <button aria-label="Settings" title="Settings" aria-haspopup="menu" className={menu?.owner === 'gear' ? 'on' : ''} data-menu="gear" onClick={gear}><Settings {...icon} size={18} /></button>
    </nav>
  )
}

                         

const changeNames: Record<string, string> = { added: 'Added', modified: 'Modified', deleted: 'Deleted', edited: 'Not built', new: 'New, not built' }

function Output() {
  const log = useStore((s) => s.log)
  const end = useRef<HTMLDivElement>(null)
  useEffect(() => {
    void end.current?.scrollIntoView({ block: 'end' })
  }, [log.length])
  return (
    <div className="scroll log" onContextMenu={(e) => openMenu(e, [{ label: 'Copy all', run: () => copy(log.map((l) => `${l.time}  ${l.text}`).join('\n')) }, { label: 'Clear', run: () => set({ log: [] }) }])}>
      {log.map((line, i) => <p key={i} className={line.kind}><time>{line.time}</time><span>{line.text}</span></p>)}
      <div ref={end} />
    </div>
  )
}

                                                                                        
function Stack() {
  const frame = useStore((s) => s.frame)
  if (!frame) return <p className="empty">Put the cursor on an instruction in the bytecode view</p>
  if (frame.never) return <p className="empty">This instruction never runs, or the code before it has a mistake</p>
  return (
    <div className="frame">
      <section>
        <h4>Stack before line {frame.line}</h4>
        {!frame.stack.length && <p className="note">Empty</p>}
        {frame.stack.map((value, i) => <div key={i} className="row"><small>{i ? i : 'Top'}</small><span className="name mono" title={value}>{value}</span></div>)}
      </section>
      <section>
        <h4>Variables</h4>
        {!frame.vars.length && <p className="note">None</p>}
        {frame.vars.map(([slot, name, value]) => <div key={slot} className="row"><small>{slot}</small><span className="name mono">{name || 'unnamed'}</span><span className="name mono" title={value}>{value}</span></div>)}
      </section>
    </div>
  )
}

export function Bottom() {
  const { panel, issues, usages, jar, layout, bytecode } = useStore()
  if (!panel || !jar) return null
  const tabs: [Panel, string, number][] = [['problems', 'Problems', issues.length], ['output', 'Output', 0], ['usages', 'Usages', usages?.hits.length ?? 0], ['changes', 'Changes', jar.changes.length + bytecode.length], ['stack', 'Stack', 0]]
  return (
    <section className="bottom" style={{ height: layout.panel }} aria-label="Bottom panel">
      <div className="bottom-head">
        <div className="bottom-tabs" role="tablist">
        {tabs.map(([id, label, count]) => (
          <button key={id} role="tab" aria-selected={panel === id} onClick={() => set({ panel: id })}>
            <span>{label}</span>
            {count > 0 && <b className="count">{count.toLocaleString('en')}</b>}
          </button>
        ))}
        </div>
        {panel === 'changes' && jar.changes.length > 0 && <button className="btn slim" onClick={() => void saveCopy()}>Save patched copy</button>}
        <button className="square" aria-label="Close panel" onClick={() => set({ panel: null })}><X {...icon} /></button>
      </div>
      {panel === 'output' && <Output />}
      {panel === 'problems' && (
        <div className="scroll">
          {!issues.length && <p className="empty">No problems found by the last build</p>}
          {issues.map((issue, i) => (
            <button key={i} className="row problem" onClick={() => openFile(issue.path, { line: issue.line, column: issue.from, bytecode: issue.bytecode, keep: true })}>
              {issue.severity === 'error' ? <CircleX {...small} className="bad" /> : <TriangleAlert {...small} className="warn" />}
              <span className="name">{issue.message}</span>
              <small>{shownName(issue.path)}, {issue.bytecode ? 'bytecode ' : ''}line {issue.line}</small>
            </button>
          ))}
        </div>
      )}
      {panel === 'usages' && (!usages ? <p className="empty">Right-click a name in the code and choose Find usages</p>
        : usages.loading ? <p className="empty">Looking for {usages.name}</p>
        : !usages.hits.length ? <p className="empty">{usages.name} isn’t used anywhere else in this JAR</p>
        : <Hits hits={usages.hits} find={usages.name} />)}
      {panel === 'stack' && <Stack />}
      {panel === 'changes' && (
        <div className="scroll">
          {bytecode.map((path) => (
            <div key={`b${path}`} className="row change">
              <button className="main-part" onClick={() => openFile(path, { bytecode: true, line: 1, keep: true })}>
                <FileIcon kind="class" />
                <span className="name">{shownName(path)} <small>{parentOf(path)}</small></span>
                <small className="kind is-edited">Bytecode, not built</small>
              </button>
              <button className="btn slim" onClick={() => dropBytecode(path)}>Restore</button>
            </div>
          ))}
          {!jar.changes.length && !bytecode.length && <p className="empty">No changes yet. The original JAR is never modified.</p>}
          {jar.changes.map(({ path, kind }) => (
            <div key={path} className="row change">
              <button className="main-part" disabled={kind === 'deleted'} onClick={() => openFile(path, { diff: kind === 'modified' || kind === 'edited', keep: true })}>
                <FileIcon kind={kindOf(path)} />
                <span className="name">{shownName(path)} <small>{parentOf(path)}</small></span>
                <small className={`kind is-${kind}`}>{changeNames[kind]}</small>
              </button>
              <button className="btn slim" onClick={() => void revert(path)}>{kind === 'added' || kind === 'new' ? 'Remove' : 'Restore'}</button>
            </div>
          ))}
        </div>
      )}
    </section>
  )
}

                         

const order = ['critical', 'high', 'medium', 'low', 'info']
const tone = (severity: string) => (['critical', 'high', 'dangerous'].includes(severity) ? 'bad' : ['medium', 'suspicious'].includes(severity) ? 'warn' : '')
const verdicts: Record<string, [string, string, typeof ShieldCheck]> = {
  clean: ['Clean', 'No known threats were found.', ShieldCheck],
  suspicious: ['Suspicious', 'Some behaviour needs a closer look.', ShieldAlert],
  malicious: ['Malicious', 'Don’t run this file.', ShieldAlert],
}

function FindingRow({ finding }: { finding: Finding }) {
  const [open, setOpen] = useState(false)
  const jar = useStore((s) => s.jar)!
  const path = findingPath(jar, finding.file)
  const evidence = finding.evidence?.trim()
  const show = () => path && openFile(path, { text: evidence ? (/"([^"]{4,})"/.exec(evidence)?.[1] ?? evidence.split('\n')[0]) : undefined })
  return (
    <li className={`finding ${tone(finding.severity)}`}>
      <button className="finding-head" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className={`twist ${open ? 'open' : ''}`}><ChevronRight {...small} /></span>
        <i className="dot" />
        <span>{finding.title}</span>
      </button>
      {open && (
        <div className="finding-body">
          {finding.description && <p>{finding.description}</p>}
          {evidence && <code>{evidence.slice(0, 600)}</code>}
          {path && <button className="link" onClick={show}>Open {shownName(path)}</button>}
        </div>
      )}
    </li>
  )
}

export function Results() {
  const { report, scanning, results, jar, layout, account, hasKey } = useStore()
  const [all, setAll] = useState(false)
  if (!results || !jar) return null
  const findings = [...(report?.findings ?? [])].sort((a, b) => order.indexOf(a.severity) - order.indexOf(b.severity))
  const main = findings.filter((f) => tone(f.severity))
  const rest = findings.length - main.length
  const texts = (report?.strings ?? []).filter((s) => tone(s.severity)).sort((a, b) => tone(a.severity).localeCompare(tone(b.severity)))
  const network = (report?.network_indicators ?? []).filter((n) => n.classification !== 'safe')
  const [title, text, Shield] = verdicts[report?.verdict ?? ''] ?? [report?.verdict ?? '', '', ShieldAlert]
  const usage = report?.usage ?? account?.usage
  const jump = (value: string, files?: string[]) => {
    const path = files?.map((f) => findingPath(jar, f)).find(Boolean)
    if (path) openFile(path, { text: value })
  }
  return (
    <aside className="results" style={{ width: layout.results }} aria-label="Scan results">
      <div className="side-head">
        <h2>Scan results</h2>
        <button className="square" aria-label="Close results" onClick={() => set({ results: false })}><X {...icon} /></button>
      </div>
      {scanning && <div className="center"><i className="spin large" /><p>Scanning {jar.name}</p></div>}
      {!scanning && !report && (
        <div className="center">
          <ScanSearch {...icon} size={28} />
          <h3>Not scanned yet</h3>
          <p>{hasKey ? 'Scanning uploads the original file to Jarscanner.' : 'Scanning needs a Jarscanner API key. Everything else works without one.'}</p>
          {hasKey ? <button className="btn main" onClick={() => void scan()}>Scan</button> : <button className="btn main" onClick={() => openSettings('Scanning')}>Add API key</button>}
        </div>
      )}
      {!scanning && report && (
        <div className="scroll">
          <div className={`verdict ${report.verdict}`}>
            <Shield {...icon} size={22} />
            <div>
              <h3>{title}</h3>
              <p>{report.malware_families?.length ? report.malware_families.join(', ') : text}</p>
            </div>
          </div>
          {jar.changes.length > 0 && <p className="note">This is about the original file, not your edits.</p>}
          {findings.length > 0 && (
            <section>
              <h4><span>Findings</span><b className="count">{main.length}</b></h4>
              <ul>{(all ? findings : main).map((f, i) => <FindingRow key={`${f.code}${i}`} finding={f} />)}</ul>
              {rest > 0 && <button className="link pad" onClick={() => setAll(!all)}>{all ? 'Hide minor findings' : `Show ${rest} minor finding${rest === 1 ? '' : 's'}`}</button>}
            </section>
          )}
          {network.length > 0 && (
            <section>
              <h4><span>Network</span><b className="count">{network.length}</b></h4>
              <ul>
                {network.slice(0, 200).map((n, i) => (
                  <li key={i}><button className="entry mono" title={n.value} onClick={() => jump(n.value, n.file ? [n.file] : [])} onContextMenu={(e) => openMenu(e, [{ label: 'Copy', run: () => copy(n.value) }])}><i className={`dot ${tone(n.classification ?? '')}`} /><span className="name">{n.value}</span></button></li>
                ))}
              </ul>
            </section>
          )}
          {texts.length > 0 && (
            <section>
              <h4><span>Strings</span><b className="count">{texts.length}</b></h4>
              <ul>
                {texts.slice(0, 300).map((s, i) => (
                  <li key={i}><button className="entry mono" title={readable(s.value.slice(0, 600))} onClick={() => jump(s.value, s.files)} onContextMenu={(e) => openMenu(e, [{ label: 'Copy', run: () => copy(s.value) }])}><i className={`dot ${tone(s.severity)}`} /><span className="name">{readable(s.value).slice(0, 200)}</span>{s.decrypted && <small>decrypted</small>}</button></li>
                ))}
              </ul>
            </section>
          )}
        </div>
      )}
      {usage?.scans_limit ? <p className="foot-note">{usage.scans_used?.toLocaleString('en')} of {usage.scans_limit.toLocaleString('en')} scans used</p> : null}
    </aside>
  )
}

                       

export function StatusBar() {
  const { jar, report, scanning, issues, cursor, settings, hasKey, active, docs, accountError, bytecode } = useStore()
  const changes = (jar?.changes.length ?? 0) + bytecode.length
  if (!settings.statusBar) return null
  const errors = issues.filter((i) => i.severity === 'error').length
  const verdict = report && (verdicts[report.verdict]?.[0] ?? report.verdict)
  const code = docs[active]?.code
  const engines = (e: MouseEvent<HTMLElement>) => {
    const box = e.currentTarget.getBoundingClientRect()
    set({ menu: { x: box.left, y: box.top - 5, up: true, owner: 'engine', items: ['Vineflower', 'CFR', 'Procyon'].map((name) => ({ label: name, checked: settings.engine === name, run: () => change('engine', name) })) } })
  }
  return (
    <footer>
      {jar && (
        <>
          <button onClick={() => set((s) => ({ results: !s.results }))} className={tone(report?.verdict === 'malicious' ? 'high' : report?.verdict === 'suspicious' ? 'medium' : '')}>
            {report?.verdict === 'clean' ? <ShieldCheck {...small} /> : report ? <ShieldAlert {...small} /> : <ScanSearch {...small} />}
            <span>{scanning ? 'Scanning' : (verdict ?? 'Not scanned')}</span>
          </button>
          <button onClick={() => showPanel('problems')} className={errors ? 'bad' : ''}>
            {errors ? <CircleX {...small} /> : <CircleCheck {...small} />}
            <span>{errors ? `${errors} error${errors === 1 ? '' : 's'}` : 'No errors'}</span>
          </button>
          <button onClick={() => showPanel('changes')}><span>{changes ? `${changes} change${changes === 1 ? '' : 's'}` : 'No changes'}</span></button>
        </>
      )}
      {jar?.live && <span>Running program</span>}
      <span className="grow" />
      {active && <button onClick={() => run('goLine')}><span>Line {cursor.line}, column {cursor.column}{cursor.selected ? ` (${cursor.selected.toLocaleString('en')} selected)` : ''}</span></button>}
      {jar && <button data-menu="engine" onClick={(e) => (get().menu?.owner === 'engine' ? set({ menu: null }) : engines(e))}><span>{code?.engine || settings.engine}</span></button>}
      <button onClick={() => openSettings('Scanning')} className={accountError ? 'warn' : ''}><KeyRound {...small} /><span>{!hasKey ? 'No API key' : accountError ? 'API key problem' : 'API key added'}</span></button>
    </footer>
  )
}
