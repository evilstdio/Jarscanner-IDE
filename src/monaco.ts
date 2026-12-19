import 'monaco-editor/features/bracketMatching/register'
import 'monaco-editor/features/caretOperations/register'
import 'monaco-editor/features/clipboard/register'
import 'monaco-editor/features/codeEditor/register'
import 'monaco-editor/features/codicon/register'
import 'monaco-editor/features/comment/register'
import 'monaco-editor/features/cursorUndo/register'
import 'monaco-editor/features/diffEditor/register'
import 'monaco-editor/features/dnd/register'
import 'monaco-editor/features/find/register'
import 'monaco-editor/features/folding/register'
import 'monaco-editor/features/gotoError/register'
import 'monaco-editor/features/gotoLine/register'
import 'monaco-editor/features/hover/register'
import 'monaco-editor/features/indentation/register'
import 'monaco-editor/features/lineSelection/register'
import 'monaco-editor/features/linesOperations/register'
import 'monaco-editor/features/longLinesHelper/register'
import 'monaco-editor/features/multicursor/register'
import 'monaco-editor/features/readOnlyMessage/register'
import 'monaco-editor/features/rename/register'
import 'monaco-editor/features/smartSelect/register'
import 'monaco-editor/features/snippet/register'
import 'monaco-editor/features/stickyScroll/register'
import 'monaco-editor/features/suggest/register'
                                                                     
import 'monaco-editor/editor/contrib/suggest/browser/suggestController'
import 'monaco-editor/features/tokenization/register'
import 'monaco-editor/features/unicodeHighlighter/register'
import 'monaco-editor/features/wordHighlighter/register'
import 'monaco-editor/features/wordOperations/register'
import 'monaco-editor/languages/definitions/bat/register'
import 'monaco-editor/languages/definitions/css/register'
import 'monaco-editor/languages/definitions/html/register'
import 'monaco-editor/languages/definitions/ini/register'
import 'monaco-editor/languages/definitions/javascript/register'
import 'monaco-editor/languages/definitions/kotlin/register'
import 'monaco-editor/languages/definitions/lua/register'
import 'monaco-editor/languages/definitions/markdown/register'
import 'monaco-editor/languages/definitions/powershell/register'
import 'monaco-editor/languages/definitions/python/register'
import 'monaco-editor/languages/definitions/shell/register'
import 'monaco-editor/languages/definitions/xml/register'
import 'monaco-editor/languages/definitions/yaml/register'
import * as monaco from 'monaco-editor/editor/editor.api'
import EditorWorker from 'monaco-editor/editor/editor.worker?worker'
import { palette } from './settings'

self.MonacoEnvironment = { getWorker: () => new EditorWorker() }

                                                                                                     
document.fonts.addEventListener('loadingdone', () => monaco.editor.remeasureFonts())

const words = (text: string) => text.split(' ')

