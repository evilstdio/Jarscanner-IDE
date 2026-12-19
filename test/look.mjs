                                                                                                   
import { connect } from './drive.mjs'
const app = await connect()
await app.sleep(Number(process.argv[3] ?? 500))
await app.shot(process.argv[2])
console.log(await app.run('document.title + " | " + innerWidth + "x" + innerHeight + " @" + devicePixelRatio'), app.problems)
app.close()
