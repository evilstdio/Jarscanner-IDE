                                                                                    
                                                          
import { spawn } from 'node:child_process'
import { createServer } from 'node:http'
import { readFileSync } from 'node:fs'
import { connect } from './drive.mjs'
const [, , out, java] = process.argv
const app = await connect()
const { run, until, press, type, click, shot, sleep } = app
let failed = 0
const step = async (name, work) => { try { await work(); console.log('ok   ', name) } catch (e) { failed++; console.log('FAIL ', name, '-', String(e.message).slice(0, 300), '| toast:', await run(`document.querySelector('.toast')?.textContent`)); await shot(`${out}/fail-${name.replace(/\W+/g, '-')}.png`); await press('Escape') } }
const open = (path) => run(`import('/src/actions.ts').then(m=>m.openJar(${JSON.stringify(path)})).then(()=>1)`)
const tree = (text) => until(`[...document.querySelectorAll('.tree .row .name')].some(e=>e.textContent.startsWith(${JSON.stringify(text)}))`, `tree shows ${text}`, 40000)
const code = `[...document.querySelectorAll('.content .code .view-lines')].map(e=>e.innerText).join('').replace(/\\u00a0/g,' ')`
await run(`setTimeout(()=>location.reload(),50)`); await sleep(1500); app.problems.length = 0
const server = createServer((q, s) => q.url.endsWith('.jar') ? s.end(readFileSync(`${out}/e2e/ticker.jar`)) : s.end('<html>')).listen(0, '127.0.0.1')
await new Promise((r) => server.once('listening', r))
const base = `http://127.0.0.1:${server.address().port}`
await step('open from a link', async () => {
  await press('Ctrl+Shift+O'); await type(`${base}/page`); await press('Enter')
  await until(`document.querySelector('.toast')?.textContent.includes('web page')`)
  await press('Escape'); await press('Ctrl+Shift+O'); await type(`${base}/ticker.jar`); await press('Enter')
  await tree('Ticker'); await shot(`${out}/s-link.png`)
})
await step('Android file', async () => {
  await open(`${out}/e2e/app.apk`); await tree('classes.dex'); await click('.tree .row >> classes.dex'); await tree('Ticker')
  await click('.tree .row >> Ticker', { twice: true }); await until(`${code}.includes('"before"')`); await shot(`${out}/s-android.png`)
})
await step('running program: view, change, send', async () => {
  const child = spawn(java, ['-cp', `${out}/e2e/c`, 'Ticker']); let said = ''; child.stdout.on('data', (d) => (said = String(d)))
  try {
    await sleep(1200); await press('Escape')
    await click('.rail button[aria-label=Tools]'); await click('.tool-window nav button >> Running')
    await until(`[...document.querySelectorAll('.tool-window .settings-body .row, .tool-window .settings-body .shortcut')].some(e=>e.textContent.includes('Ticker'))`, 'listed', 20000)
    await shot(`${out}/s-programs.png`)
    await run(`[...document.querySelectorAll('.tool-window .settings-body .row, .tool-window .settings-body .shortcut')].find(e=>e.textContent.includes('Ticker')).querySelector('button').click()`)
    await tree('Ticker')
    if (await run(`!!document.querySelector('.tool-window')`)) await click('.tool-window .settings-bar .square:last-child')
    await click('.tree .row >> Ticker', { twice: true }); await until(`${code}.includes('"before"')`, 'code', 20000)
    await run(`import('/src/monaco.ts').then(m=>{const e=m.monaco.editor.getEditors().find(e=>e.getModel()?.getValue().includes('"before"'));e.executeEdits('t',[{range:e.getModel().findMatches('"before"',false,false,true,null,false)[0].range,text:'"after"'}]);return 1})`)
    await sleep(300); await press('Ctrl+B'); await until(`document.querySelector('.toast')?.textContent.includes('Built')`, 'built', 30000)
    await shot(`${out}/s-live.png`)
    await click('header .btn >> Send'); for (let i = 0; i < 40 && !said.includes('after'); i++) await sleep(250)
    if (!said.includes('after')) throw new Error('The program still says ' + said)
  } finally { child.kill() }
})
await step('compare two JARs', async () => {
  void open(`${out}/sample-mod-1.4.0.jar`); await until(`!!document.querySelector('.dialog')`); await click('.dialog .btn >> Don'); await tree('SampleMod')
                                               
  await run(`(()=>{const f=window.fetch;window.fetch=(u,...r)=>decodeURIComponent(String(u)).includes('plugin:dialog|open')?Promise.resolve(new Response(${JSON.stringify(JSON.stringify(`${out}/sample-mod-1.4.0.jar`))},{headers:{'Content-Type':'application/json','Tauri-Response':'ok'}})):f(u,...r)})()`)
  await click('.rail button[aria-label=Tools]'); await click('.tool-window nav button >> Compare')
  await sleep(300); await shot(`${out}/s-compare0.png`)
  await run(`[...document.querySelectorAll('.tool-window .page .btn')].find(e=>/choose|open|pick|jar/i.test(e.textContent)).click()`)
  await until(`document.querySelectorAll('.names-row').length>=4`, 'matches', 20000); await shot(`${out}/s-compare.png`)
  await click('.names-row'); await until(`!!document.querySelector('.page .monaco-diff-editor .view-line')`, 'diff', 20000); await shot(`${out}/s-compare-diff.png`)
})
server.close(); server.closeAllConnections()
console.log(failed ? `${failed} failed` : 'all passed', app.problems); app.close()
