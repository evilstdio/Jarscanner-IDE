                                                                                               
                                                                                
import { connect } from './drive.mjs'
const { run, until, click, press, sleep, problems } = await connect()

await until(`!!document.querySelector('.tree .row')`)
if (process.argv.includes('--reload')) {
                                                          
  await run(`setTimeout(()=>location.reload(),50)`)
  await sleep(1500)
  await until(`!!document.querySelector('.tree .row')`)
}
if (!(await run(`[...document.querySelectorAll('.tab.on .name')].some(e=>e.textContent==='SampleMod.java')`))) await click('.tree .row >> SampleMod')
await until(`document.querySelector('.view-lines')?.textContent.includes('MOD_ID')`)
await sleep(600)
let failed = 0
const lines = await run(`[...document.querySelector('.code .view-lines').children].map(e=>[e.getBoundingClientRect().x+60,e.getBoundingClientRect().y+9,e.textContent.length]).filter(l=>l[2]>25).slice(0,8)`)
for (const [x, y, length] of lines) {
  await click([x, y])
  await press('End')
  for (let i = 0; i < 3; i++) {
    await sleep(200)
    const off = await run(`(()=>{
      const line=[...document.querySelector('.code .view-lines').children].find(e=>{const b=e.getBoundingClientRect();return b.y<=${y}&&b.bottom>${y}})
      const walk=document.createTreeWalker(line,NodeFilter.SHOW_TEXT);let left=line.textContent.length-${i},spot
      while(walk.nextNode()){const n=walk.currentNode;if(left<=n.length){const r=document.createRange();r.setStart(n,left-1);r.setEnd(n,left);spot=r.getBoundingClientRect().right;break}left-=n.length}
      const bar=document.querySelector('.code .cursor').getBoundingClientRect();return bar.x+bar.width/2-spot})()`)
    if (Math.abs(off) > 1) {
      failed++
      console.log(`FAIL  line of ${length}, ${i} from the end: cursor is ${off.toFixed(1)}px off`)
    }
    await press('ArrowLeft')
  }
}
console.log(`${await run(`getComputedStyle(document.querySelector('.code .view-line')).fontSize`)}: ${lines.length} lines checked, ${failed} wrong, errors: ${problems.length}`)
process.exit(failed || !lines.length ? 1 : 0)
