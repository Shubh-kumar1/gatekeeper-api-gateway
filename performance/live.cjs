// Read-only loopback monitor. Only benchmark summaries and aggregate counters are exposed.
const http=require('node:http'),fs=require('node:fs'),path=require('node:path')
const baseline=fs.readdirSync(path.join(__dirname,"results")).filter(f=>f.endsWith(".json")).sort().map(f=>JSON.parse(fs.readFileSync(path.join(__dirname,"results",f))))
const dir=process.argv[2]
let prev,series=[],online=false
async function sample(){
 try{
  const response=await fetch('http://127.0.0.1:19390/actuator/prometheus',{signal:AbortSignal.timeout(1800)})
  if(!response.ok)throw Error()
  const now={t:Date.now(),success:0,other:0,heap:0}
  for(const line of (await response.text()).split('\n')){
    const n=Number(line.split(' ').at(-1))
    if(line.startsWith('gatekeeper_request_seconds_count{'))now[line.includes('status="200"')?'success':'other']+=n
    if(line.startsWith('jvm_memory_used_bytes{area="heap"'))now.heap+=n
  }
  if(prev&&now.success>=prev.success){
    const sec=(now.t-prev.t)/1000
    series.push({t:now.t,rps:(now.success-prev.success)/sec,other:(now.other-prev.other)/sec,heap:now.heap/1048576})
    series=series.slice(-120)
  }
  prev=now;online=true
 }catch{online=false;prev=null}
 setTimeout(sample,1000)
}
sample()
http.createServer((req,res)=>{
 res.setHeader('Cache-Control','no-store')
 if(req.url==='/'){
  res.setHeader('Content-Type','text/html; charset=utf-8')
  return res.end(fs.readFileSync(path.join(__dirname,'live.html')))
 }
 if(req.url!=='/data'){res.writeHead(404);return res.end()}
 const results=[]
 for(const f of fs.readdirSync(dir).sort()){
   if(!/^\d\d-[a-z0-9-]+\.json$/.test(f))continue
   try{const r=JSON.parse(fs.readFileSync(path.join(dir,f)));if(r.latency)results.push({...r,name:f.split('.')[0]})}catch{}
 }
 let stage='Idle'
 try{stage=fs.readFileSync(path.join(dir,'current.txt'),'utf8').trim()}catch{}
 res.setHeader('Content-Type','application/json')
 res.end(JSON.stringify({online,series,results,stage,baseline}))
}).listen(18400,'127.0.0.1')