monaco.languages.register({ id: 'java' })
monaco.languages.setLanguageConfiguration('java', {
  comments: { lineComment: '//', blockComment: ['/*', '*/'] },
  brackets: [['{', '}'], ['[', ']'], ['(', ')']],
  autoClosingPairs: [{ open: '{', close: '}' }, { open: '[', close: ']' }, { open: '(', close: ')' }, { open: '"', close: '"' }, { open: "'", close: "'" }],
  wordPattern: /[\w$]+/,
  onEnterRules: [],
  indentationRules: { increaseIndentPattern: /^.*\{[^}"']*$/, decreaseIndentPattern: /^\s*\}/ },
})
monaco.languages.setMonarchTokensProvider('java', {
  keywords: words('abstract assert break case catch class const continue default do else enum extends final finally for goto if implements import instanceof interface native new package permits private protected public record return sealed static strictfp super switch synchronized this throw throws transient try var volatile while yield true false null'),
  types: words('boolean byte char double float int long short void'),
  escapes: /\\(?:[btnfrs\\"']|u+[0-9A-Fa-f]{4}|[0-7]{1,3})/,
  tokenizer: {
    root: [
      [/@[A-Za-z_$][\w$.]*/, 'annotation'],
      [/[A-Za-z_$][\w$]*(?=\s*\()/, { cases: { '@keywords': 'keyword', '@types': 'keyword', '@default': 'function' } }],
      [/[A-Z][A-Z0-9_]+\b(?!\s*[<.]?[a-z])/, 'constant'],
      [/[A-Z][\w$]*/, 'type'],
      [/[A-Za-z_$][\w$]*/, { cases: { '@keywords': 'keyword', '@types': 'keyword', '@default': 'identifier' } }],
      [/\/\*/, 'comment', '@comment'],
      [/\/\/.*$/, 'comment'],
      [/"""/, 'string', '@block'],
      [/"/, 'string', '@string'],
      [/'(?:[^'\\]|@escapes)'/, 'string'],
      [/0[xX][\da-fA-F_]+[lL]?|0[bB][01_]+[lL]?|\d[\d_]*(?:\.[\d_]+)?(?:[eE][+-]?\d+)?[lLfFdD]?/, 'number'],
      [/[{}()[\]]/, '@brackets'],
    ],
    comment: [[/[^*]+/, 'comment'], [/\*\//, 'comment', '@pop'], [/\*/, 'comment']],
    string: [[/[^\\"]+/, 'string'], [/@escapes/, 'escape'], [/\\./, 'string'], [/"/, 'string', '@pop']],
    block: [[/"""/, 'string', '@pop'], [/@escapes/, 'escape'], [/[^\\"]+/, 'string'], [/./, 'string']],
  },
})

monaco.languages.register({ id: 'bytecode' })
monaco.languages.setLanguageConfiguration('bytecode', { wordPattern: /[\w$]+/, brackets: [['{', '}'], ['(', ')']] })
monaco.languages.setMonarchTokensProvider('bytecode', {
  keywords: words('abstract class enum extends final implements interface native private protected public static strict strictfp synchronized synthetic throws transient volatile'),
  tokenizer: {
    root: [
      [/\/\/.*$/, 'comment'],
      [/"(?:[^"\\]|\\.)*"?/, 'string'],
      [/^\s+[\w$]+:$/, 'constant'],
      [/^\s+VARS\b.*$/, 'comment'],
      [/^VERSION\b.*$/, 'comment'],
      [/\b[A-Z][A-Z0-9_]{2,}\b(?![/$(;])/, 'keyword'],
      [/\bL\d+\b/, 'constant'],
      [/L?[\w$]+(?:\/[\w$]+)+;?/, 'type'],
      [/[\w$<>]+(?=\s*\()/, 'function'],
      [/-?\b\d[\d.]*[LFD]?\b/, 'number'],
      [/[\w$]+/, { cases: { '@keywords': 'keyword', '@default': 'identifier' } }],
    ],
  },
})

monaco.languages.register({ id: 'structure' })
monaco.languages.setMonarchTokensProvider('structure', {
  tokenizer: { root: [[/^[0-9A-F]{8}/, 'comment'], [/#\d+/, 'constant'], [/[A-Z][\w ]*(?=:)/, 'type'], [/"(?:[^"\\]|\\.)*"?/, 'string'], [/\b\d+\b/, 'number']] },
})

monaco.languages.register({ id: 'json' })
monaco.languages.setLanguageConfiguration('json', {
  brackets: [['{', '}'], ['[', ']']],
  autoClosingPairs: [{ open: '{', close: '}' }, { open: '[', close: ']' }, { open: '"', close: '"' }],
  indentationRules: { increaseIndentPattern: /[{[][^}\]"]*$/, decreaseIndentPattern: /^\s*[}\]]/ },
})
monaco.languages.setMonarchTokensProvider('json', {
  tokenizer: {
    root: [
      [/"(?:[^"\\]|\\.)*"(?=\s*:)/, 'type'],
      [/"(?:[^"\\]|\\.)*"?/, 'string'],
      [/\b(?:true|false|null)\b/, 'keyword'],
      [/-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/, 'number'],
      [/\/\/.*$/, 'comment'],
      [/[{}[\]]/, '@brackets'],
    ],
  },
})

const languages: Record<string, string> = {
  class: 'java', java: 'java', json: 'json', json5: 'json', mcmeta: 'json', xml: 'xml', svg: 'xml', html: 'html', css: 'css', yml: 'yaml', yaml: 'yaml',
  toml: 'ini', properties: 'ini', cfg: 'ini', conf: 'ini', ini: 'ini', lang: 'ini', mf: 'yaml', js: 'javascript', ts: 'javascript', md: 'markdown',
  kt: 'kotlin', lua: 'lua', py: 'python', sh: 'shell', bat: 'bat', cmd: 'bat', ps1: 'powershell',
}
export const languageOf = (path: string) => languages[path.slice(path.lastIndexOf('.') + 1).toLowerCase()] ?? 'plaintext'

export function applyTheme(theme: string) {
  const p = palette(theme)
  const plain = (color: string) => color.slice(1)
  monaco.editor.defineTheme('jarscanner', {
    base: theme === 'Light' ? 'vs' : 'vs-dark',
    inherit: true,
    rules: [
      { token: '', foreground: plain(p.ink2) },
      { token: 'identifier', foreground: plain(p.ink) },
      { token: 'keyword', foreground: plain(p.s1) },
      { token: 'string', foreground: plain(p.s2) },
      { token: 'escape', foreground: plain(p.s4) },
      { token: 'comment', foreground: plain(p.s3) },
      { token: 'number', foreground: plain(p.s4) },
      { token: 'type', foreground: plain(p.s5) },
      { token: 'function', foreground: plain(p.s6) },
      { token: 'annotation', foreground: plain(p.s7) },
      { token: 'constant', foreground: plain(p.s4) },
      { token: 'tag', foreground: plain(p.s1) },
      { token: 'attribute.name', foreground: plain(p.s5) },
      { token: 'attribute.value', foreground: plain(p.s2) },
      { token: 'delimiter', foreground: plain(p.ink2) },
    ],
    colors: {
      'editor.background': p.bg,
      'editor.foreground': p.ink2,
      'editorGutter.background': p.bg,
      'editorLineNumber.foreground': p.faint + '99',
      'editorLineNumber.activeForeground': p.ink2,
      'editor.lineHighlightBackground': p.cur,
      'editor.lineHighlightBorder': '#00000000',
      'editor.selectionBackground': p.blue + '48',
      'editor.inactiveSelectionBackground': p.blue + '2a',
      'editor.wordHighlightBackground': p.blue + '22',
      'editor.wordHighlightStrongBackground': p.blue + '30',
      'editor.findMatchBackground': p.amber + '66',
      'editor.findMatchHighlightBackground': p.amber + '30',
      'editorCursor.foreground': p.ink,
      'editorIndentGuide.background1': p.line,
      'editorIndentGuide.activeBackground1': p.line2,
      'editorWidget.background': p.pop,
      'editorWidget.border': p.line2,
      'editorWidget.foreground': p.ink,
      'editorHoverWidget.background': p.pop,
      'editorHoverWidget.border': p.line2,
      'editorStickyScroll.background': p.bg,
      'editorStickyScrollHover.background': p.raise,
      'editorStickyScroll.border': p.line,
      'editorBracketMatch.background': p.blue + '2b',
      'editorBracketMatch.border': '#00000000',
      'editorError.foreground': p.red,
      'editorWarning.foreground': p.amber,
      'editorOverviewRuler.border': '#00000000',
      'scrollbar.shadow': '#00000000',
      'scrollbarSlider.background': p.line2 + '99',
      'scrollbarSlider.hoverBackground': p.line2,
      'scrollbarSlider.activeBackground': p.faint,
      'input.background': p.bg,
      'input.border': p.line2,
      'input.foreground': p.ink,
      'inputOption.activeBackground': p.bluebg,
      'inputOption.activeBorder': p.blue,
      'quickInput.background': p.pop,
      'editorSuggestWidget.background': p.pop,
      'editorSuggestWidget.border': p.line2,
      'editorSuggestWidget.foreground': p.ink2,
      'editorSuggestWidget.highlightForeground': p.blue,
      'editorSuggestWidget.focusHighlightForeground': p.blue,
      'editorSuggestWidget.selectedBackground': p.bluebg,
      'editorSuggestWidget.selectedForeground': p.ink,
      'list.hoverBackground': p.raise,
      'list.focusBackground': p.bluebg,
      focusBorder: p.blue,
      'widget.shadow': '#00000055',
      'diffEditor.insertedTextBackground': p.green + '2a',
      'diffEditor.removedTextBackground': p.red + '2a',
      'diffEditor.insertedLineBackground': p.green + '14',
      'diffEditor.removedLineBackground': p.red + '14',
      'diffEditor.diagonalFill': p.line,
    },
  })
  monaco.editor.setTheme('jarscanner')
}

export { monaco }
