// Loopback only. A 503 exercises GET retries, a 500 counts as a single failure.
require('node:http').createServer((request, response) => {
  const mode = new URL(request.url, 'http://localhost').searchParams.get('mode')
  const status = mode === 'down' ? 503 : mode === 'error' ? 500 : 200
  response.writeHead(status, {'Content-Type':'application/json', 'Cache-Control':'no-store'})
  response.end(JSON.stringify({service:'recovery-lab',status,time:new Date().toISOString()}))
}).listen(18089, '127.0.0.1')
