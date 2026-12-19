import * as act from './actions'
import { commands, shortcutOf, type Command } from './settings'
import { activeTab, get, set } from './store'
import { currentEditor, lastPlace } from './ui/editorRef'

const editorAction = (id: string) => () => {
  const editor = currentEditor()
  if (!editor) return
  editor.focus()
  void editor.getAction(id)?.run()
}
const zoom = (step: number) => () => act.change('fontSize', Math.min(28, Math.max(9, get().settings.fontSize + step)))

                                      
export const word = () => {
  const editor = currentEditor()
  const at = editor?.getPosition()
  return (at && editor!.getModel()?.getWordAtPosition(at)?.word) || ''
}

const actions: Record<Command, () => unknown> = {
  openJar: act.chooseJar,
  openLink: () => set({ palette: 'link', menu: null }),
  programs: () => act.openTools('Running programs'),
  sendChanges: act.sendChanges,
  closeJar: act.closeJar,
  saveCopy: act.saveCopy,
  newFile: () => act.startNaming('file'),
  newFolder: () => act.startNaming('folder'),
  addLibraries: act.addLibraries,
  exportFile: () => act.exportFile(),
  undoFiles: act.undoFiles,
  find: editorAction('actions.find'),
  replace: editorAction('editor.action.startFindReplaceAction'),
  goFile: () => set({ palette: 'files', menu: null }),
  goLine: editorAction('editor.action.gotoLine'),
  goDefinition: () => act.goDefinition(currentEditor()?.getPosition() ?? null),
  usages: () => act.findUsages(word()),
  rename: () => {
    if (get().selected && (lastPlace() === 'tree' || !currentEditor()?.getModel())) act.startRename(get().selected)
    else editorAction('editor.action.rename')()
  },
  editBytecode: act.editBytecode,
  insertJava: act.insertJava,
  outline: () => act.openSide('outline'),
  back: () => act.travel(-1),
  forward: () => act.travel(1),
  reveal: () => activeTab() && act.reveal(activeTab()!.path),
  searchAll: () => {
    const picked = lastPlace() === 'code' && currentEditor()?.getModel() && currentEditor()!.getModel()?.getValueInRange(currentEditor()!.getSelection()!)
    act.openSide('search')
    requestAnimationFrame(() => {
      const input = document.querySelector<HTMLInputElement>('#search-all')
      if (input && picked && !picked.includes('\n')) input.dispatchEvent(new CustomEvent('fill', { detail: picked }))
      input?.focus()
      input?.select()
    })
  },
  showStrings: () => act.openSide('strings'),
  commands: () => set({ palette: 'commands', menu: null }),
  toggleSide: () => set((s) => ({ side: s.side ? null : 'files' })),
  toggleResults: () => set((s) => ({ results: !s.results })),
  togglePanel: () => set((s) => ({ panel: s.panel ? null : 'output' })),
  cycleView: () => {
    const tab = activeTab()
    if (tab?.path.endsWith('.class') && !tab.diff) act.changeView(tab.view === 'split' ? 'java' : 'split')
  },
  closeTab: () => get().active && act.closeTabs([get().active]),
  reopenTab: act.reopenTab,
  nextTab: () => act.stepTab(1),
  previousTab: () => act.stepTab(-1),
  build: () => act.build(),
  scan: act.scan,
  decompileAll: act.decompileAll,
  overview: () => act.openTools('Overview'),
  clean: () => act.openTools('Clean up'),
  names: () => act.openTools('Names'),
  importNames: act.importNames,
  exportNames: () => act.openTools('Names'),
  compare: () => act.openTools('Compare'),
  repair: act.repair,
  scripts: () => act.openTools('Scripts'),
  zoomIn: zoom(1),
  zoomOut: zoom(-1),
  settings: () => act.openSettings(),
  shortcuts: () => act.openSettings('Shortcuts'),
  apiKey: () => act.openSettings('Scanning'),
}

const always = new Set<Command>(['openJar', 'openLink', 'programs', 'commands', 'settings', 'shortcuts', 'apiKey', 'zoomIn', 'zoomOut'])

export function usable(id: Command): boolean {
  const { jar, tabs } = get()
  if (always.has(id)) return true
  if (!jar) return false
  if (id === 'undoFiles') return !!jar.undo
  if (id === 'sendChanges') return jar.live && (!!jar.unsent || act.hasDrafts())
  if (id === 'exportNames') return jar.named
  if (['editBytecode', 'insertJava', 'outline'].includes(id)) return !!activeTab()?.path.endsWith('.class')
  if (['find', 'replace', 'goLine', 'goDefinition', 'usages', 'rename', 'reveal', 'cycleView', 'closeTab', 'exportFile', 'nextTab', 'previousTab'].includes(id)) return !!tabs.length
  return true
}

export function run(id: Command) {
  set({ menu: null })
  if (usable(id)) void actions[id]()
}

                                                                                  
const browserKeys = /^(F[3-7]|F12|Ctrl\+(Shift\+)?[A-Z0-9=\-,]|Ctrl\+F\d+|Alt\+(Left|Right))$/
const textKeys = /^Ctrl\+(Shift\+)?[ACVXYZ]$/
const repeats: Command[] = ['nextTab', 'previousTab', 'zoomIn', 'zoomOut', 'back', 'forward']

export function handleKey(event: KeyboardEvent) {
  const keys = shortcutOf(event)
  if (!keys || document.querySelector('.key.recording')) return
  const state = get()
  if (state.dialog || state.naming) return
                                                                  
  if (event.key === 'Escape' && state.window && document.activeElement === document.body) return set({ window: null })
  const id = (Object.keys(commands) as Command[]).find((c) => state.shortcuts[c] === keys)
                                                                  
  if (id === 'rename' && !currentEditor()?.hasTextFocus()) return
                                               
  if (id === 'saveCopy' && document.activeElement?.closest('.script')) return event.preventDefault()
  if (id) {
    event.preventDefault()
    event.stopPropagation()
    if (!event.repeat || repeats.includes(id)) run(id)
  } else if (browserKeys.test(keys) && !textKeys.test(keys)) {
                                                                                
    event.preventDefault()
  }
}
