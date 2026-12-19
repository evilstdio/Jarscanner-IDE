                                                                              
import { connect } from './drive.mjs'
const app = await connect()
export const check = () => app.run(`(() => {
  const bad = []
  const mid = (b) => b.y + b.height / 2
  const name = (e) => (e.className?.baseVal ?? e.className ?? '').toString().slice(0, 30) + ' "' + e.textContent.trim().slice(0, 24) + '"'
  const seen = (e) => e.offsetParent !== null || e.getClientRects().length
  // Icons, text and badges in one row share a centre line.
  for (const row of document.querySelectorAll('.row, .btn, .tab, .crumbs, .jump, footer button, .head-left, .head-right, .bottom-head, .side-head, .switch, .verdict, .step, .names-row, .page-foot, .button-line, .filter-line, .option, .heading, .fold, .menu button, .shortcut, .palette-input, .settings-search, .search-box:not(.tall), .key-line, .entry, .settings-bar, .toast, h4')) {
    if (!seen(row)) continue
    const box = row.getBoundingClientRect()
    if (!box.height) continue
    for (const child of row.children) {
      if (!seen(child) || ['guide', 'name-error'].some((c) => child.classList.contains(c)) || getComputedStyle(child).position === 'absolute') continue
      const c = child.getBoundingClientRect()
      const off = mid(c) - mid(box)
      if (Math.abs(off) > 1) bad.push('row ' + name(row) + ' > ' + name(child) + ' off ' + off.toFixed(1))
    }
  }
  // Icon buttons hold their icon in the exact middle.
  for (const button of document.querySelectorAll('.rail button, .square, .tools button, .window-buttons button, .search-box button, .tab button')) {
    const icon = button.querySelector('svg')
    if (!icon || !seen(button)) continue
    const a = button.getBoundingClientRect(), b = icon.getBoundingClientRect()
    const dx = b.x + b.width / 2 - a.x - a.width / 2, dy = mid(b) - mid(a)
    if (Math.abs(dx) > .6 || Math.abs(dy) > .6) bad.push('icon ' + (button.ariaLabel ?? name(button)) + ' off ' + dx.toFixed(1) + ',' + dy.toFixed(1))
  }
  const centre = (inner, outer, label) => {
    const i = document.querySelector(inner), o = outer ? document.querySelector(outer) : document.documentElement
    if (!i || !o || !seen(i)) return
    const a = i.getBoundingClientRect(), b = o.getBoundingClientRect()
    const off = a.x + a.width / 2 - b.x - b.width / 2
    if (Math.abs(off) > .6) bad.push(label + ' off ' + off.toFixed(1))
  }
  centre('.jump', null, 'search box in window')
  centre('.head-left img', '.rail', 'mascot above rail')
  centre('.palette', null, 'palette in window')
  centre('.dialog', null, 'dialog in window')
  centre('.settings-bar h1', '.settings-bar', 'settings title')
  centre('.hints dl', '.hints', 'hints')
  centre('.welcome h1', '.welcome', 'welcome')
  // Lines that should continue across panels.
  const line = (list, edge) => { const v = list.map((s) => document.querySelector(s)).filter((e) => e && seen(e)).map((e) => Math.round(e.getBoundingClientRect()[edge])); if (new Set(v).size > 1) bad.push(list + ' ' + edge + ' differ: ' + v) }
  line(['.side:not([hidden]) .side-head', '.tabs', '.results .side-head'], 'bottom')
  line(['.rail', '.side:not([hidden])', '.middle', '.results'], 'top')
  const heads = [...document.querySelectorAll('.columns h3')].map((e) => Math.round(e.getBoundingClientRect().top)); if (new Set(heads).size > 1) bad.push('column headings differ: ' + heads)
  if (document.documentElement.scrollWidth > innerWidth) bad.push('page scrolls sideways')
  const cut = document.querySelector('.head-right').getBoundingClientRect(); const nav = document.querySelector('.head-left nav').getBoundingClientRect(); const jump = document.querySelector('.jump').getBoundingClientRect()
  if (nav.right > jump.left || document.querySelector('.head-right').firstElementChild.getBoundingClientRect().left < jump.right) bad.push('header overlaps')
  return bad
})()`)
const { press, type, click, sleep, send, until } = app
const report = async (state) => { await sleep(350); const bad = await check(); console.log(bad.length ? 'FAIL ' : 'ok   ', state); for (const b of [...new Set(bad)].slice(0, 12)) console.log('       ', b) }
await app.run(`setTimeout(()=>location.reload(),50)`); await sleep(1500); await until(`document.querySelector('.tree .row')`)
await report('start')
await click('.tree .row >> SampleMod', { twice: true }); await until(`document.querySelector('.view-line')`)
await click('.tree .row >> fabric'); await press('Ctrl+J'); await press('Ctrl+2')
await report('everything open')
for (const tab of ['Problems', 'Usages', 'Changes']) { await click('.bottom-head [role=tab] >> ' + tab); await report('bottom: ' + tab) }
await press('Ctrl+Shift+F'); await type('add'); await until(`document.querySelector('.hit')`); await report('search')
await press('Ctrl+Shift+S'); await until(`document.querySelector('.string')`); await report('strings')
await press('Ctrl+P'); await type('mod'); await report('palette'); await press('Escape')
await click('header nav button >> View'); await report('menu'); await press('Escape')
for (const c of ['Commonly', 'Editor', 'Appearance', 'Decompiler', 'Bytecode', 'Scanning', 'Shortcuts', 'About']) { await press('Ctrl+,'); await click('.settings nav button >> ' + c); await report('settings: ' + c) }
await press('Ctrl+,'); await click('.settings nav button >> Decompiler'); await click('.fold'); await report('settings: options open')
await click('.settings-bar .square:last-child').catch(() => {})
await click('.rail button[aria-label=Outline]'); await report('outline')
await click('.rail button[aria-label=Tools]')
for (const c of ['Overview', 'Clean', 'Names', 'Compare', 'Scripts', 'Running']) { await click('.tool-window nav button >> ' + c); await sleep(900); await report('tools: ' + c); if (process.argv[2]) await app.shot(`${process.argv[2]}/a-${c}.png`) }
await click('.tool-window .settings-bar .square:last-child')
await press('Ctrl+Shift+F')
for (const c of ['Names', 'Numbers', 'Code', 'Text']) { await click('.side:not([hidden]) .switch button >> ' + c); await report('search: ' + c) }
await press('Escape'); await click('.rail button')
for (const [w, h] of [[820, 520], [1024, 700], [1920, 1040], [2560, 1400]]) {
  await send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 1, mobile: false }); await report(`window ${w}x${h}`)
  if (process.argv[2]) await app.shot(`${process.argv[2]}/size-${w}.png`)
}
for (const scale of [1.25, 1.5]) { await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 760, deviceScaleFactor: scale, mobile: false }); await report(`display scale ${scale * 100}%`) }
await send('Emulation.clearDeviceMetricsOverride')
for (const density of ['Compact', 'Roomy', 'Normal']) { await click('header nav button >> View'); await app.hover('.menu button >> Layout density'); await click('.menu button >> ' + density); await report('density ' + density) }
console.log(app.problems); app.close()
