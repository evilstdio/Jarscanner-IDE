                                                                    
import { renameSymbol, symbolsHere, toast } from './actions'
import { monaco } from './monaco'
import { get } from './store'
import { localAt, simpleName } from './symbols'

const provider: monaco.languages.RenameProvider = {
  async resolveRenameLocation(model, at) {
    const bytecode = model.getLanguageId() === 'bytecode'
    const word = model.getWordAtPosition(at)
    const refuse = (rejectReason: string) => ({ range: new monaco.Range(at.lineNumber, at.column, at.lineNumber, at.column), text: '', rejectReason })
    if (!word) return refuse('Put the cursor on a name first.')
    const range = new monaco.Range(at.lineNumber, word.startColumn, at.lineNumber, word.endColumn)
    if (!bytecode && localAt(model, at)) return { range, text: word.word }
    const found = await symbolsHere(at)
    if (!found.length) return refuse('This name can’t be renamed.')
    if (found.length > 1) return refuse('Several things have this name here. Rename it where it is declared.')
    const [symbol] = found
    if (symbol.name.startsWith('<')) return refuse('Rename the class to rename its constructors.')
    if (!get().jar?.entries.some((e) => e.path.endsWith('.class') && (e.path === `${symbol.owner}.class` || e.path.endsWith(`/${symbol.owner}.class`)))) return refuse('This belongs to a library or to Java itself.')
    return { range, text: symbol.kind === 'class' ? simpleName(symbol.owner) : symbol.name }
  },
  async provideRenameEdits(model, at, value) {
    const local = model.getLanguageId() === 'bytecode' ? null : localAt(model, at)
    if (local) {
      if (!/^[\p{L}_$][\p{L}\p{N}_$]*$/u.test(value)) return { edits: [], rejectReason: `“${value}” isn’t a valid Java name.` }
      const edits = []
      const name = new RegExp(`(?<![\\w$.])${local.name.replace(/\$/g, '\\$')}(?![\\w$]|\\s*\\()`, 'g')
      for (let line = local.from; line <= local.to; line++) {
        const text = model.getLineContent(line).replace(/"(?:[^"\\]|\\.)*"/g, (s) => ' '.repeat(s.length))
        for (const { index } of text.matchAll(name)) {
          edits.push({ resource: model.uri, versionId: undefined, textEdit: { range: new monaco.Range(line, index + 1, line, index + 1 + local.name.length), text: value } })
        }
      }
      return { edits }
    }
    const [symbol] = await symbolsHere(at)
    const problem = symbol ? await renameSymbol(symbol, value) : 'This name can’t be renamed.'
    if (problem) toast(problem, 'bad')
    return { edits: [] }
  },
}
monaco.languages.registerRenameProvider('java', provider)
monaco.languages.registerRenameProvider('bytecode', provider)
