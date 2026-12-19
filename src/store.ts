import { create } from 'zustand'
import type { Account, Code, Content, Hit, Issue, Jar, Report, TextUse } from './api'
import { defaults, readChoices, readShortcuts, readSnippets, type Category, type Command, type EngineChoices, type Settings, type Snippet } from './settings'
import type { Symbol } from './symbols'

export type View = 'java' | 'split' | 'bytecode' | 'structure'
export type Tab = { id: string; path: string; view: View; preview: boolean; diff: boolean }
export type Doc = { status: 'loading' | 'ready' | 'error'; error?: string; code?: Code; content?: Content }
export type Side = 'files' | 'search' | 'strings' | 'outline'
export type Panel = 'problems' | 'output' | 'usages' | 'changes' | 'stack'
export type ToolSection = 'Overview' | 'Clean up' | 'Names' | 'Compare' | 'Scripts' | 'Running programs'
                                                                                 
export type Frame = { line: number; never: boolean; stack: string[]; vars: [string, string, string][] }
export type Naming = { mode: 'file' | 'folder' | 'rename'; parent: string; path?: string; value: string }
export type MenuItem = { label: string; keys?: string; run?: () => void; danger?: boolean; disabled?: boolean; checked?: boolean; items?: MenuItem[] } | null
export type Menu = { x: number; y: number; up?: boolean; right?: boolean; items: MenuItem[]; owner?: string }
export type Dialog = { title: string; text: string; buttons: { label: string; value: string; kind?: 'main' | 'danger' }[]; answer: (value: string | null) => void }
export type Target = { path: string; line?: number; column?: number; text?: string; insn?: number; symbol?: Symbol; bytecode?: boolean; nonce: number }
export type LogLine = { time: string; text: string; kind: '' | 'good' | 'bad' | 'warn' }
export type Layout = { side: number; results: number; panel: number; split: number }

export const layoutDefaults: Layout = { side: 264, results: 340, panel: 210, split: 460 }

type State = {
  jar: Jar | null
  busy: string
  scanning: boolean
  tabs: Tab[]
  active: string
  closed: Tab[]
  docs: Record<string, Doc>
  target: Target | null
  side: Side | null
  results: boolean
  panel: Panel | null
  layout: Layout
  open: Set<string>
  selected: string
  naming: Naming | null
  settings: Settings
  shortcuts: Record<Command, string>
  recent: string[]
  ready: boolean
  report: Report | null
  hasKey: boolean
  account: Account | null
  accountError: string
  issues: Issue[]
  log: LogLine[]
  usages: { name: string; hits: Hit[]; loading: boolean } | null
  strings: TextUse[] | null
  libraries: string[]
  palette: 'files' | 'commands' | 'link' | null
  menu: Menu | null
  dialog: Dialog | null
  toast: { text: string; kind: '' | 'bad'; action?: { label: string; run: () => void }; id: number } | null
  window: { category: Category } | null
  tools: ToolSection | null
                                                             
  bytecode: string[]
  frame: Frame | null
                                                           
  javaBox: boolean
  choices: EngineChoices
  snippets: Snippet[]
  plugins: string[]
  cursor: { line: number; column: number; selected: number }
  dragging: boolean
}

export const useStore = create<State>(() => ({
  jar: null,
  busy: '',
  scanning: false,
  tabs: [],
  active: '',
  closed: [],
  docs: {},
  target: null,
  side: 'files',
  results: false,
  panel: null,
  layout: layoutDefaults,
  open: new Set(),
  selected: '',
  naming: null,
  settings: defaults,
  shortcuts: readShortcuts(null),
  recent: [],
  ready: false,
  report: null,
  hasKey: false,
  account: null,
  accountError: '',
  issues: [],
  log: [],
  usages: null,
  strings: null,
  libraries: [],
  palette: null,
  menu: null,
  dialog: null,
  toast: null,
  window: null,
  tools: null,
  bytecode: [],
  frame: null,
  javaBox: false,
  choices: readChoices(null),
  snippets: readSnippets(null),
  plugins: [],
  cursor: { line: 1, column: 1, selected: 0 },
  dragging: false,
}))

export const get = useStore.getState
export const set = useStore.setState
export const activeTab = (state: State = get()) => state.tabs.find((tab) => tab.id === state.active)
