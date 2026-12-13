// Two local upstreams. The failure signal is a local file, never a request parameter.
const http = require('node:http')
const fs = require('node:fs')
for (const [port, release] of [[18303,'blue'],[18304,'green']]) {
  let sequence = 0
  http.createServer((req,res)=>{
    const down = release==='green' && process.env.CATALOG_FAILURE_FILE && fs.existsSync(process.env.CATALOG_FAILURE_FILE)
    res.writeHead(down ? 500 : 200, {'Content-Type':'application/json','X-GateKeeper-Cache':'public'})
    res.end(JSON.stringify({release,sequence:++sequence,available:!down}))
  }).listen(port,'127.0.0.1')
}
