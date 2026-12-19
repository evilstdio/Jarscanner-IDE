import type { monaco } from '../monaco'

let editor: monaco.editor.IStandaloneCodeEditor | null = null
                                               
export const currentEditor = () => editor

                                                                                                    
let place: 'code' | 'tree' | '' = ''
export const lastPlace = () => place
document.addEventListener('focusin', ({ target }) => {
  const at = target as HTMLElement
  if (at.closest('.menu, .palette, header')) return
  place = at.closest('.content .monaco-editor') ? 'code' : at.closest('.list.tree') ? 'tree' : ''
})
export const setCurrentEditor = (value: typeof editor) => void (editor = value)
