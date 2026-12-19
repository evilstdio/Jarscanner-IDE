import engines from './engine-options.json'

export const defaults = {
  fontSize: 13,
  font: 'JetBrains Mono Variable, Cascadia Mono, Consolas, monospace',
  lineSpacing: 'Normal',
  ligatures: false,
  tabSize: 4,
  lineNumbers: true,
  currentLine: true,
  minimap: false,
  jumpLines: true,
  wrap: false,
  theme: 'Jarscanner Dark',
  density: 'Normal',
  statusBar: true,
  showExtension: false,
  compactPackages: true,
  askDelete: false,
  suffix: '-patched',
  reopen: true,
  engine: 'Vineflower',
  fallback: true,
  timeLimit: 20,
  java: 'Same as original',
  dropSignatures: true,
  askUpload: true,
  markFindings: true,
  openResults: true,
}
export type Settings = typeof defaults
export type SettingKey = keyof Settings

export const categories = ['Common', 'Editor', 'Appearance', 'Files', 'Decompiler', 'Bytecode', 'Build', 'Scanning', 'Shortcuts', 'About'] as const
export type Category = (typeof categories)[number]

export type Definition = {
  key: SettingKey
  category: Category
  title: string
  text: string
  options?: string[]
  range?: [number, number]
  common?: boolean
}

export const definitions: Definition[] = [
  { key: 'fontSize', category: 'Editor', title: 'Font size', text: 'Size of the code, in pixels.', range: [9, 28], common: true },
  { key: 'font', category: 'Editor', title: 'Font', text: 'Font used for code. If it isn’t installed, the next one in the list is used.' },
  { key: 'lineSpacing', category: 'Editor', title: 'Line spacing', text: 'Height of each line compared to the font size.', options: ['Tight', 'Normal', 'Loose'] },
  { key: 'ligatures', category: 'Editor', title: 'Font ligatures', text: 'Join characters such as != and -> when the font supports it.' },
  { key: 'tabSize', category: 'Editor', title: 'Tab size', text: 'Number of spaces added when you press Tab.', range: [1, 8] },
  { key: 'wrap', category: 'Editor', title: 'Wrap long lines', text: 'Continue long lines on the next row instead of scrolling sideways.' },
  { key: 'lineNumbers', category: 'Editor', title: 'Line numbers', text: 'Show line numbers next to the code.' },
  { key: 'currentLine', category: 'Editor', title: 'Highlight current line', text: 'Mark the line your cursor is on.' },
  { key: 'minimap', category: 'Editor', title: 'Minimap', text: 'Show a small overview of the file on the right.' },
  { key: 'theme', category: 'Appearance', title: 'Theme', text: 'Colours for the whole app.', options: ['Jarscanner Dark', 'Midnight Blue', 'Black', 'Light'], common: true },
  { key: 'density', category: 'Appearance', title: 'Layout density', text: 'How much space rows in lists take up.', options: ['Compact', 'Normal', 'Roomy'] },
  { key: 'statusBar', category: 'Appearance', title: 'Status bar', text: 'Show the bar at the bottom of the window.' },
  { key: 'showExtension', category: 'Files', title: 'Show .java in the file tree', text: 'Show the full file name instead of only the class name.' },
  { key: 'compactPackages', category: 'Files', title: 'Combine empty packages', text: 'Show com.example on one row when com has nothing else in it.' },
  { key: 'askDelete', category: 'Files', title: 'Ask before deleting', text: 'Show a confirmation first. You can undo a delete either way.' },
  { key: 'suffix', category: 'Files', title: 'Patched copy name', text: 'Text added to the file name when you save a patched JAR.' },
  { key: 'reopen', category: 'Files', title: 'Reopen last JAR', text: 'Open the JAR you were working on when the app starts.' },
  { key: 'engine', category: 'Decompiler', title: 'Decompiler', text: 'Turns classes into Java code. Try another one if a class looks wrong.', options: ['Vineflower', 'CFR', 'Procyon'], common: true },
  { key: 'fallback', category: 'Decompiler', title: 'Try another decompiler on failure', text: 'If the chosen one fails on a class, use the next one automatically.' },
  { key: 'timeLimit', category: 'Decompiler', title: 'Time limit', text: 'Seconds before giving up on one class. Some malware is built to freeze decompilers.', range: [5, 300] },
  { key: 'jumpLines', category: 'Bytecode', title: 'Show jump lines', text: 'Draw lines next to the bytecode that show where jumps lead.' },
  { key: 'java', category: 'Build', title: 'Java version', text: 'Version that edited classes are compiled for.', options: ['Same as original', '8', '11', '17', '21', '25'], common: true },
  { key: 'dropSignatures', category: 'Build', title: 'Remove broken signatures', text: 'A signed JAR won’t load after it’s edited. This removes the old signature from the patched copy.' },
  { key: 'askUpload', category: 'Scanning', title: 'Ask before uploading', text: 'Show a confirmation before a JAR is sent to Jarscanner.', common: true },
  { key: 'markFindings', category: 'Scanning', title: 'Mark findings in the code', text: 'Highlight dangerous and suspicious lines.' },
  { key: 'openResults', category: 'Scanning', title: 'Open results after a scan', text: 'Show the scan results panel when a scan starts.' },
]

                                                                                                     
export function readSettings(saved: unknown): Settings {
  const result: Record<string, unknown> = { ...defaults }
  if (saved && typeof saved === 'object') {
    for (const { key, options, range } of definitions) {
      const value = (saved as Record<string, unknown>)[key]
      if (typeof value !== typeof defaults[key]) continue
      if (options && !options.includes(value as string)) continue
      if (range && !((value as number) >= range[0] && (value as number) <= range[1])) continue
      result[key] = value
    }
  }
  return result as Settings
}

                                                                                                                             
export const engineOptions = engines as unknown as Record<string, [string, string, string, string, string][]>
export type EngineChoices = Record<string, Record<string, string>>

