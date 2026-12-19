                                                                                                                 
import { connect } from './drive.mjs'
const out = process.argv[2]
const app = await connect()
const { run, until, press, type, click, shot, sleep } = app
const call = (name, args = {}) => run(`await window.__TAURI_INTERNALS__.invoke(${JSON.stringify(name)}, ${JSON.stringify(args)}).then((v)=>({ok:v}),(e)=>({error:String(e)}))`)
await call('forget_key'); await run(`setTimeout(()=>location.reload(),50)`); await sleep(1500)
await until(`document.querySelector('.tree .row')`, 'JAR opens', 60000)
await press('Ctrl+Enter')
await until(`document.querySelector('#api-key')`)
await click('#api-key'); await type('wrong'); await press('Enter')
await until(`document.querySelector('.settings .bad')?.textContent.includes("isn't valid")`)
await run(`document.querySelector('#api-key').select()`)
await type('stand-in-key'); await press('Enter')
await until(`document.querySelector('.settings')?.textContent.includes('pro') || document.querySelector('.settings')?.textContent.includes('scans')`)
await sleep(300); await shot(`${out}/key-added.png`)
await press('Escape')
await press('Ctrl+Enter')
await until(`document.querySelector('.dialog')`); await shot(`${out}/ask.png`)
await click('.dialog .main')
await until(`document.querySelector('.verdict')`, 'verdict', 60000)
await sleep(300)
await click('.finding-head'); await sleep(100)
await shot(`${out}/scan1.png`)
await click('.finding-body .link')
await until(`document.querySelectorAll('.line-bad,.line-warn').length>0`, 'marked lines')
await sleep(400)
await shot(`${out}/scan2.png`)
console.log('scan ok')
console.log('overwrite original:', (await call('save_copy', { path: out + '/odd.jar', dropSignatures: false })).error)
console.log('save copy:', JSON.stringify(await call('save_copy', { path: out + '/odd-patched.jar', dropSignatures: false })).slice(0, 90))
                                   
await click('.view-line'); await press('End'); await type(' // x'); await sleep(500)
await click('.window-buttons .close')
await until(`document.querySelector('.dialog')`)
await shot(`${out}/leave.png`)
await click('.dialog .btn >> Cancel')
await call('forget_key')
               
const big = process.argv[3]
if (big) {
  const t = Date.now(); const jar = await call('open_jar', { path: big })
  console.log('large JAR:', jar.ok?.entries.length ?? jar.error, 'files in', Date.now() - t, 'ms')
  const a = Date.now(); const hits = await call('strings'); console.log('strings', hits.ok?.length ?? hits.error, Date.now() - a, 'ms')
}
console.log(app.problems); app.close()
