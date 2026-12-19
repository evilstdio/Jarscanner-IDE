import type { monaco } from '../monaco'
import type { Settings } from '../settings'

const sizes = { Tight: 1.4, Normal: 1.6, Loose: 1.9 } as Record<string, number>

export const editorOptions = (s: Settings): monaco.editor.IEditorOptions & monaco.editor.IGlobalEditorOptions => ({
  fontSize: s.fontSize,
  fontFamily: s.font.replace(/[;{}]/g, '') || 'monospace',
  lineHeight: Math.round(s.fontSize * (sizes[s.lineSpacing] ?? 1.6)),
  fontLigatures: s.ligatures,
  tabSize: s.tabSize,
  insertSpaces: true,
  detectIndentation: false,
  wordWrap: s.wrap ? 'on' : 'off',
  lineNumbers: s.lineNumbers ? 'on' : 'off',
  renderLineHighlight: s.currentLine ? 'all' : 'none',
  minimap: { enabled: s.minimap, renderCharacters: false },
})

export const fixedOptions: monaco.editor.IStandaloneEditorConstructionOptions = {
  automaticLayout: true,
  contextmenu: false,
  scrollBeyondLastLine: false,
  smoothScrolling: true,
  cursorSmoothCaretAnimation: 'on',
  lineNumbersMinChars: 4,
  lineDecorationsWidth: 14,
  glyphMargin: false,
  folding: true,
  showFoldingControls: 'mouseover',
  padding: { top: 8, bottom: 8 },
  roundedSelection: true,
  overviewRulerBorder: false,
  hideCursorInOverviewRuler: true,
  fixedOverflowWidgets: true,
  links: false,
  wordBasedSuggestions: 'off',
  suggest: { showWords: false, showStatusBar: false },
  stickyScroll: { enabled: true, maxLineCount: 3 },
  guides: { indentation: true, bracketPairs: false },
  bracketPairColorization: { enabled: false },
  scrollbar: { verticalScrollbarSize: 10, horizontalScrollbarSize: 10, useShadows: false },
  unicodeHighlight: { ambiguousCharacters: true, invisibleCharacters: true },
  maxTokenizationLineLength: 5000,
  stopRenderingLineAfter: 20000,
  find: { addExtraSpaceOnTop: false, seedSearchStringFromSelection: 'selection' },
}
