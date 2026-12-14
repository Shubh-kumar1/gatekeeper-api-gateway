import http from 'k6/http'
import {Counter, Trend} from 'k6/metrics'
const target=Number(__ENV.RPS || 25)
const seconds=Number(__ENV.SECONDS_PER_STAGE || 30)
const mode=__ENV.MODE || 'forward'
const burst=mode==='burst'
if(!['forward','burst','direct','cache'].includes(mode) || !Number.isInteger(target) ||
   (!burst && (target<1 || target>(__ENV.POOL==="1"?3000:2500))) || !Number.isInteger(seconds) || seconds<1 || seconds>1800)
  throw Error('Invalid local test settings')
const url=mode==='direct'?'http://127.0.0.1:18303/products':
  'http://127.0.0.1:'+(__ENV.POOL==='1'?'18500':'18301')+'/edge-tools/'+(mode==='cache'?'bench-cache':'bench')
const ok=new Counter('verified')
const latency=new Trend('round_trip',true)
const cached=new Counter('cache_hits')
const failures=new Counter('failures')
const busy=new Counter('unavailable')
const limited=new Counter('limited')
const workers=Math.min(100,Math.max(10,Math.ceil(target/8)))
export const options={
  scenarios:{traffic:burst?{executor:'per-vu-iterations',vus:500,iterations:1,maxDuration:'20s'}:
    {executor:'constant-arrival-rate',rate:target,timeUnit:'1s',duration:seconds+'s',preAllocatedVUs:workers,maxVUs:Math.max(60,workers),gracefulStop:'6s'}},
  summaryTrendStats:['avg','med','p(95)','p(99)','max'],
  maxRedirects:0
}
export default function(){
  const before=Date.now()
  const r=http.get(url,{timeout:'5s'})
  latency.add(Math.max(Date.now()-before,r.timings.duration))
  const hit=r.headers['X-Gatekeeper-Cache']==='HIT'
  const valid=r.status===200 && r.body && r.body.includes('"release":"blue"') &&
    (mode==='direct'||!!r.headers['X-Gatekeeper-Request-Id']) && (mode==='cache'||!hit)
  ok.add(valid?1:0)
  failures.add(valid?0:1)
  cached.add(hit?1:0)
  limited.add(r.status===429?1:0)
  busy.add(r.status===503?1:0)
}
export function handleSummary(data){
 const count=name=>data.metrics[name]?.values.count||0
 const ms=data.state.testRunDurationMs
 const total=count('http_reqs')
 const r={mode,seconds:ms/1000,target:burst?0:target,total,ok:count('verified'),errors:count('failures'),
   dropped:count('dropped_iterations'),busy:count('unavailable'),limited:count('limited'),hits:count('cache_hits'),
   successfulRps:count('verified')*1000/ms,latency:data.metrics.round_trip?.values,httpDuration:data.metrics.http_req_duration?.values,done:new Date().toISOString()}
 return {stdout:JSON.stringify(r)+'\n',[__ENV.RESULT||'result.json']:JSON.stringify(r)}
}
