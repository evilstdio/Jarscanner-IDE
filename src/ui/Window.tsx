import { Maximize2, Minimize2, X } from 'lucide-react'
import { useEffect, useRef, useState, type PointerEvent, type ReactNode } from 'react'
import { monaco } from '../monaco'
import { useStore } from '../store'
import { icon, small } from './bits'
import { editorOptions, fixedOptions } from './editorOptions'

                                                                          
export function Window({ title, close, children, className = '' }: { title: string; close: () => void; children: ReactNode; className?: string }) {
  const [big, setBig] = useState(false)
  const [place, setPlace] = useState<{ x: number; y: number } | null>(null)
  const box = useRef<HTMLDivElement>(null)
  const raise = () => document.querySelectorAll<HTMLElement>('.settings').forEach((w) => (w.style.zIndex = w === box.current ? '41' : '40'))
  useEffect(raise, [])
  const drag = (e: PointerEvent<HTMLElement>) => {
    if (big || e.button !== 0 || (e.target as HTMLElement).closest('button')) return
    const start = box.current!.getBoundingClientRect()
    const from = { x: e.clientX, y: e.clientY }
    const bar = e.currentTarget
    bar.setPointerCapture(e.pointerId)
    const move = (m: globalThis.PointerEvent) =>
      setPlace({ x: Math.max(80 - start.width, Math.min(innerWidth - 80, start.left + m.clientX - from.x)), y: Math.max(0, Math.min(innerHeight - 40, start.top + m.clientY - from.y)) })
    const up = () => {
      bar.removeEventListener('pointermove', move)
      bar.removeEventListener('pointerup', up)
    }
    bar.addEventListener('pointermove', move)
    bar.addEventListener('pointerup', up)
  }
  return (
    <div
      ref={box}
      className={`settings ${className} ${big ? 'big' : ''}`}
      role="dialog"
      aria-label={title}
      tabIndex={-1}
      style={big ? undefined : place ? { left: place.x, top: place.y, transform: 'none' } : undefined}
      onPointerDown={raise}
      onKeyDown={(e) => e.key === 'Escape' && !(e.target as HTMLElement).closest('.monaco-editor') && !document.querySelector('.key.recording') && close()}
    >
      <div className="settings-bar" onPointerDown={drag} onDoubleClick={(e) => !(e.target as HTMLElement).closest('button') && setBig(!big)}>
        <h1>{title}</h1>
        <button className="square" aria-label={big ? 'Restore size' : 'Maximise'} onClick={() => setBig(!big)}>{big ? <Minimize2 {...small} /> : <Maximize2 {...small} />}</button>
        <button className="square" aria-label={`Close ${title.toLowerCase()}`} onClick={close}><X {...icon} /></button>
      </div>
      {children}
    </div>
  )
}

                                           
export function CodeBox({ value, language, onChange, label }: { value: string; language: string; onChange?: (text: string) => void; label: string }) {
  const box = useRef<HTMLDivElement>(null)
  const editor = useRef<monaco.editor.IStandaloneCodeEditor>(null)
  const changed = useRef(onChange)
  changed.current = onChange
  const settings = useStore((s) => s.settings)
  useEffect(() => {
    const model = monaco.editor.createModel(value, language)
    model.updateOptions({ bracketColorizationOptions: { enabled: false, independentColorPoolPerBracketType: false } })
    const made = monaco.editor.create(box.current!, { ...fixedOptions, ...editorOptions(settings), model, readOnly: !onChange, stickyScroll: { enabled: false }, minimap: { enabled: false }, folding: false, ariaLabel: label })
    editor.current = made
    model.onDidChangeContent(() => changed.current?.(model.getValue()))
    return () => {
      made.dispose()
      model.dispose()
    }
  }, [])
  useEffect(() => {
    if (editor.current?.getModel()?.getValue() !== value) editor.current?.getModel()?.setValue(value)
  }, [value])
  useEffect(() => editor.current?.updateOptions({ ...editorOptions(settings), minimap: { enabled: false } }), [settings])
  return <div className="code-box" ref={box} />
}

                                                                  
export function DiffBox({ before, after, language }: { before: string; after: string; language: string }) {
  const box = useRef<HTMLDivElement>(null)
  const settings = useStore((s) => s.settings)
  useEffect(() => {
    const diff = monaco.editor.createDiffEditor(box.current!, { ...fixedOptions, ...editorOptions(settings), minimap: { enabled: false }, lineNumbersMinChars: 3, folding: false, readOnly: true, originalEditable: false, renderSideBySide: true, useInlineViewWhenSpaceIsLimited: false, renderOverviewRuler: false, renderIndicators: false, stickyScroll: { enabled: false }, hideUnchangedRegions: { enabled: true } })
    const models = [before, after].map((text) => monaco.editor.createModel(text, language))
    models.forEach((m) => m.updateOptions({ bracketColorizationOptions: { enabled: false, independentColorPoolPerBracketType: false } }))
    diff.setModel({ original: models[0], modified: models[1] })
    return () => {
      diff.dispose()
      models.forEach((m) => m.dispose())
    }
  }, [before, after, language])
  return <div className="code-box" ref={box} />
}
