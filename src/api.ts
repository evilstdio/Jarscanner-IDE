import { invoke } from '@tauri-apps/api/core'

export type FileState = '' | 'added' | 'modified' | 'edited'
export type Entry = { path: string; size: number; state: FileState }
export type Change = { path: string; kind: 'added' | 'modified' | 'deleted' | 'edited' | 'new' }
export type Jar = {
  name: string
  path: string
  size: number
  entries: Entry[]
  folders: string[]
  containers: string[]
  unreadable: string[]
  changes: Change[]
  unsaved: boolean
  undo: string | null
                                                                                
  steps: number
                                                           
  live: boolean
                                                              
  unsent: number
                                                             
  named: boolean
  android: boolean
}
export type Code = { text: string; lines: string; engine: string; edited: boolean; note: string }
export type Content =
  | { kind: 'text'; text: string; readonly: boolean }
  | { kind: 'image'; url: string }
  | { kind: 'binary'; hex: string; size: number }
export type Edit = { path: string; note: string; tree: Jar }
export type Issue = { severity: 'error' | 'warning'; path: string; line: number; from: number; to: number; message: string; bytecode?: boolean }
export type Build = { ok: boolean; issues: Issue[]; built: number; guessed: string; java: string; tree: Jar | null }
export type Hit = { path: string; kind: string; text: string; line: number; insn?: number }
export type Script = { name: string; code: string }
export type TextUse = { text: string; files: string[] }

export type Severity = 'critical' | 'high' | 'medium' | 'low' | 'info' | string
export type Finding = { code: string; category?: string; severity: Severity; title: string; description?: string; file?: string; evidence?: string }
export type FoundString = { value: string; severity: string; files?: string[]; decrypted?: boolean }
export type Indicator = { type: string; value: string; host?: string; file?: string; classification?: string }
export type Report = {
  verdict: 'clean' | 'suspicious' | 'malicious' | string
  malware_families?: string[]
  findings?: Finding[]
  strings?: FoundString[]
  network_indicators?: Indicator[]
  limitations?: unknown[]
  sha256?: string
  usage?: Usage
}
export type Usage = { scans_used?: number; scans_limit?: number; scans_remaining?: number }
export type Account = { plan?: string; plan_name?: string; key_prefix?: string; usage?: Usage }

export const api = {
  openJar: (path: string) => invoke<Jar>('open_jar', { path }),
  closeJar: () => invoke<void>('close_jar'),
  decompile: (path: string, engine: string, fallback: boolean, seconds: number, options: Record<string, string>) =>
    invoke<Code>('decompile', { path, engine, fallback, seconds, options }),
  bytecode: (path: string) => invoke<Code>('bytecode', { path }),
  original: (path: string, engine: string, seconds: number) => invoke<string>('original', { path, engine, seconds }),
  readFile: (path: string) => invoke<Content>('read_file', { path }),
  writeFile: (path: string, text: string) => invoke<Jar>('write_file', { path, text }),
  create: (path: string) => invoke<Edit>('create', { path }),
  remove: (paths: string[]) => invoke<Jar>('delete', { paths }),
  duplicate: (path: string, source?: string) => invoke<Edit>('duplicate', { path, source }),
  rename: (from: string, to: string) => invoke<Edit>('rename', { from, to }),
  undo: () => invoke<Edit>('undo'),
  revert: (path: string) => invoke<Jar>('revert', { path }),
  build: (java: string) => invoke<Build>('build', { java }),
  isSigned: () => invoke<boolean>('is_signed'),
  saveCopy: (path: string, dropSignatures: boolean) => invoke<Jar>('save_copy', { path, dropSignatures }),
  exportFile: (path: string, to: string) => invoke<void>('export_file', { path, to }),
  search: (query: string, options: { case: boolean; word: boolean; regex: boolean }) =>
    invoke<Hit[]>('search', { query, ...options }),
  usages: (name: string) => invoke<Hit[]>('usages', { name }),
  strings: () => invoke<TextUse[]>('strings'),
  setLibraries: (paths: string[]) => invoke<string>('set_libraries', { paths }),
  scan: () => invoke<Report>('scan'),
  hasKey: () => invoke<boolean>('has_key'),
  account: () => invoke<Account>('account'),
  saveKey: (key: string) => invoke<Account>('save_key', { key }),
  forgetKey: () => invoke<void>('forget_key'),
  loadSettings: () => invoke<unknown>('load_settings'),
  saveSettings: (settings: unknown) => invoke<void>('save_settings', { settings }),
                                     
  tool: (op: string, ...args: string[]) => invoke<string[]>('tool', { op, args }),
                                          
  apply: (op: string, args: string[], label: string) => invoke<Edit>('apply', { op, args, label }),
  importNames: (path: string) => invoke<Edit>('import_names', { path }),
  exportNames: (path: string, format: string) => invoke<void>('export_names', { path, format }),
  similar: (path: string, percent: number) => invoke<{ name: string; text: string }>('similar', { path, percent }),
  otherSource: (name: string, engine: string, seconds: number) => invoke<string>('other_source', { class: name, engine, seconds }),
  openLink: (url: string) => invoke<Jar>('open_link', { url }),
  programs: () => invoke<[string, string][]>('programs'),
  openProgram: (id: string, name: string) => invoke<Jar>('open_program', { id, name }),
  sendChanges: () => invoke<Edit>('send_changes'),
  scripts: () => invoke<Script[]>('scripts'),
  saveScript: (name: string, code: string) => invoke<void>('save_script', { name, code }),
  deleteScript: (name: string) => invoke<void>('delete_script', { name }),
  runScript: (name: string, code: string) => invoke<Edit>('run_script', { name, code }),
  stopScript: () => invoke<void>('stop_script'),
  plugins: (path: string) => invoke<[string, string, string][]>('plugins', { path }),
  runPlugin: (path: string, number: number, name: string) => invoke<Edit>('run_plugin', { path, number, name }),
  startFile: () => invoke<string | null>('start_file'),
}
