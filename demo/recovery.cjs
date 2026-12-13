const assert = require('node:assert/strict')
const {setTimeout: wait} = require('node:timers/promises')
async function run() {
  const port = Number(process.argv[2] || 18088)
  const path = 'http://127.0.0.1:' + port + '/edge-tools/recovery'
  async function send(query, expected) {
    const response = await fetch(path + query, {signal: AbortSignal.timeout(5000)})
    const data = await response.json()
    console.log(response.status, data.message || data.service)
    assert.equal(response.status, expected)
    return data
  }
  await send('', 200)
  for (let i = 0; i < 3; i++) {
    await wait(1600)
    await send('?mode=down', 503)
  }
  await wait(1600)
  assert.equal((await send('', 503)).message, 'Circuit open')
  await wait(15500)
  await send('', 200)
}
run().catch(error => { console.error(error); process.exitCode = 1 })
