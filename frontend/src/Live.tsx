import {useEffect,useState} from 'react'
import {Layers, ArrowRight, Send, Github, Clock3} from 'lucide-react'
import './live.css'

const spring='https://gatekeeper-gateway-gskq.onrender.com/time'
type Via='Vercel'|'Spring Boot'
type Hit={via:Via,time:string,code:number,ms:number,body:string,id:string,metric:string}

async function request(via:Via,signal:AbortSignal):Promise<Hit>{
  const java=via==='Spring Boot'
  const sent=performance.now()
  const res=await fetch(java?spring:'/api/live/time',{
    credentials:'omit',redirect:'error',cache:'no-store',
    signal:AbortSignal.any([signal,AbortSignal.timeout(java?20000:9000)])
  })
  const data=await res.json().catch(()=>null)
  const ms=Math.round(performance.now()-sent)
  const id=res.headers.get(java?'x-gatekeeper-request-id':'x-request-id')||'Unavailable'
  const metric=java?'Rate limit remaining · '+(res.headers.get('x-ratelimit-remaining')||'—'):
    'Upstream time · '+(res.headers.get('x-upstream-ms')||'—')+' ms'
  const body=data?.utc ? JSON.stringify({utc:data.utc},null,2) :
    res.status===429?'Rate limited. Retry in one minute.':'Unexpected response. Please retry.'
  return {via,time:new Date().toLocaleTimeString(),code:res.status,ms,id,metric,body}
}

export function Live(){
  const [rows,update]=useState<Hit[]>([])
  const [state,setState]=useState<'starting'|'ready'|'unavailable'>('starting')
  const [busy,setBusy]=useState(false)
  const [error,fail]=useState('')
  const [selected,select]=useState<Hit>()
  const [attempt,retry]=useState(0)
  function record(hit:Hit){
    update(old=>[hit,...old].slice(0,20))
    select(hit)
  }
  async function send(via:Via,signal:AbortSignal){
    setBusy(true)
    fail('')
    try{record(await request(via,signal))}
    catch{if(!signal.aborted)fail(via+' request failed. Check your connection and retry.')}
    finally{if(!signal.aborted)setBusy(false)}
  }
  useEffect(()=>{
    const controller=new AbortController()
    const signal=controller.signal
    if(!attempt)void send('Vercel',signal)
    const deadline=Date.now()+300000
    let timer:number
    async function warm(){
      if(signal.aborted)return
      if(Date.now()>deadline || !navigator.onLine){setState('unavailable');return}
      const ready=await fetch('/api/readiness',{cache:'no-store',signal:AbortSignal.any([signal,AbortSignal.timeout(13000)])})
        .then(r=>r.status===204).catch(()=>false)
      if(signal.aborted)return
      if(!ready){timer=window.setTimeout(warm,3000);return}
      try{
        const hit=await request('Spring Boot',signal)
        record(hit)
        setState(hit.code===200||hit.code===429?'ready':'unavailable')
      }catch{if(!signal.aborted)setState('unavailable')}
    }
    void warm()
    return ()=>{controller.abort();window.clearTimeout(timer)}
  },[attempt])
  const via=state==='ready'?'Spring Boot':'Vercel'
  return <main className="publicLive">
    <header><Layers size={22}/> GateKeeper <small>Public console</small><a href="https://github.com/Shubh-kumar1/gatekeeper-api-gateway"><Github size={16}/> Source</a></header>
    <h1>Live gateway test</h1>
    <p>Compare two paths to the same UTC API. Each row is a real request from this tab.</p>
    <section>
      <div className="flow"><span>Browser</span><ArrowRight/><strong>{via==='Vercel'?'Vercel proxy':'Spring Boot'}</strong><ArrowRight/><span>UTC API</span></div>
      <div className="call"><b>GET</b><code>{via==='Vercel'?'/api/live/time':'/time'}</code>
        <button className="primary" disabled={busy} onClick={()=>send(via,new AbortController().signal)}><Send size={15}/>{busy?'Sending':error?'Retry':'Send request'}</button></div>
      <p role="status"><Clock3 size={15}/>{state==='starting'?'Spring Boot is waking up. Its test will run automatically.':state==='ready'?'Spring Boot is ready. New requests use the Java gateway.':'Spring Boot unavailable. The Vercel proxy is still selectable.'}
        {state==='unavailable'&&<button onClick={()=>{setState('starting');retry(n=>n+1)}}>Retry Spring Boot</button>}</p>
      {error&&<p role="alert">{error}</p>}
    </section>
    <div className="results">
      <section><h2>Requests <small>This tab · {rows.length}</small></h2>
        <div className="logRow"><span>Path</span><span>Status</span><span>Latency</span></div>
        {!rows.length&&<p>{busy?'Contacting the Vercel proxy…':'No responses yet.'}</p>}
        {rows.map((r,i)=><button className="logRow" key={i} aria-pressed={selected===r} onClick={()=>select(r)}><span>{r.via}</span><strong>{r.code}</strong><span>{r.ms} ms</span></button>)}
      </section>
      <section><h2>Response <small>{selected?.via}</small></h2><div aria-live="polite">{selected?<><pre>{selected.body}</pre><p>{selected.time} · {selected.metric}</p><p>Request ID</p><code>{selected.id}</code></>:<p>Waiting for the first response.</p>}</div></section>
    </div>
    <footer><a href="/">Console sign-in</a> · <a href={spring}>Open Spring Boot endpoint</a></footer>
  </main>
}
