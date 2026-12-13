const {spawn,execFileSync}=require('node:child_process')
const fs=require('node:fs'),path=require('node:path'),http=require('node:http')
const wait=require('node:timers/promises').setTimeout
const assert=require('node:assert/strict')
const {JAVA_HOME,REPLICA_JAR,REDIS_CLI,MONGO_CP,TEST_DIR,GATEKEEPER_GATEWAY_PASSWORD}=process.env
assert(JAVA_HOME && REPLICA_JAR && REDIS_CLI && MONGO_CP && TEST_DIR && GATEKEEPER_GATEWAY_PASSWORD)
const java=path.join(JAVA_HOME,'bin','java')
const key='gk:outbox:v1:drill:gateway-access-events'
let state={stage:'Ready',events:[]},active=false,child
function log(stage){
 state.stage=stage
 state.events.unshift({at:new Date().toLocaleTimeString(),stage})
 console.log(stage)
}
const redis=(...args)=>execFileSync(REDIS_CLI,['--raw',...args],{windowsHide:true,encoding:'utf8'}).trim()
const count=ids=>Number(execFileSync(java,['-cp',MONGO_CP,'Verify',...ids],{windowsHide:true,encoding:'utf8',timeout:10000}).trim())
async function stop(){
 if(!child||child.exitCode!==null||child.signalCode)return
 const done=new Promise(resolve=>child.once('exit',resolve))
 child.kill()
 await done
}
async function start(port){
 const fd=fs.openSync(path.join(TEST_DIR,'replica-'+port+'.log'),'a')
 const env={...process.env,GATEKEEPER_KAFKA_SERVERS:'127.0.0.1:'+port,
  GATEKEEPER_MANAGEMENT_URL:'http://127.0.0.1:18300',GATEKEEPER_ALLOWED_UPSTREAMS:'1=http://127.0.0.1:18303',
  GATEKEEPER_OUTBOX_NAMESPACE:'drill',SPRING_DATA_REDIS_URL:'redis://127.0.0.1:6379'}
 child=spawn(java,['-Xmx160m','-XX:ActiveProcessorCount=2','-jar',REPLICA_JAR,
 '--server.port=18401','--server.address=127.0.0.1','--management.server.port=19401',
 '--spring.kafka.admin.auto-create=false','--spring.kafka.listener.auto-startup=false'],
 {env,windowsHide:true,stdio:['ignore',fd,fd]})
 fs.closeSync(fd)
 for(let i=0;i<75;i++){
  assert.equal(child.exitCode,null,'Replica stopped')
  try{if((await fetch('http://127.0.0.1:19401/actuator/health/readiness',{signal:AbortSignal.timeout(1500)})).ok)return}catch{}
  await wait(1000)
 }
 throw Error('Replica readiness timeout')
}
async function run(){
 state={stage:'Starting',events:[],sent:0,pending:0,saved:0,ids:[]}
 for(const port of [18401,19401,19403])await new Promise((resolve,reject)=>{
  const s=require('node:net').createServer()
  s.once('error',reject).listen(port,'127.0.0.1',()=>s.close(resolve))
 })
 if(Number(redis('ZCARD',key))){
  log('Draining the previous run')
  await start(19092)
  for(let i=0;i<45&&Number(redis('ZCARD',key));i++)await wait(1000)
  await stop()
  assert.equal(redis('ZCARD',key),'0')
 }
 log('Starting replica with unreachable Kafka')
 await start(19403)
 for(let i=0;i<6;i++){
  const r=await fetch('http://127.0.0.1:18401/edge-tools/catalog',{signal:AbortSignal.timeout(5000)})
  assert.equal(r.status,200)
  assert.ok((await r.json()).release)
  state.sent++
  state.pending=Number(redis('ZCARD',key))
  await wait(400)
 }
 const rows=redis('ZRANGE',key,'0','-1').split('\n').map(x=>JSON.parse(x))
 assert.equal(rows.length,6)
 assert(rows.every(x=>x.routeId==='catalog'))
 state.ids=rows.map(x=>x.eventId)
 assert.equal(new Set(state.ids).size,6)
 log('Six HTTP 200 responses · broker unreachable')
 await wait(3000)
 const metrics=await (await fetch('http://127.0.0.1:19401/actuator/prometheus')).text()
 assert(Number(metrics.match(/^gatekeeper_outbox_retries_total (\S+)/m)?.[1])>0,'Missing retry evidence')
 await stop()
 state.saved=count(state.ids)
 assert.equal(state.saved,0)
 assert.equal(redis('ZCARD',key),'6')
 log('Replica stopped · all six events survived in Redis')
 await wait(2000)
 log('Restarting with Kafka on port 19092')
 await start(19092)
 for(let i=0;i<40;i++){
  state.pending=Number(redis('ZCARD',key))
  if(!state.pending){
   state.saved=count(state.ids)
   if(state.saved===6)break
  }
  await wait(1000)
 }
 assert.equal(state.pending,0)
 assert.equal(state.saved,6)
 log('Verified · all six IDs found in MongoDB')
}
function launch(){
 active=true
 run().catch(e=>{console.error(e.message);log('Check failed · inspect the local drill log')})
 .finally(async()=>{await stop();active=false})
}
process.on('exit',()=>child?.kill())
process.on('SIGINT',()=>process.exit())
http.createServer((req,res)=>{
 res.setHeader('Cache-Control','no-store')
 res.setHeader('X-Frame-Options','DENY')
 if(req.headers.host!=='127.0.0.1:18406'){res.writeHead(403);return res.end()}
 if(req.url==='/'&&req.method==='GET'){
  res.setHeader('Content-Type','text/html; charset=utf-8')
  return res.end(fs.readFileSync(path.join(__dirname,'index.html')))
 }
 if(req.url==='/run'&&req.method==='POST'&&req.headers.origin==='http://127.0.0.1:18406'&&req.headers['x-drill']==='run'&&!active)launch()
 else if(req.url!=='/state'||req.method!=='GET'){res.writeHead(409);return res.end()}
 res.setHeader('Content-Type','application/json')
 res.end(JSON.stringify({...state,active}))
}).listen(18406,'127.0.0.1',launch)
