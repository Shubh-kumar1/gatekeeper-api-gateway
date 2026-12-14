const http=require('node:http'),fs=require('node:fs'),path=require('node:path')
const {spawn}=require('node:child_process'),{setTimeout:wait}=require('node:timers/promises')
const {JAVA_HOME,POOL_DIR:dir,POOL_JAR:jar}=process.env
const nodes=[1,2].map(id=>({id,port:18500+id,state:'starting',active:0,total:0,rps:0,previous:0}))
let testing=false;let cursor=0,retries=0,errors=0,rolling=false,events=[],history=[],closed=false
const processes=new Map()
function log(message){
 events.unshift({time:new Date().toLocaleTimeString(),message,errors,retries})
 events=events.slice(0,24)
 console.log(JSON.stringify(events[0]))
}
function start(n){
 const candidate=path.join(dir,'candidate.jar')
 const artifact=rolling&&fs.existsSync(candidate)?candidate:(n.artifact||jar)
 n.artifact=artifact
 const fd=fs.openSync(path.join(dir,n.id+'.log'),'a')
 const p=spawn(path.join(JAVA_HOME,'bin/java.exe'),['-Xmx210m','-XX:ActiveProcessorCount=3',
 '-javaagent:'+process.env.AGENT_JAR,'-jar',artifact,'--server.port='+n.port,'--management.server.port='+(19500+n.id),
 '--server.address=127.0.0.1'],{windowsHide:true,stdio:['ignore',fd,fd],env:{...process.env,
 GATEKEEPER_CONFIGURATION_GROUP:'ha-config-'+n.id,GATEKEEPER_SPOOL_DIR:path.join(dir,'spool'+n.id),
 OTEL_SERVICE_NAME:'gateway-'+n.id}})
 fs.closeSync(fd)
 processes.set(n,p)
 n.state='starting'
 n.pid=p.pid
 p.once('exit',()=>{
  n.state='offline'
  n.pid=null
  log('Gateway '+n.id+' stopped')
  if(!closed)setTimeout(()=>start(n),1800)
 })
}
async function check(n){
 const p=processes.get(n)
 if(n.pid && n.state!=='draining'){
  let ok=false
  try{ok=(await fetch('http://127.0.0.1:'+(19500+n.id)+'/actuator/health/readiness',{signal:AbortSignal.timeout(1200)})).ok}catch{}
  if(n.pid&&p===processes.get(n)&&n.state!=='draining'){
   if(ok&&n.state!=='ready'){n.state='ready';log('Gateway '+n.id+' ready · PID '+n.pid)}
   if(!ok&&n.state==='ready'){n.state='unhealthy';log('Gateway '+n.id+' removed from rotation')}
  }
 }
 setTimeout(()=>check(n),700)
}
const ready=()=>nodes.every(n=>n.state==='ready')
async function roll(){
 rolling=true
 try{
  for(const n of nodes){
   if(!ready())throw Error('Peer unavailable')
   n.state='draining'
   log('Draining gateway '+n.id)
   for(let i=0;i<200&&n.active;i++)await wait(50)
   if(n.active||!nodes.some(x=>x.state==='ready')){
    n.state='starting'
    throw Error('Drain interrupted')
   }
   processes.get(n).kill()
   for(let i=0;i<180&&!ready();i++)await wait(500)
   if(!ready())throw Error('Readiness timeout')
  }
  log('Rolling restart complete')
 }catch(e){log(e.message)}finally{rolling=false}
}
const host='127.0.0.1'
const agent=new http.Agent({keepAlive:true,maxSockets:150})
http.createServer((req,res)=>{
 if(!req.url.startsWith('/edge-tools/')){res.writeHead(404);return res.end()}
 const chunks=[]
 let size=0
 req.on('data',b=>{size+=b.length;if(size<=1048576)chunks.push(b)})
 req.on('end',()=>{
  if(size>1048576){res.writeHead(413);return res.end()}
  function attempt(previous){
   const live=nodes.filter(n=>n!==previous&&n.state==='ready')
   const n=live[cursor++%live.length]
   if(!n){errors++;res.writeHead(503);return res.end()}
   n.active++
   n.total++
   let done=false
   function finish(){
    if(done)return false
    done=true;n.active--;return true
   }
   function fail(){
    if(!finish())return
    if(!previous&&req.method==='GET'&&!res.headersSent&&nodes.some(x=>x!==n&&x.state==='ready')){
     retries++;return attempt(n)
    }
    errors++
    if(res.headersSent)res.destroy()
    else{res.writeHead(502);res.end()}
   }
   const headers={...req.headers,host:host+':18500',connection:'keep-alive'}
   for(const key of ['transfer-encoding','upgrade','forwarded','x-forwarded-for','expect'])delete headers[key]
   headers['content-length']=String(size)
   const proxy=http.request({host,port:n.port,path:req.url,method:req.method,headers,agent},r=>{
    if(done)return r.resume()
    res.writeHead(r.statusCode,{...r.headers,'x-pool-instance':String(n.id)})
    r.on('error',fail)
    r.on('end',()=>{if(finish()&&r.statusCode>=500)errors++})
    r.pipe(res)
   })
   proxy.on('error',fail)
   proxy.setTimeout(6000,()=>proxy.destroy())
   proxy.end(Buffer.concat(chunks))
  }
  attempt()
 })
}).listen(18500,host)
let last=Date.now()
setInterval(()=>{
 const time=Date.now()
 for(const n of nodes){n.rps=Math.round((n.total-n.previous)*1000/(time-last));n.previous=n.total}
 history.push(nodes.map(n=>n.rps));history=history.slice(-90);last=time
},1000)
http.createServer((req,res)=>{
 res.setHeader('Cache-Control','no-store')
 res.setHeader('X-Frame-Options','DENY')
 if(req.headers.host!=='127.0.0.1:18503'){res.writeHead(403);return res.end()}
 if(req.url==='/'){res.setHeader('Content-Type','text/html; charset=utf-8');return res.end(fs.readFileSync(path.join(__dirname,'index.html')))}
 if(req.method==='POST'&&req.headers.origin==='http://127.0.0.1:18503'&&req.headers['x-test']==='local'&&ready()&&!rolling){
  if(req.url==='/crash'){log('Crash requested · '+nodes[0].active+' in flight');processes.get(nodes[0]).kill()}
  if(req.url==='/roll')roll()
  if(req.url==='/traffic'&&!testing){
   testing=true
   const p=spawn(process.execPath,[path.join(__dirname,'traffic.cjs')],{windowsHide:true,stdio:'ignore'})
   p.once('exit',code=>{testing=false;log('Catalog traffic finished · exit '+code)})
  }
 }
 const runs=[]
 for(const f of fs.readdirSync(dir).sort())if(/^\d\d-[\w-]+\.json$/.test(f)){
  try{runs.push({...JSON.parse(fs.readFileSync(path.join(dir,f))),name:f.slice(3,-5)})}catch{}
 }
 let stage='Idle'
 try{stage=fs.readFileSync(path.join(dir,'current.txt'),'utf8').trim()}catch{}
 res.setHeader('Content-Type','application/json')
 res.end(JSON.stringify({nodes:nodes.map(({artifact,...rest})=>rest),events,errors,retries,history,rolling,runs,stage}))
}).listen(18503,host)
process.on('exit',()=>{closed=true;for(const p of processes.values())p.kill()})
process.on('SIGINT',()=>process.exit())
for(const n of nodes){start(n);check(n)}
