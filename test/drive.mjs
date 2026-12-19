                                                                
                                                                                                                                     
import { writeFileSync } from 'node:fs'

export async function connect(port = 9333) {
  let page
  for (let i = 0; i < 60 && !page; i++) {
    page = await fetch(`http://127.0.0.1:${port}/json`).then((r) => r.json()).then((list) => list.find((t) => t.type === 'page'), () => null)
    if (!page) await new Promise((r) => setTimeout(r, 500))
  }
  if (!page) throw new Error('The app is not running with a debugging port')
  const socket = new WebSocket(page.webSocketDebuggerUrl)
  await new Promise((resolve, reject) => ((socket.onopen = resolve), (socket.onerror = reject)))
  let next = 0
  const waiting = new Map()
  const problems = []
  socket.onmessage = ({ data }) => {
    const message = JSON.parse(data)
    if (message.id) waiting.get(message.id)?.(message)
    if (message.method === 'Runtime.exceptionThrown') problems.push(message.params.exceptionDetails.exception?.description ?? message.params.exceptionDetails.text)
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') problems.push(message.params.args.map((a) => a.value ?? a.description).join(' '))
    if (message.method === 'Log.entryAdded' && message.params.entry.level === 'error') problems.push(message.params.entry.text)
  }
  const send = (method, params = {}) =>
    new Promise((resolve, reject) => {
      const id = ++next
      waiting.set(id, (m) => (waiting.delete(id), m.error ? reject(new Error(m.error.message)) : resolve(m.result)))
      socket.send(JSON.stringify({ id, method, params }))
    })
  await send('Runtime.enable')
  await send('Log.enable')
  const run = async (code) => {
    const { result, exceptionDetails } = await send('Runtime.evaluate', { expression: code, awaitPromise: true, returnByValue: true, replMode: true })
    if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text)
    return result.value
  }
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
  const until = async (code, what = code, ms = 15000) => {
    for (let spent = 0; spent < ms; spent += 60) {
      if (await run(`!!(${code})`)) return
      await sleep(60)
    }
    throw new Error(`Never happened: ${what}`)
  }
  const codes = { Enter: 13, Escape: 27, Delete: 46, Backspace: 8, Tab: 9, F2: 113, F12: 123, ArrowDown: 40, ArrowUp: 38, ArrowLeft: 37, ArrowRight: 39, ',': 188, '\\': 220, End: 35, Home: 36 }
  const names = { ',': 'Comma', '\\': 'Backslash' }
                              
  const press = async (keys) => {
    const parts = keys.split('+')
    const key = parts.pop()
    const modifiers = (parts.includes('Alt') ? 1 : 0) | (parts.includes('Ctrl') ? 2 : 0) | (parts.includes('Shift') ? 8 : 0)
    const letter = /^[A-Z]$/.test(key)
    const base = {
      key: letter ? (parts.includes('Shift') ? key : key.toLowerCase()) : key,
      code: names[key] ?? (letter ? `Key${key}` : /^\d$/.test(key) ? `Digit${key}` : key),
      windowsVirtualKeyCode: codes[key] ?? key.charCodeAt(0),
      modifiers,
    }
    await send('Input.dispatchKeyEvent', { type: 'rawKeyDown', ...base })
    if (key === 'Enter') await send('Input.dispatchKeyEvent', { type: 'char', text: '\r', ...base })
    await send('Input.dispatchKeyEvent', { type: 'keyUp', ...base })
    await sleep(60)
  }
  const type = (text) => send('Input.insertText', { text }).then(() => sleep(60))
  const mouse = (kind, x, y, extra = {}) => send('Input.dispatchMouseEvent', { type: kind, x, y, button: 'left', clickCount: 1, ...extra })
  const at = async (selector) => {
    const spot = await run(`(() => { const s = ${JSON.stringify(selector)}; const [css, text] = s.split(' >> '); const e = [...document.querySelectorAll(css)].find((e) => e.offsetParent !== null || getComputedStyle(e).position === 'fixed' ? !text || e.textContent.trim().startsWith(text) : false); if (!e) return null; if (!e.closest('.list')) void e.scrollIntoView({ block: 'nearest' }); const b = e.getBoundingClientRect(); return [b.x + b.width / 2, b.y + b.height / 2] })()`)
    if (!spot) throw new Error(`Not on screen: ${selector}`)
    return spot
  }
                                       
  const click = async (selector, options = {}) => {
    const [x, y] = typeof selector === 'string' ? await at(selector) : selector
    const extra = { button: options.right ? 'right' : 'left', modifiers: options.ctrl ? 2 : 0 }
    await mouse('mouseMoved', x, y, { button: 'none', modifiers: extra.modifiers })
    await mouse('mousePressed', x, y, extra)
    await mouse('mouseReleased', x, y, extra)
    if (options.twice) {
      await mouse('mousePressed', x, y, { ...extra, clickCount: 2 })
      await mouse('mouseReleased', x, y, { ...extra, clickCount: 2 })
    }
    await sleep(80)
  }
  const hover = async (selector) => {
    const [x, y] = typeof selector === 'string' ? await at(selector) : selector
    await mouse('mouseMoved', x, y, { button: 'none' })
    await sleep(80)
  }
  const drag = async (from, to) => {
    const [x, y] = typeof from === 'string' ? await at(from) : from
    await mouse('mouseMoved', x, y, { button: 'none' })
    await mouse('mousePressed', x, y)
    for (let i = 1; i <= 8; i++) await mouse('mouseMoved', x + ((to[0] - x) * i) / 8, y + ((to[1] - y) * i) / 8, { buttons: 1 })
    await mouse('mouseReleased', ...to)
    await sleep(80)
  }
  const shot = async (file) => {
    const { data } = await send('Page.captureScreenshot', { format: 'png' })
    writeFileSync(file, Buffer.from(data, 'base64'))
  }
  return { send, run, until, press, type, click, hover, drag, at, shot, sleep, problems, close: () => socket.close() }
}
