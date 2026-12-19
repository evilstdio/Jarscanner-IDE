import { ArrowLeftRight, ChevronRight, FileWarning, X } from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { baseName, changeView, closeTabs, findUsages, goDefinition, isLink, openFile, openJar, openSettings, reveal, revert, symbolsHere } from '../actions'
import { api, type Issue, type Report } from '../api'
import { drawJumps, methodAt, showFrame } from '../bytecode'
import { run, word } from '../commands'
import { dropBytecode, load, loadBytecode, modelOf } from '../docs'
import { declaration } from '../java'
import { monaco } from '../monaco'
import { spaced, type Command } from '../settings'
import { activeTab, get, set, useStore, type Doc, type Tab, type Target, type View } from '../store'
import { findInBytecode, findInJava, lineOfInsn, localAt } from '../symbols'
import { findingPath, fixedPart, isClass, kindOf, shownName } from '../tree'
import { copy, Edge, FileIcon, icon, openMenu, small } from './bits'
import { editorOptions, fixedOptions } from './editorOptions'
import { setCurrentEditor } from './editorRef'

                                                

function locate(model: monaco.editor.ITextModel, target: Target, lines: string): monaco.IRange | null {
  const { symbol, insn } = target
  if (symbol) return target.bytecode ? findInBytecode(model, symbol) : findInJava(model, lines, symbol, insn ?? 0)
  if (insn !== undefined) {
    const at = lines ? Math.min(lineOfInsn(lines, insn), model.getLineCount()) : 0
    return at ? new monaco.Range(at, model.getLineFirstNonWhitespaceColumn(at) || 1, at, model.getLineMaxColumn(at)) : null
  }
  const { line, column = 1 } = target
  let { text } = target
  if (text?.startsWith('\0')) {
    const at = declaration(model.getValue(), text.slice(1))
    return at && new monaco.Range(at.line, at.column, at.line, at.column + text.length - 1)
  }
  const find = (part: string, inside?: monaco.IRange) => (part ? model.findMatches(part, (inside ?? false) as monaco.IRange, false, false, null, false, 1)[0]?.range : undefined)
  if (line) {
    const row = Math.min(line, model.getLineCount())
    const whole = new monaco.Range(row, 1, row, model.getLineMaxColumn(row))
    return find(text ?? '', whole) ?? new monaco.Range(row, column, row, column)
  }
  if (!text) return null
  text = fixedPart(text)
                                                                                    
  const escaped = JSON.stringify(text).slice(1, -1)
  const first = escaped.split('\\n')[0]
  return find(text) ?? find(escaped) ?? find(first) ?? find(first.slice(0, 40)) ?? null
}

