// Fixed loopback ports and dedicated data directories. Never stop an existing service.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net')
const {spawn,execFileSync}=require('node:child_process')
const {randomUUID,randomBytes}=require('node:crypto')
const wait=require('node:timers/promises').setTimeout
const assert=require('node:assert/strict')
const {TEST_DIR:root,JAVA_HOME,REDIS_CLI,REDIS_SERVER,REPLICA_JAR,ANALYTICS_JAR,MONGO_CP}=process.env
const java=path.join(JAVA_HOME,'bin','java')
const cp=fs.readFileSync(path.join(root,'broker.cp'),'utf8').trim()
const children=new Set()
let state={stage:'Ready',events:[]},active=false
function log(stage){
 state.stage=stage
 state.events.unshift({at:new Date().toLocaleTimeString(),stage})
 console.log(stage)
}
function start(name,exe,args,cwd){
 const fd=fs.openSync(path.join(root,name+'.log'),'a')
 const env={...process.env,GATEKEEPER_KAFKA_SERVERS:'127.0.0.1:19492',
  GATEKEEPER_MANAGEMENT_URL:'http://127.0.0.1:18300',GATEKEEPER_ALLOWED_UPSTREAMS:'1=http://127.0.0.1:18303',
  GATEKEEPER_OUTBOX_NAMESPACE:'both',SPRING_DATA_REDIS_URL:'redis://127.0.0.1:19479',
  GATEKEEPER_MONGODB_URI:'mongodb://127.0.0.1:27019/gatekeeper_analytics',
  GATEKEEPER_SPOOL_DIR:path.join(cwd,'spool')}
 if(name!=='gateway')delete env.GATEKEEPER_GATEWAY_PASSWORD
 const p=spawn(exe,args,{env,cwd,stdio:['ignore',fd,fd],windowsHide:true})
 fs.closeSync(fd)
 children.add(p)
 p.once('exit',()=>children.delete(p))
 return p
}
async function stop(p){
 if(!children.has(p))return
 const done=new Promise(resolve=>p.once('exit',resolve))
 p.kill()
 await done
}
async function until(fn,label,seconds=75){
 for(let i=0;i<seconds;i++){
  try{if(await fn())return}catch{}
  await wait(1000)
 }
 throw Error(label+' timeout')
}
function open(port){
 return new Promise(resolve=>{
  const sock=net.connect(port,'127.0.0.1')
  sock.on('connect',()=>{sock.destroy();resolve(true)})
  sock.on('error',()=>resolve(false))
 })
}
const redis=(...args)=>execFileSync(REDIS_CLI,['-p','19479','--raw',...args],{windowsHide:true,encoding:'utf8',timeout:3000}).trim()
const count=ids=>Number(execFileSync(java,['-Xmx64m','-cp',MONGO_CP,'Verify','503',...ids],{windowsHide:true,encoding:'utf8',timeout:10000}).trim())
const options=['-XX:ActiveProcessorCount=2','-XX:+UseSerialGC']
const readiness=async()=> (await fetch('http://127.0.0.1:19410/actuator/health/readiness',{signal:AbortSignal.timeout(3000)})).ok
async function request(){
 const r=await fetch('http://127.0.0.1:18410/edge-tools/catalog',{signal:AbortSignal.timeout(8000)})
 const body=await r.text()
 if(r.status===200)assert.match(body,/blue/)
 if(r.status===503)assert.match(body,/policy unavailable|rate limiting is temporarily unavailable/i)
 return r.status
}
async function run(){
 state={events:[],ids:[],saved:0,failed:0,pending:0,disk:0}
 log('Checking dedicated ports')
 for(const port of [19492,19493,19479,18409,18410,19410])assert(!await open(port),'Port occupied '+port)
 const dir=fs.mkdtempSync(path.join(root,'drill-'))
 const properties=path.join(dir,'broker.properties')
 fs.writeFileSync(properties,fs.readFileSync(path.join(__dirname,'drill.properties'),'utf8'))
 execFileSync(java,[...options,'-Xmx128m','-cp',cp,'kafka.tools.StorageTool','format','-t',randomBytes(16).toString('base64url'),'-c',properties],{cwd:dir,timeout:30000,windowsHide:true})
 const broker=()=>start('kafka',java,[...options,'-Xmx240m','-cp',cp,'kafka.Kafka',properties],dir)
 const cache=()=>start('redis',REDIS_SERVER,['--bind','127.0.0.1','--port','19479','--dir',dir,'--appendonly','yes','--appendfsync','always'],dir)
 const gateway=()=>start('gateway',java,[...options,'-Xmx150m','-jar',REPLICA_JAR,'--server.port=18410','--server.address=127.0.0.1','--management.server.port=19410','--spring.kafka.listener.auto-startup=false','--spring.kafka.admin.auto-create=false'],dir)
 log('Starting isolated Kafka and Redis')
 const kafka=broker(),db=cache()
 await until(()=>open(19492),'Kafka')
 await until(()=>redis('PING')==='PONG','Redis')
 const marker=randomUUID()
 assert.equal(redis('SET','persistence-check',marker),'OK')
 const gw=gateway()
 await until(readiness,'Gateway')
 assert.equal(await request(),200)
 log('Healthy · catalog returned 200')
 await wait(3000)
 await Promise.all([stop(kafka),stop(db)])
 assert(!await open(19492)&&!await open(19479))
 log('Both processes down · sending catalog requests')
 for(let i=0;i<3;i++){
  assert.equal(await request(),503)
  state.failed++
  const spool=path.join(dir,'spool')
  const files=fs.readdirSync(spool,{recursive:true}).filter(x=>x.endsWith('.json'))
  state.ids=files.map(x=>JSON.parse(fs.readFileSync(path.join(spool,x))).eventId)
  state.disk=files.length
 }
 assert.equal(new Set(state.ids).size,3)
 assert(!await readiness())
 log('Readiness down · three 503 events on disk')
 await wait(3500)
 cache()
 await until(()=>redis('GET','persistence-check')===marker,'Redis AOF reload')
 log('Redis restarted · persisted marker verified')
 const key='gk:outbox:v1:both:gateway-access-events'
 await until(()=>{
  const rows=redis('ZRANGE',key,'0','-1')
  state.pending=state.ids.filter(id=>rows.includes(id)).length
  return state.pending===3
 },'Disk replay')
 state.disk=fs.readdirSync(path.join(dir,'spool'),{recursive:true}).filter(x=>x.endsWith('.json')).length
 assert.equal(state.disk,0)
 await until(readiness,'Gateway reconnect')
 assert.equal(await request(),200)
 log('Gateway back to 200 · Kafka still down')
 await wait(3000)
 broker()
 await until(()=>open(19492),'Kafka restart')
 log('Broker restarted · checking MongoDB by ID')
 start('analytics',java,[...options,'-Xmx130m','-jar',ANALYTICS_JAR,'--server.port=18409','--server.address=127.0.0.1'],dir)
 await until(()=>{
  state.pending=Number(redis('ZCARD',key))
  if(!state.pending)state.saved=count(state.ids)
  return state.saved===3
 },'Analytics verification')
 assert.equal(await request(),200)
 await until(()=>redis('ZCARD',key)==='0','Final drain')
 log('Recovered · HTTP 200 and three IDs verified')
}
function launch(){
 active=true
 run().catch(e=>{console.error(e.message);log('Check failed · '+(e.message.endsWith('timeout')?e.message:'inspect the local drill log'))})
 .finally(async()=>{await Promise.all([...children].map(stop));active=false})
}
process.on('exit',()=>children.forEach(p=>p.kill()))
process.on('SIGINT',()=>process.exit())
require('node:http').createServer((req,res)=>{
 res.setHeader('Cache-Control','no-store')
 res.setHeader('X-Frame-Options','DENY')
 if(req.headers.host!=='127.0.0.1:18408'){res.writeHead(403);return res.end()}
 if(req.url==='/'&&req.method==='GET'){
  res.setHeader('Content-Type','text/html; charset=utf-8')
  return res.end(fs.readFileSync(path.join(__dirname,'dual.html')))
 }
 if(req.url==='/run'&&req.method==='POST'&&req.headers.origin==='http://127.0.0.1:18408'&&req.headers['x-drill']==='run'&&!active)launch()
 else if(req.url!=='/state'||req.method!=='GET'){res.writeHead(409);return res.end()}
 res.setHeader('Content-Type','application/json')
 res.end(JSON.stringify({...state,active}))
}).listen(18408,'127.0.0.1',launch)
