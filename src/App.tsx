import { getCurrentWebview } from '@tauri-apps/api/webview'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { useEffect, useLayoutEffect, useState } from 'react'
import { leave, openJar, start } from './actions'
import { handleKey } from './commands'
import { applyTheme } from './monaco'
import { palette } from './settings'
import { set, useStore } from './store'
import { Edge } from './ui/bits'
import { EditorArea, Welcome } from './ui/Editor'
import { Header } from './ui/Header'
import { Dialog, Menu, Palette, SettingsWindow, Toast } from './ui/Overlays'
import { Bottom, Rail, Results, StatusBar } from './ui/Panels'
import { Side } from './ui/Side'
import { ToolsWindow } from './ui/Tools'
import './rename'

let started = false

export function App() {
  const { jar, side, panel, results, settings } = useStore()
  const [dropping, setDropping] = useState(false)

  useLayoutEffect(() => {
    const root = document.documentElement
    for (const [name, color] of Object.entries(palette(settings.theme))) root.style.setProperty(`--${name}`, color)
    root.style.colorScheme = settings.theme === 'Light' ? 'light' : 'dark'
    root.dataset.theme = settings.theme
    applyTheme(settings.theme)
  }, [settings.theme])
  useLayoutEffect(() => document.documentElement.style.setProperty('--mono', settings.font.replace(/[;{}]/g, '') || 'monospace'), [settings.font])

  useEffect(() => {
    if (!started) {
      started = true
      void start()
    }
    const noMenu = (e: Event) => !(e.target as HTMLElement).closest('input, textarea') && e.preventDefault()
    addEventListener('keydown', handleKey, true)
    addEventListener('contextmenu', noMenu)
    const closing = getCurrentWindow().onCloseRequested(async (event) => {
      event.preventDefault()
      if (await leave()) void getCurrentWindow().destroy()
    })
    const drop = getCurrentWebview().onDragDropEvent(({ payload }) => {
      setDropping(payload.type === 'enter' || payload.type === 'over')
      if (payload.type === 'drop' && payload.paths[0]) void openJar(payload.paths[0])
    })
    return () => {
      removeEventListener('keydown', handleKey, true)
      removeEventListener('contextmenu', noMenu)
      void closing.then((off) => off())
      void drop.then((off) => off())
    }
  }, [])

  return (
    <div className="app">
      <Header />
      <div className="body">
        <Rail />
        {!jar ? <Welcome /> : (
          <>
            <Side />
            {side && <Edge name="side" axis="x" least={170} most={() => Math.min(640, innerWidth - 420)} close={() => set({ side: null })} />}
            <div className="middle">
              <EditorArea />
              {panel && <Edge name="panel" axis="y" flip least={90} most={() => innerHeight - 260} close={() => set({ panel: null })} />}
              <Bottom />
            </div>
            {results && <Edge name="results" axis="x" flip least={230} most={() => Math.min(640, innerWidth - 420)} close={() => set({ results: false })} />}
            <Results />
          </>
        )}
      </div>
      <StatusBar />
      <ToolsWindow />
      <SettingsWindow />
      <Palette />
      <Menu />
      <Dialog />
      <Toast />
      {dropping && <div className="drop"><span>Drop to open</span></div>}
    </div>
  )
}
