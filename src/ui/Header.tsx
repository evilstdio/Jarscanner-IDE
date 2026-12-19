import { getCurrentWindow } from '@tauri-apps/api/window'
import { Copy, Hammer, Minus, ScanSearch, Search, Send, Square, X } from 'lucide-react'
import { useEffect, useState, type MouseEvent } from 'react'
import { baseName, change, openJar, stopWork } from '../actions'
import { run, usable } from '../commands'
import { commands, spaced, type Command } from '../settings'
import { get, set, useStore, type MenuItem } from '../store'
import { icon, small } from './bits'

export const item = (id: Command, label?: string): NonNullable<MenuItem> => ({
  label: label ?? commands[id][0],
  keys: get().shortcuts[id],
  run: () => run(id),
  disabled: !usable(id),
})

export const themeItems = (): MenuItem[] =>
  ['Jarscanner Dark', 'Midnight Blue', 'Black', 'Light'].map((theme) => ({ label: theme, checked: get().settings.theme === theme, run: () => change('theme', theme) }))
export const densityItems = (): MenuItem[] =>
  ['Compact', 'Normal', 'Roomy'].map((density) => ({ label: density, checked: get().settings.density === density, run: () => change('density', density) }))

const menus: Record<string, () => MenuItem[]> = {
  File: () => [
    item('openJar'), item('openLink'), item('programs'),
    { label: 'Open recent', disabled: !get().recent.length, items: get().recent.map((path) => ({ label: baseName(path), run: () => void openJar(path) })) },
    null, item('newFile'), item('newFolder'), null,
    item('saveCopy'), item('exportFile'), item('addLibraries'), null,
    item('closeJar'),
  ],
  Edit: () => [item('undoFiles', get().jar?.undo ? `Undo: ${get().jar!.undo}` : undefined), null, item('find'), item('replace'), item('searchAll'), null, item('rename'), item('editBytecode'), item('insertJava')],
  View: () => [
    { ...item('toggleSide', 'Left panel'), checked: !!get().side },
    { ...item('togglePanel', 'Bottom panel'), checked: !!get().panel },
    { ...item('toggleResults', 'Scan results'), checked: get().results },
    null, item('cycleView'), null, item('zoomIn'), item('zoomOut'), null,
    { label: 'Theme', items: themeItems() },
    { label: 'Layout density', items: densityItems() },
  ],
  Navigate: () => [item('goFile'), item('goLine'), null, item('goDefinition'), item('usages'), item('outline'), item('reveal'), null, item('back'), item('forward'), null, item('nextTab'), item('previousTab'), item('reopenTab')],
  Tools: () => [item('build'), item('decompileAll'), null, item('overview'), item('showStrings'), item('clean'), item('names'), item('importNames'), item('exportNames'), item('repair'), item('compare'), item('scripts'), null, item('scan'), item('apiKey'), null, item('commands'), item('shortcuts'), item('settings')],
}

export function Header() {
  const { jar, busy, scanning, menu, shortcuts, bytecode } = useStore()
  const [big, setBig] = useState(false)
  useEffect(() => {
    const win = getCurrentWindow()
    const check = () => void win.isMaximized().then(setBig)
    check()
    const off = win.onResized(check)
    return () => void off.then((f) => f())
  }, [])
  const open = (name: string, event: MouseEvent<HTMLElement>) => {
    const box = event.currentTarget.getBoundingClientRect()
    set({ menu: { x: box.left, y: box.bottom + 5, items: menus[name](), owner: name } })
  }
  const pending = !!bytecode.length || jar?.changes.some((c) => c.kind === 'edited' || c.kind === 'new')
  return (
    <header data-tauri-drag-region>
      <div className="head-left" data-tauri-drag-region>
        <img src="/mascot.png" alt="" data-tauri-drag-region />
        <nav aria-label="Main menu">
          {Object.keys(menus).map((name) => (
            <button
              key={name}
              data-menu={name}
              className={menu?.owner === name ? 'on' : ''}
              aria-haspopup="menu"
              onClick={(e) => (menu?.owner === name ? set({ menu: null }) : open(name, e))}
              onMouseEnter={(e) => menu?.owner && menu.owner !== name && menus[menu.owner] && open(name, e)}
            >
              {name}
            </button>
          ))}
        </nav>
      </div>
      <button className="jump" disabled={!jar} onClick={() => run('goFile')}>
        <Search {...small} />
        <span>Go to class, file or string</span>
        <kbd>{spaced(shortcuts.goFile)}</kbd>
      </button>
      <div className="head-right" data-tauri-drag-region>
        {busy ? (
          <button className="btn busy" onClick={stopWork} title={/^(Decompiling|Running) /.test(busy) ? 'Click to stop' : undefined}>
            <i className="spin" />
            <span>{busy}</span>
          </button>
        ) : (
          <button className={`btn ${pending ? 'tinted' : ''}`} disabled={!jar} onClick={() => run('build')} title={`Build (${shortcuts.build})`}>
            <Hammer {...small} />
            <span>Build</span>
          </button>
        )}
        {jar?.live && (
          <button className={`btn ${jar.unsent || pending ? 'tinted' : ''}`} disabled={!!busy || !(jar.unsent || pending)} onClick={() => run('sendChanges')} title={`Send changes to the running program (${shortcuts.sendChanges})`}>
            <Send {...small} />
            <span>Send</span>
          </button>
        )}
        <button className="btn main" disabled={!jar || scanning} onClick={() => run('scan')} title={`Scan this JAR (${shortcuts.scan})`}>
          {scanning ? <i className="spin" /> : <ScanSearch {...small} />}
          <span>{scanning ? 'Scanning' : 'Scan'}</span>
        </button>
        <div className="window-buttons">
          <button aria-label="Minimise" onClick={() => void getCurrentWindow().minimize()}><Minus {...icon} /></button>
          <button aria-label={big ? 'Restore' : 'Maximise'} onClick={() => void getCurrentWindow().toggleMaximize()}>{big ? <Copy {...icon} size={12} className="flip" /> : <Square {...icon} size={12} />}</button>
          <button aria-label="Close" className="close" onClick={() => void getCurrentWindow().close()}><X {...icon} /></button>
        </div>
      </div>
    </header>
  )
}
