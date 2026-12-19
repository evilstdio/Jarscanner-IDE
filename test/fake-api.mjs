                                                                                                                                                     
import { createServer } from 'node:http'
import { createRequire } from 'node:module'
import { resolve } from 'node:path'
const root = resolve(process.argv[2])
const { build } = createRequire(`${root}/package.json`)('esbuild')
const out = await build({ stdin: { contents: 'export { scanArtifact } from "./shared/scanner";', resolveDir: root }, bundle: true, format: 'esm', platform: 'node', write: false, logLevel: 'error' })
const { scanArtifact } = await import(`data:text/javascript;base64,${Buffer.from(out.outputFiles[0].text).toString('base64')}`)
let used = 12
const usage = () => ({ scans_used: used, scans_limit: 5000, scans_remaining: 5000 - used })
createServer(async (request, response) => {
  const send = (code, body) => response.writeHead(code, { 'content-type': 'application/json' }).end(JSON.stringify(body))
  if (request.headers.authorization !== 'Bearer stand-in-key') return send(401, { error: { message: 'Invalid API key' } })
  if (request.url === '/v1/account') return send(200, { plan: 'pro', usage: usage() })
  const parts = []
  for await (const part of request) parts.push(part)
  used++
  const report = await scanArtifact(new Uint8Array(Buffer.concat(parts)), request.headers['x-filename'], { maxUploadBytes: 5e7, maxExpandedBytes: 2e8, maxArchiveEntries: 20000 })
                                                                                         
  if (request.headers['x-filename'] === 'odd.jar') {
    report.verdict = 'malicious'
    report.findings.push(
      { code: 'test.shell', category: 'execution', severity: 'high', title: 'Starts a command shell', description: 'The class runs cmd.exe with its own arguments.', file: 'demo/Odd.class', evidence: 'cmd.exe' },
      { code: 'test.loader', category: 'loader', severity: 'medium', title: 'Defines classes from bytes while running', description: 'Code can be loaded that isn’t visible in the JAR.', file: 'demo/Odd.class', evidence: 'defineClass' },
      { code: 'test.info', category: 'metadata', severity: 'info', title: 'Built for Java 17', file: 'demo/Odd.class' },
    )
  }
  send(200, { ...report, usage: usage() })
}).listen(1431, '127.0.0.1', () => console.log('listening'))