export function readChoices(saved: unknown): EngineChoices {
  const result: EngineChoices = {}
  for (const [engine, list] of Object.entries(engineOptions)) {
    const chosen = (saved as EngineChoices | undefined)?.[engine] ?? {}
    result[engine] = Object.fromEntries(list.filter(([key]) => typeof chosen[key] === 'string').map(([key]) => [key, chosen[key]]))
  }
  return result
}

                                                            
export const choiceLines = (choices: EngineChoices): Record<string, string> =>
  Object.fromEntries(Object.entries(choices).map(([engine, chosen]) => [engine, Object.entries(chosen).map(([key, value]) => `${key}=${value.replace(/[\r\n]/g, ' ')}`).join('\n')]))

export type Snippet = { name: string; text: string }
export const readSnippets = (saved: unknown): Snippet[] =>
  Array.isArray(saved) ? saved.filter((s): s is Snippet => typeof s?.name === 'string' && typeof s?.text === 'string').slice(0, 200) : starterSnippets

const starterSnippets: Snippet[] = [
  { name: 'print', text: 'GETSTATIC java/lang/System.out Ljava/io/PrintStream;\nLDC "text"\nINVOKEVIRTUAL java/io/PrintStream.println (Ljava/lang/String;)V' },
  { name: 'return true', text: 'ICONST_1\nIRETURN' },
  { name: 'return false', text: 'ICONST_0\nIRETURN' },
  { name: 'throw', text: 'NEW java/lang/IllegalStateException\nDUP\nLDC "text"\nINVOKESPECIAL java/lang/IllegalStateException.<init> (Ljava/lang/String;)V\nATHROW' },
]

export const commands = {
  openJar: ['Open JAR', 'Ctrl+O'],
  openLink: ['Open from a link', 'Ctrl+Shift+O'],
  programs: ['Open a running program', ''],
  sendChanges: ['Send changes to the program', 'Ctrl+Alt+S'],
  closeJar: ['Close JAR', ''],
  saveCopy: ['Save patched copy', 'Ctrl+S'],
  newFile: ['New file', 'Ctrl+N'],
  newFolder: ['New folder', ''],
  addLibraries: ['Add library JARs', ''],
  exportFile: ['Export this file', ''],
  undoFiles: ['Undo last file change', 'Ctrl+Alt+Z'],
  find: ['Find in this file', 'Ctrl+F'],
  replace: ['Replace in this file', 'Ctrl+H'],
  goFile: ['Go to class, file or string', 'Ctrl+P'],
  goLine: ['Go to line', 'Ctrl+G'],
  goDefinition: ['Go to definition', 'F12'],
  usages: ['Find usages', 'Shift+F12'],
  rename: ['Rename class, method or field', 'F2'],
  editBytecode: ['Edit as bytecode', 'Ctrl+E'],
  insertJava: ['Write Java as bytecode', 'Ctrl+Shift+J'],
  outline: ['Show outline', 'Ctrl+3'],
  back: ['Back', 'Alt+Left'],
  forward: ['Forward', 'Alt+Right'],
  reveal: ['Show in file tree', 'Alt+F1'],
  searchAll: ['Search in all files', 'Ctrl+Shift+F'],
  showStrings: ['Show strings', 'Ctrl+Shift+S'],
  commands: ['Show all commands', 'Ctrl+Shift+P'],
  toggleSide: ['Toggle left panel', 'Ctrl+1'],
  toggleResults: ['Toggle scan results', 'Ctrl+2'],
  togglePanel: ['Toggle bottom panel', 'Ctrl+J'],
  cycleView: ['Split Java and bytecode', 'Ctrl+\\'],
  closeTab: ['Close tab', 'Ctrl+W'],
  reopenTab: ['Reopen closed tab', 'Ctrl+Shift+T'],
  nextTab: ['Next tab', 'Ctrl+Tab'],
  previousTab: ['Previous tab', 'Ctrl+Shift+Tab'],
  build: ['Build', 'Ctrl+B'],
  scan: ['Scan this JAR', 'Ctrl+Enter'],
  decompileAll: ['Decompile every class', ''],
  overview: ['Overview of this JAR', 'Ctrl+Shift+I'],
  clean: ['Clean up obfuscated code', 'Ctrl+Shift+K'],
  names: ['Replace unreadable names', ''],
  importNames: ['Import names', ''],
  exportNames: ['Export names', ''],
  compare: ['Compare with another JAR', ''],
  repair: ['Repair damaged classes', ''],
  scripts: ['Scripts and plugins', ''],
  zoomIn: ['Larger code', 'Ctrl+='],
  zoomOut: ['Smaller code', 'Ctrl+-'],
  settings: ['Settings', 'Ctrl+,'],
  shortcuts: ['Keyboard shortcuts', ''],
  apiKey: ['Jarscanner API key', ''],
} satisfies Record<string, [string, string]>
export type Command = keyof typeof commands