const pieces = (evidence: string) =>
  [evidence, ...[...evidence.matchAll(/"([^"]{4,})"/g)].map((m) => m[1]), ...evidence.split(/[\n,;|]| -> | in /)].map((p) => p.trim()).filter((p) => p.length >= 4 && p.length < 400)

const plainText = (text: string) => ({ value: text.replace(/[\\`*_{}[\]()#+\-.!<>|~:/]/g, '\\$&') })

function findingMarks(path: string, report: Report, model: monaco.editor.ITextModel): monaco.editor.IModelDeltaDecoration[] {
  const jar = get().jar
  if (!jar) return []
  const marks = new Map<number, { bad: boolean; notes: Set<string> }>()
  const mark = (parts: string[], bad: boolean, note: string) => {
    for (const part of parts.slice(0, 12)) {
      const ranges = model.findMatches(part, false, false, true, null, false, 20)
      for (const { range } of ranges) {
        const old = marks.get(range.startLineNumber) ?? { bad: false, notes: new Set<string>() }
        old.notes.add(note)
        marks.set(range.startLineNumber, { bad: old.bad || bad, notes: old.notes })
      }
      if (ranges.length) return
    }
  }
  for (const finding of report.findings ?? []) {
    if (!finding.evidence || !['critical', 'high', 'medium'].includes(finding.severity) || findingPath(jar, finding.file) !== path) continue
    mark(pieces(finding.evidence), finding.severity !== 'medium', finding.title)
  }
  for (const text of report.strings ?? []) {
    if (!['dangerous', 'suspicious'].includes(text.severity) || text.value.length < 4 || !text.files?.some((f) => findingPath(jar, f) === path)) continue
    const value = fixedPart(text.value)
    if (value.length < 4) continue
    mark([value, JSON.stringify(value).slice(1, -1)], text.severity === 'dangerous', text.severity === 'dangerous' ? 'Dangerous text' : 'Suspicious text')
  }
  return [...marks].map(([line, { bad, notes }]) => ({
    range: new monaco.Range(line, 1, line, 1),
    options: {
      isWholeLine: true,
      className: bad ? 'line-bad' : 'line-warn',
      linesDecorationsClassName: bad ? 'bar-bad' : 'bar-warn',
      hoverMessage: [...notes].slice(0, 6).map(plainText),
      overviewRuler: { color: bad ? '#ff6b74' : '#e9b44c', position: monaco.editor.OverviewRulerLane.Full },
    },
  }))
}

                                  

type Links = { bytes: Map<number, number[]>; java: Map<number, number[]> }

                                                                                                      
function link(java: string, bytes: string): Links {
  const pairs = (text: string) => text.split(' ').filter(Boolean).map((p) => p.split(':').map(Number))
  const line = new Map(pairs(bytes).map(([l, i]) => [i, l]))
  const links: Links = { bytes: new Map(), java: new Map() }
  const add = (map: Map<number, number[]>, from: number, to: number) => {
    const list = map.get(from)
    if (list) list.push(to)
    else map.set(from, [to])
  }
  for (const [javaLine, instruction] of pairs(java)) {
    const byteLine = line.get(instruction)
    if (byteLine === undefined) continue
    add(links.bytes, javaLine, byteLine)
    add(links.java, byteLine, javaLine)
  }
  return links
}

const viewStates = new Map<string, monaco.editor.ICodeEditorViewState | null>()
let seen = 0

function attach(editor: monaco.editor.IStandaloneCodeEditor, java: boolean) {
  const hint = editor.createDecorationsCollection()
  editor.onDidFocusEditorText(() => setCurrentEditor(editor))
  editor.onDidChangeCursorSelection(({ selection }) => {
    const selected = editor.getModel()?.getValueLengthInRange(selection) ?? 0
    set({ cursor: { line: selection.positionLineNumber, column: selection.positionColumn, selected } })
  })
  editor.onContextMenu((e) => {
    const at = e.target.position
    if (at && !editor.getSelection()?.containsPosition(at)) editor.setPosition(at)
    editor.focus()
    const tab = activeTab()
    const name = word()
    const picked = editor.getModel()?.getValueInRange(editor.getSelection()!) ?? ''
    const writable = !editor.getOption(monaco.editor.EditorOption.readOnly)
    const { shortcuts } = get()
    const code = !!tab && isClass(tab.path)
    const browser = e.event.browserEvent
    openMenu(browser, [
      { label: 'Go to definition', keys: shortcuts.goDefinition, disabled: !code || !name || !at, run: () => void goDefinition(at!) },
      { label: name ? `Find usages of ${name.length > 24 ? `${name.slice(0, 24)}…` : name}` : 'Find usages', keys: shortcuts.usages, disabled: !code || !name, run: () => void findUsages(name) },
      { label: 'Rename', keys: shortcuts.rename, disabled: !code || !name, run: () => run('rename') },
      { label: java ? 'Edit as bytecode' : 'Show Java', keys: shortcuts.editBytecode, disabled: !code, run: () => run('editBytecode') },
      ...(java ? [] : [{ label: 'Write Java here', keys: shortcuts.insertJava, disabled: !writable, run: () => run('insertJava') }]),
      { label: 'Search in all files', keys: shortcuts.searchAll, run: () => run('searchAll') },
      null,
      { label: 'Cut', keys: 'Ctrl+X', disabled: !writable || !picked, run: () => (copy(picked), editor.executeEdits('cut', [{ range: editor.getSelection()!, text: '' }])) },
      { label: 'Copy', keys: 'Ctrl+C', disabled: !picked, run: () => copy(picked) },
      { label: 'Paste', keys: 'Ctrl+V', disabled: !writable, run: () => void navigator.clipboard.readText().then((text) => (editor.focus(), editor.trigger('menu', 'type', { text }))) },
      null,
      { label: 'Find in this file', keys: shortcuts.find, run: () => run('find') },
      { label: 'Show in file tree', keys: shortcuts.reveal, run: () => tab && reveal(tab.path) },
    ])
  })
  let over = ''
  editor.onMouseMove(async (e) => {
    const at = e.event.ctrlKey ? e.target.position : null
    const model = editor.getModel()
    const name = at && model?.getWordAtPosition(at)
    const here = name ? `${at.lineNumber}:${name.startColumn}` : ''
    if (here === over) return
    over = here
    hint.clear()
    if (!at || !name || !model) return
    setCurrentEditor(editor)
    const known = (java && localAt(model, at)) || (await symbolsHere(at)).length
    if (known && over === here && !model.isDisposed()) hint.set([{ range: new monaco.Range(at.lineNumber, name.startColumn, at.lineNumber, name.endColumn), options: { inlineClassName: 'go-here' } }])
  })
  const stop = () => {
    over = ''
    hint.clear()
  }
  editor.onMouseLeave(stop)
  editor.onKeyUp((e) => e.keyCode === monaco.KeyCode.Ctrl && stop())
  editor.onMouseUp((e) => {
    if (!e.event.ctrlKey || !e.event.leftButton || !e.target.position || !editor.getSelection()?.isEmpty()) return
    stop()
    void goDefinition(e.target.position)
  })
}

function Code({ tab, doc }: { tab: Tab; doc: Doc }) {
  const { settings, target, report, issues, dragging, panel, javaBox } = useStore()
  const left = useRef<HTMLDivElement>(null)
  const right = useRef<HTMLDivElement>(null)
  const java = useRef<monaco.editor.IStandaloneCodeEditor>(null)
  const bytes = useRef<monaco.editor.IStandaloneCodeEditor>(null)
  const marks = useRef<monaco.editor.IEditorDecorationsCollection>(null)
  const [byteLines, setByteLines] = useState<string | null>(null)
  const [byteError, setByteError] = useState('')
  const { path } = tab
  const view: View = isClass(path) ? tab.view : 'java'
  const showBytes = view === 'split' || view === 'bytecode'
  const draft = useStore((s) => s.bytecode.includes(path))
  const ready = doc.status === 'ready'
  const edited = useStore((s) => s.jar?.entries.find((e) => e.path === path)?.state === 'edited')

  useEffect(() => {
    java.current = monaco.editor.create(left.current!, { ...fixedOptions, ...editorOptions(get().settings), model: null, ariaLabel: 'Code' })
    bytes.current = monaco.editor.create(right.current!, { ...fixedOptions, ...editorOptions(get().settings), model: null, folding: false, stickyScroll: { enabled: false }, ariaLabel: 'Bytecode' })
    marks.current = java.current.createDecorationsCollection()
    attach(java.current, true)
    attach(bytes.current, false)
    setCurrentEditor(java.current)
    return () => {
      java.current?.dispose()
      bytes.current?.dispose()
      setCurrentEditor(null)
    }
  }, [])

  useEffect(() => {
    java.current?.updateOptions(editorOptions(settings))
    bytes.current?.updateOptions({ ...editorOptions(settings), lineDecorationsWidth: settings.jumpLines ? 46 : 14 })
  }, [settings])
  useEffect(() => (settings.jumpLines ? drawJumps(bytes.current!) : undefined), [settings.jumpLines])

                                                                                   
  useEffect(() => bytes.current?.updateOptions({ readOnly: edited, readOnlyMessage: { value: 'Build your Java edits first, then edit the bytecode\\.' } }), [edited])
  useEffect(() => {
    const locked = doc.content?.kind === 'text' && doc.content.readonly
    java.current?.updateOptions({ readOnly: locked || draft, readOnlyMessage: { value: locked ? 'This file can only be read\\.' : 'Build your bytecode edits first, then edit the Java code\\.' } })
  }, [draft, doc.content, path])

                                                                   
  useEffect(() => {
    const editor = bytes.current!
    if (panel !== 'stack' || !showBytes) return
    const follow = () => {
      const model = editor.getModel()
      const at = editor.getPosition()
      if (model && at) showFrame(path, model, at.lineNumber)
    }
    follow()
    const off = [editor.onDidChangeCursorPosition(follow), editor.onDidChangeModel(follow), editor.onDidChangeModelContent(follow)]
    return () => off.forEach((o) => o.dispose())
  }, [panel, showBytes, path])

                                                   
  useEffect(() => {
    const editor = java.current!
    const model = ready ? modelOf(path) : undefined
    editor.setModel(model ?? null)
    if (!model) return
    const state = viewStates.get(path)
    if (state) editor.restoreViewState(state)
    setCurrentEditor(editor)
    if (!get().naming && !document.activeElement?.closest('input, .tree, .settings')) editor.focus()
    return () => void viewStates.set(path, editor.saveViewState())
  }, [path, ready])

  useEffect(() => {
    if (!ready || !target || target.path !== path || target.nonce === seen) return
    if (target.bytecode && byteLines === null) return
    seen = target.nonce
    const editor = target.bytecode ? bytes.current! : java.current!
    const model = editor.getModel()
    const lines = target.bytecode ? byteLines! : doc.code && !doc.code.edited ? doc.code.lines : ''
    const range = model && locate(model, target, lines)
    if (!range) {
                                                                                                           
      if (target.insn && !target.symbol && !target.bytecode && isClass(path)) openFile(path, { insn: target.insn, bytecode: true, history: false })
      return
    }
    editor.setSelection(range)
    editor.revealRangeInCenter(range, monaco.editor.ScrollType.Immediate)
    if (!document.activeElement?.closest('.side input')) editor.focus()
  }, [target, ready, path, byteLines])

  useEffect(() => {
    const model = ready ? modelOf(path) : undefined
    if (!model) return
    const place = () => marks.current?.set(report && settings.markFindings ? findingMarks(path, report, model) : [])
    place()
    const changed = model.onDidChangeContent(() => {
                                                                                   
      monaco.editor.setModelMarkers(model, 'build', [])
    })
    return () => changed.dispose()
  }, [path, ready, report, settings.markFindings, doc.code?.text])

  useEffect(() => {
    const model = ready ? modelOf(path) : undefined
    if (!model) return
    monaco.editor.setModelMarkers(model, 'build', issues.filter((i) => i.path === path && !i.bytecode).map((i) => ({
      severity: i.severity === 'error' ? monaco.MarkerSeverity.Error : monaco.MarkerSeverity.Warning,
      message: i.message,
      startLineNumber: i.line,
      startColumn: i.from,
      endLineNumber: i.line,
      endColumn: i.to,
    })))
  }, [issues, path, ready])

  useEffect(() => {
    setByteLines(null)
    if (!showBytes || !ready) return
    let live = true
    loadBytecode(path).then(
      (entry) => {
        if (!live) return
        if (bytes.current!.getModel() !== entry.model) bytes.current!.setModel(entry.model)
        setByteLines(entry.lines)
        setByteError('')
      },
      (error) => {
        if (!live) return
        bytes.current!.setModel(null)
        setByteError(String(error))
      },
    )
    return () => {
      live = false
    }
  }, [showBytes, path, ready, doc.code])

                                                     
  useEffect(() => {
    const links = view === 'split' && byteLines && !draft && doc.code?.lines && !doc.code.edited ? link(doc.code.lines, byteLines) : null
    if (!links) return
    const a = java.current!
    const b = bytes.current!
    const onLeft = a.createDecorationsCollection()
    const onRight = b.createDecorationsCollection()
    const paint = (editor: typeof a, on: typeof onLeft, lines: number[], scroll: boolean) => {
      on.set([...new Set(lines)].map((line) => ({ range: new monaco.Range(line, 1, line, 1), options: { isWholeLine: true, className: 'line-link' } })))
      if (scroll && lines.length) editor.revealLineInCenterIfOutsideViewport(Math.min(...lines), monaco.editor.ScrollType.Smooth)
    }
    const follow = (from: typeof a) => {
      const line = from.getPosition()?.lineNumber ?? 0
      if (from === a) {
        onLeft.clear()
        paint(b, onRight, links.bytes.get(line) ?? [], true)
      } else {
        onRight.clear()
        paint(a, onLeft, links.java.get(line) ?? [], true)
      }
    }
    const one = a.onDidChangeCursorPosition(() => a.hasTextFocus() && follow(a))
    const two = b.onDidChangeCursorPosition(() => b.hasTextFocus() && follow(b))
    follow(a)
    return () => {
      one.dispose()
      two.dispose()
      onLeft.clear()
      onRight.clear()
    }
  }, [view, byteLines, doc.code, draft])

  const split = useStore((s) => s.layout.split)
  return (
    <div className={`code ${dragging ? 'dragging' : ''}`}>
      <div className="pane" ref={left} hidden={view === 'bytecode' || view === 'structure'} />
      {view === 'split' && <Edge name="split" axis="x" flip least={220} most={() => Math.max(240, left.current!.parentElement!.clientWidth - 260)} close={() => changeView('java')} />}
      <div className="pane bytes" hidden={!showBytes} style={view === 'split' ? { flex: `0 0 ${split}px` } : undefined}>
        {edited && !byteError && <p className="strip">Bytecode from before your edits. Build to update it.</p>}
        {draft && <p className="strip with-buttons"><span>Edited, not built yet</span><button className="btn slim" onClick={() => dropBytecode(path)}>Discard</button><button className="btn slim" onClick={() => run('build')}>Build</button></p>}
        {byteError && <p className="strip">{byteError}</p>}
        <div className="pane" ref={right} />
        {javaBox && showBytes && !edited && <JavaBox path={path} editor={() => bytes.current} />}
      </div>
      {view === 'structure' && <Structure path={path} />}
    </div>
  )
}

                                                                   
function JavaBox({ path, editor }: { path: string; editor: () => monaco.editor.IStandaloneCodeEditor | null }) {
  const [code, setCode] = useState('')
  const [problems, setProblems] = useState<Pick<Issue, 'line' | 'message'>[]>([])
  const [busy, setBusy] = useState(false)
  const close = () => {
    set({ javaBox: false })
    editor()?.focus()
  }
  const insert = async () => {
    const bytes = editor()
    const model = bytes?.getModel()
    const line = bytes?.getPosition()?.lineNumber ?? 0
    const method = model && methodAt(model, line)
    if (!bytes || !model || !method) return setProblems([{ line: 0, message: 'Put the cursor inside a method first.' }])
    setBusy(true)
    const file = path.replace(/[^/]*$/, '') + method.owner.slice(method.owner.lastIndexOf('/') + 1) + '.class'
    try {
      const [found, text] = await api.tool('java2asm', file, method.name + method.desc, code)
      const list = found.split('\n').filter(Boolean).map((l) => l.split('\t')).filter((p) => p[0] === 'error').map((p) => ({ line: Number(p[1]), message: p[4] }))
      setProblems(list)
      if (!list.length && !model.isDisposed()) {
                                                                                            
        const after = /^\s*VARS\b/.test(model.getLineContent(method.from + 1)) ? Math.max(line, method.from + 1) : line
        bytes.pushUndoStop()
        bytes.executeEdits('java', [{ range: new monaco.Range(after + 1, 1, after + 1, 1), text: text.endsWith('\n') ? text : `${text}\n` }])
        bytes.pushUndoStop()
        bytes.setPosition({ lineNumber: after + text.trimEnd().split('\n').length, column: 1 })
        bytes.revealLineInCenterIfOutsideViewport(after + 1)
        setCode('')
      }
    } catch (error) {
      setProblems([{ line: 0, message: String(error) }])
    }
    setBusy(false)
  }
  return (
    <div className="java-box">
      <textarea
        autoFocus
        rows={4}
        value={code}
        spellCheck={false}
        aria-label="Java code"
        placeholder={'Java to put below the cursor, such as System.out.println("here");'}
        onChange={(e) => setCode(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Escape') close()
          if (e.key === 'Enter' && e.ctrlKey) {
            e.preventDefault()
            e.stopPropagation()
            void insert()
          }
        }}
      />
      {problems.map((p, i) => <p key={i} className="bad" role="alert">{p.line ? `Line ${p.line}: ` : ''}{p.message}</p>)}
      <div className="button-line">
        <span className="grow" />
        <button className="btn slim" onClick={close}>Close</button>
        <button className="btn slim main" disabled={!code.trim() || busy} onClick={() => void insert()}>Insert</button>
      </div>
    </div>
  )
}

                                                    
function Structure({ path }: { path: string }) {
  const jar = useStore((s) => s.jar)
  const settings = useStore((s) => s.settings)
  const box = useRef<HTMLDivElement>(null)
  const editor = useRef<monaco.editor.IStandaloneCodeEditor>(null)
  const family = useMemo(() => [path, ...(jar?.entries.map((e) => e.path).filter((p) => isClass(p) && p.startsWith(`${path.slice(0, -6)}$`)) ?? [])], [jar, path])
  const [file, setFile] = useState(path)
  const [error, setError] = useState('')
  const shown = family.includes(file) ? file : path
  useEffect(() => {
    const made = monaco.editor.create(box.current!, { ...fixedOptions, ...editorOptions(get().settings), model: null, readOnly: true, stickyScroll: { enabled: false }, ariaLabel: 'Class file' })
    editor.current = made
    return () => {
      made.getModel()?.dispose()
      made.dispose()
    }
  }, [])
  useEffect(() => editor.current?.updateOptions(editorOptions(settings)), [settings])
  useEffect(() => {
    let live = true
    api.tool('structure', shown).then(([text]) => {
      if (!live) return
      editor.current!.getModel()?.dispose()
      editor.current!.setModel(monaco.editor.createModel(text, 'structure'))
      setError('')
    }, (problem) => live && setError(String(problem)))
    return () => {
      live = false
    }
  }, [shown, jar])
  return (
    <div className="pane bytes">
      {family.length > 1 && <div className="strip with-buttons"><select aria-label="Class" value={shown} onChange={(e) => setFile(e.target.value)}>{family.map((f) => <option key={f} value={f}>{f.slice(f.lastIndexOf('/') + 1, -6)}</option>)}</select></div>}
      {error && <p className="strip">{error}</p>}
      <div className="pane" ref={box} />
    </div>
  )
}

function Diff({ tab }: { tab: Tab }) {
  const box = useRef<HTMLDivElement>(null)
  const [error, setError] = useState('')
  const settings = useStore((s) => s.settings)
  const editor = useRef<monaco.editor.IStandaloneDiffEditor>(null)
  useEffect(() => {
    const diff = monaco.editor.createDiffEditor(box.current!, { ...fixedOptions, ...editorOptions(get().settings), readOnly: true, originalEditable: false, renderSideBySide: true, renderOverviewRuler: false, renderIndicators: false, stickyScroll: { enabled: false } })
    editor.current = diff
    let before: monaco.editor.ITextModel | undefined
    let live = true
    void (async () => {
      try {
        const { engine, timeLimit } = get().settings
        const [text] = await Promise.all([api.original(tab.path, engine, timeLimit), load(tab.path)])
        const after = modelOf(tab.path)
        if (!live || !after) return
        before = monaco.editor.createModel(text, after.getLanguageId())
        before.updateOptions({ bracketColorizationOptions: { enabled: false, independentColorPoolPerBracketType: false } })
        diff.setModel({ original: before, modified: after })
      } catch (problem) {
        if (live) setError(String(problem))
      }
    })()
    return () => {
      live = false
      diff.dispose()
      before?.dispose()
    }
  }, [tab.path])
  useEffect(() => editor.current?.updateOptions(editorOptions(settings)), [settings])
  return (
    <div className="code">
      {error && <p className="strip">{error}</p>}
      <div className="pane" ref={box} />
    </div>
  )
}

                          

function Tabs() {
  const { tabs, active, jar, shortcuts, bytecode } = useStore()
  const bar = useRef<HTMLDivElement>(null)
  useEffect(() => {
    void bar.current?.querySelector('.tab.on')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }, [active, tabs.length])
  const states = useMemo(() => new Map(jar?.entries.map((e) => [e.path, e.state])), [jar])
  const names = tabs.map((t) => shownName(t.path))
  return (
    <div className="tabs" role="tablist" ref={bar} onWheel={(e) => void (bar.current!.scrollLeft += e.deltaY + e.deltaX)}>
      {tabs.map((tab, i) => {
        const name = names[i]
                                                               
        const twin = names.some((n, j) => n === name && j !== i && tabs[j].path !== tab.path)
        const folder = tab.path.split('/').at(-2)
        const state = bytecode.includes(tab.path) ? 'edited' : states.get(tab.path)
        const others = tabs.filter((t) => t.id !== tab.id).map((t) => t.id)
        return (
          <div
            key={tab.id}
            role="tab"
            aria-selected={tab.id === active}
            className={`tab ${tab.id === active ? 'on' : ''} ${tab.preview ? 'preview' : ''}`}
            title={tab.path}
            onMouseDown={(e) => {
              if (e.button === 0) openFile(tab.path, { diff: tab.diff })
              if (e.button === 1) e.preventDefault()
            }}
            onAuxClick={(e) => e.button === 1 && closeTabs([tab.id])}
            onDoubleClick={() => openFile(tab.path, { keep: true, diff: tab.diff })}
            onContextMenu={(e) =>
              openMenu(e, [
                { label: 'Close', keys: shortcuts.closeTab, run: () => closeTabs([tab.id]) },
                { label: 'Close others', disabled: !others.length, run: () => closeTabs(others) },
                { label: 'Close to the right', disabled: i === tabs.length - 1, run: () => closeTabs(tabs.slice(i + 1).map((t) => t.id)) },
                { label: 'Close all', run: () => closeTabs(tabs.map((t) => t.id)) },
                null,
                { label: 'Show in file tree', run: () => reveal(tab.path) },
                { label: 'Copy path', run: () => copy(tab.path) },
              ])
            }
          >
            {tab.diff ? <ArrowLeftRight {...small} /> : <FileIcon kind={kindOf(tab.path)} />}
            <span className="name">{name}{tab.diff && ' (changes)'}</span>
            {twin && <small>{folder}</small>}
            <button
              className={state === 'edited' && !tab.diff ? 'pending' : ''}
              aria-label={`Close ${name}`}
              title={state === 'edited' && !tab.diff ? 'Edited, not built yet' : undefined}
              onMouseDown={(e) => e.stopPropagation()}
              onClick={() => closeTabs([tab.id])}
            >
              <X {...small} />
            </button>
          </div>
        )
      })}
    </div>
  )
}

const views: [View, string][] = [['java', 'Java'], ['split', 'Split'], ['bytecode', 'Bytecode'], ['structure', 'File']]

function Crumbs({ tab, doc }: { tab: Tab; doc?: Doc }) {
  const parts = tab.path.split('/')
  const state = useStore((s) => s.jar?.entries.find((e) => e.path === tab.path)?.state)
  return (
    <div className="crumbs">
      <nav aria-label="Path">
        {parts.map((part, i) => {
          const path = parts.slice(0, i + 1).join('/').replace(/!$/, '')
          const last = i === parts.length - 1
          return (
            <span key={i}>
              {i > 0 && <ChevronRight {...icon} size={12} />}
              <button className={last ? 'last' : ''} onClick={() => reveal(path)}>{last ? shownName(part) : part.replace(/!$/, '')}</button>
            </span>
          )
        })}
      </nav>
      {doc?.code?.note && <span className="warn-note" title={doc.code.note}><FileWarning {...small} />{doc.code.engine}</span>}
      {tab.diff ? (
        <div className="actions">
          <button className="btn slim" onClick={() => void revert(tab.path)}>Restore original</button>
          <button className="btn slim" onClick={() => openFile(tab.path, { keep: true })}>Open file</button>
        </div>
      ) : (
        (state === 'modified' || state === 'edited') && <div className="actions"><button className="btn slim" onClick={() => openFile(tab.path, { diff: true })}>Compare</button></div>
      )}
      {isClass(tab.path) && !tab.diff && (
        <div className="switch" role="group" aria-label="View">
          {views.map(([id, label]) => <button key={id} aria-pressed={tab.view === id} onClick={() => changeView(id)}>{label}</button>)}
        </div>
      )}
    </div>
  )
}

function Other({ doc, tab }: { doc?: Doc; tab: Tab }) {
  const engine = useStore((s) => s.settings.engine)
  if (!doc || doc.status === 'loading') return <div className="center"><i className="spin large" /><p>{isClass(tab.path) ? `Decompiling with ${engine}` : 'Opening'}</p></div>
  if (doc.status === 'error') {
    return (
      <div className="center">
        <FileWarning {...icon} size={28} />
        <h3>This file can’t be shown</h3>
        <p>{doc.error}</p>
        <div className="actions">
          <button className="btn" onClick={() => void load(tab.path, true)}>Try again</button>
          {isClass(tab.path) && <button className="btn" onClick={() => changeView('bytecode')}>Show bytecode</button>}
          {isClass(tab.path) && <button className="btn" onClick={() => openSettings('Decompiler')}>Decompiler settings</button>}
        </div>
      </div>
    )
  }
  if (doc.content?.kind === 'image') return <div className="center picture"><img src={doc.content.url} alt={shownName(tab.path)} /></div>
  if (doc.content?.kind === 'binary') {
    const { size, hex } = doc.content
    return (
      <div className="hex">
        <p className="strip">{size.toLocaleString('en')} bytes{size > 65536 ? ', first 65,536 shown' : ''}</p>
        <pre>{hex}</pre>
      </div>
    )
  }
  return null
}

const hints: [string, Command][] = [['Go to class, file or string', 'goFile'], ['Search in all files', 'searchAll'], ['Show all commands', 'commands'], ['Scan this JAR', 'scan']]

export function Welcome() {
  const { recent, busy, ready } = useStore()
  if (!ready) return <main className="center" />
  return (
    <main className="center welcome">
      <img src="/mascot.png" alt="" />
      <h1>Jarscanner IDE</h1>
      <p>Open a JAR to read, edit and scan it. Opening never runs it.</p>
      <button className="btn main big" disabled={!!busy} onClick={() => run('openJar')}>{busy ? <i className="spin" /> : null}<span>{busy || 'Open JAR'}</span></button>
      <small>or drop one here</small>
      <div className="actions"><button className="btn" disabled={!!busy} onClick={() => run('openLink')}>Open from a link</button><button className="btn" disabled={!!busy} onClick={() => run('programs')}>Open a running program</button></div>
      {recent.length > 0 && (
        <section>
          <h2>Recent</h2>
          {recent.slice(0, 5).map((path) => (
            <button key={path} title={path} onClick={() => void openJar(path)}>
              <FileIcon kind="jar" />
              <span className="name">{baseName(path)}</span>
              <small>{isLink(path) ? path.split('/')[2] : path.slice(0, path.lastIndexOf('\\'))}</small>
            </button>
          ))}
        </section>
      )}
    </main>
  )
}

export function EditorArea() {
  const state = useStore()
  const tab = activeTab(state)
  if (!tab) {
    return (
      <main className="center hints">
        <img src="/mascot.png" alt="" />
        <dl>
          {hints.map(([label, id]) => (
            <div key={id}><dt>{label}</dt><dd><kbd>{spaced(state.shortcuts[id])}</kbd></dd></div>
          ))}
        </dl>
      </main>
    )
  }
  const doc = state.docs[tab.path]
  const codeShown = !tab.diff && !!doc && ((doc.status === 'ready' && (!!doc.code || doc.content?.kind === 'text')) || (isClass(tab.path) && (tab.view === 'bytecode' || tab.view === 'structure') && doc.status === 'error'))
  return (
    <main className="editor">
      <Tabs />
      <Crumbs tab={tab} doc={doc} />
      <div className="content">
        {tab.diff ? <Diff key={tab.id} tab={tab} /> : (
          <>
            <div className="fill" hidden={!codeShown}>
              <Code tab={tab} doc={doc?.status === 'error' && codeShown ? { ...doc, status: 'ready' } : doc ?? { status: 'loading' }} />
            </div>
            {!codeShown && <Other doc={doc} tab={tab} />}
          </>
        )}
      </div>
    </main>
  )
}
