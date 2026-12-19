import { Binary, Braces, Cpu, FileCode, FileCog, FileText, Folder, FolderOpen, Image, Package } from 'lucide-react'
import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type MouseEvent, type PointerEvent, type ReactNode } from 'react'
import { persist } from '../actions'
import { get, layoutDefaults, set, useStore, type Layout, type MenuItem } from '../store'
import type { Kind } from '../tree'

                                                               
export const icon = { size: 16, strokeWidth: 1.5, absoluteStrokeWidth: true, 'aria-hidden': true } as const
export const small = { ...icon, size: 14 } as const

const icons = { jar: Package, json: Braces, image: Image, config: FileCog, text: FileText, code: FileCode, native: Cpu, binary: Binary }

export function FileIcon({ kind, open }: { kind: Kind | 'folder'; open?: boolean }) {
  if (kind === 'class') {
    return (
      <svg className="ic ic-class" width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden>
        <circle cx="8" cy="8" r="6.25" fill="currentColor" fillOpacity=".16" stroke="currentColor" strokeWidth="1.2" />
        <path d="M10 6a2.8 2.8 0 1 0 0 4" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" />
      </svg>
    )
  }
  const Icon = kind === 'folder' ? (open ? FolderOpen : Folder) : icons[kind]
  return <Icon {...icon} className={`ic ic-${kind}`} />
}

type ListProps = {
  count: number
  row: number
  render: (index: number) => ReactNode
  scrollTo?: number
  className?: string
  role?: string
  label?: string
  focusable?: boolean
  onKeyDown?: (e: KeyboardEvent) => void
  onContextMenu?: (e: MouseEvent) => void
}

                                                                                  
export function List({ count, row, render, scrollTo, className = '', role, label, focusable, onKeyDown, onContextMenu }: ListProps) {
  const box = useRef<HTMLDivElement>(null)
  const [view, setView] = useState({ top: 0, height: 600 })
  useLayoutEffect(() => {
    const element = box.current!
    const update = () => setView({ top: element.scrollTop, height: element.clientHeight })
    update()
    const observer = new ResizeObserver(update)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])
  useEffect(() => {
    const element = box.current
    if (scrollTo === undefined || scrollTo < 0 || !element) return
    const top = scrollTo * row
    if (top < element.scrollTop) element.scrollTop = top
    else if (top + row > element.scrollTop + element.clientHeight) element.scrollTop = top + row - element.clientHeight
  }, [scrollTo, row])
  const first = Math.max(0, Math.min(count, Math.floor(view.top / row)) - 6)
  const last = Math.min(count, Math.ceil((view.top + view.height) / row) + 6)
  return (
    <div
      ref={box}
      className={`list ${className}`}
      role={role}
      aria-label={label}
      tabIndex={focusable ? 0 : undefined}
      onKeyDown={onKeyDown}
      onContextMenu={onContextMenu}
      onScroll={(e) => setView({ top: e.currentTarget.scrollTop, height: e.currentTarget.clientHeight })}
    >
      <div style={{ height: count * row, '--row': `${row}px` } as React.CSSProperties}>
        <div style={{ transform: `translateY(${first * row}px)` }}>{Array.from({ length: Math.max(0, last - first) }, (_, i) => render(first + i))}</div>
      </div>
    </div>
  )
}

const heights = { Compact: 22, Normal: 26, Roomy: 32 } as Record<string, number>
export const useRow = () => heights[useStore((s) => s.settings.density)] ?? 26

type EdgeProps = { name: keyof Layout; axis: 'x' | 'y'; flip?: boolean; least: number; most: () => number; close?: () => void }

                                                                        
export function Edge({ name, axis, flip, least, most, close }: EdgeProps) {
  const down = (event: PointerEvent<HTMLDivElement>) => {
    if (event.button !== 0) return
    event.preventDefault()
    const target = event.currentTarget
    target.setPointerCapture(event.pointerId)
    const from = axis === 'x' ? event.clientX : event.clientY
    const before = get().layout[name]
    let shut = false
    set({ dragging: true })
    const move = (e: globalThis.PointerEvent) => {
      const want = before + ((axis === 'x' ? e.clientX : e.clientY) - from) * (flip ? -1 : 1)
      shut = !!close && want < least * 0.55
      target.classList.toggle('shut', shut)
      set((s) => ({ layout: { ...s.layout, [name]: Math.round(Math.max(least, Math.min(most(), want))) } }))
    }
    const up = () => {
      target.removeEventListener('pointermove', move)
      target.removeEventListener('pointerup', up)
      target.removeEventListener('pointercancel', up)
      target.classList.remove('shut')
                                                             
      if (shut) {
        set((s) => ({ layout: { ...s.layout, [name]: before } }))
        close!()
      }
      set({ dragging: false })
      persist()
    }
    target.addEventListener('pointermove', move)
    target.addEventListener('pointerup', up)
    target.addEventListener('pointercancel', up)
  }
  const reset = () => {
    set((s) => ({ layout: { ...s.layout, [name]: layoutDefaults[name] } }))
    persist()
  }
  return <div className={`edge edge-${axis}`} role="separator" aria-orientation={axis === 'x' ? 'vertical' : 'horizontal'} onPointerDown={down} onDoubleClick={reset} />
}

export function openMenu(event: { clientX: number; clientY: number; preventDefault(): void }, items: MenuItem[]) {
  event.preventDefault()
  set({ menu: { x: event.clientX, y: event.clientY, items } })
}

export const copy = (text: string) => void navigator.clipboard.writeText(text)

                                          
export function Marked({ text, find }: { text: string; find: string }) {
  const at = find ? text.toLowerCase().indexOf(find.toLowerCase()) : -1
  if (at < 0) return <>{text}</>
  return (
    <>
      {text.slice(0, at)}
      <mark>{text.slice(at, at + find.length)}</mark>
      {text.slice(at + find.length)}
    </>
  )
}