export function readShortcuts(saved: unknown): Record<Command, string> {
  const result = Object.fromEntries(Object.entries(commands).map(([id, [, keys]]) => [id, keys])) as Record<Command, string>
  if (saved && typeof saved === 'object') {
    for (const [id, keys] of Object.entries(saved)) {
      if (id in commands && typeof keys === 'string' && keys.length < 40) result[id as Command] = keys
    }
  }
  return result
}

                                                                               
export function shortcutOf(event: KeyboardEvent): string {
  if (['Control', 'Shift', 'Alt', 'Meta', 'AltGraph'].includes(event.key) || event.getModifierState('AltGraph')) return ''
  const named: Record<string, string> = {
    Equal: '=', Minus: '-', Comma: ',', Period: '.', Slash: '/', Backslash: '\\', Backquote: '`', Semicolon: ';', Quote: "'",
    BracketLeft: '[', BracketRight: ']', ArrowLeft: 'Left', ArrowRight: 'Right', ArrowUp: 'Up', ArrowDown: 'Down', NumpadAdd: '=', NumpadSubtract: '-',
  }
                                                                                                             
  const key = /^[a-z]$/i.test(event.key) ? event.key.toUpperCase() : (named[event.code] ?? event.code.replace(/^(Digit|Key|Numpad)/, ''))
  return [event.ctrlKey && 'Ctrl', event.altKey && 'Alt', event.shiftKey && 'Shift', key].filter(Boolean).join('+')
}

export const spaced = (keys: string) => keys.replace(/\+(?=.)/g, ' ')

const names = ['bg', 'side', 'raise', 'pop', 'line', 'line2', 'ink', 'ink2', 'mute', 'faint', 'blue', 'bluebg', 'red', 'redbg', 'amber', 'amberbg', 'green', 'cur', 's1', 's2', 's3', 's4', 's5', 's6', 's7'] as const
export type Palette = Record<(typeof names)[number], string>

const palettes: Record<string, string> = {
  'Jarscanner Dark': '#0d0e10 #131417 #1b1d21 #202329 #25272c #343840 #e4e6ea #c5c9d0 #9a9fa8 #7d828c #4c88ff #4c88ff2b #ff6b74 #ff6b7418 #e9b44c #e9b44c14 #6cc47a #ffffff08 #c792ea #a5d68c #868e9b #f2a66f #7fc7e8 #82aaff #e9c46a',
  'Midnight Blue': '#011627 #01111d #0b2942 #0b2236 #122d42 #1d4261 #d6deeb #c2cfe0 #93a7bd #7590a8 #4c9dff #4c9dff2b #ff6b74 #ff6b741f #ecc46a #ecc46a17 #7fdb8a #ffffff0a #c792ea #addb67 #7d95a3 #f78c6c #7fdbca #82aaff #ffcb6b',
  Black: '#000000 #070707 #161616 #141414 #1f1f1f #333333 #f0f0f0 #d0d0d0 #a3a3a3 #858585 #4c88ff #4c88ff33 #ff6b74 #ff6b7422 #e9b44c #e9b44c18 #6cc47a #ffffff10 #c792ea #a5d68c #8d8d8d #f2a66f #7fc7e8 #82aaff #e9c46a',
  Light: '#ffffff #f5f6f8 #e8eaee #ffffff #dfe2e7 #c9ced6 #1b1f26 #333944 #59616e #6a7280 #2563eb #2563eb1f #c62f3a #c62f3a17 #8f6000 #d69a0020 #1c7c36 #0000000a #8a2ba8 #2f7a1f #6b7280 #b3500f #0b6e8f #1f55c4 #8a6100',
}

export function palette(theme: string): Palette {
  const values = (palettes[theme] ?? palettes['Jarscanner Dark']).split(' ')
  return Object.fromEntries(names.map((name, i) => [name, values[i]])) as Palette
}
