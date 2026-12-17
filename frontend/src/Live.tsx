import {useState} from 'react'
import {Layers, ArrowRight, Send, Github, Clock3} from 'lucide-react'
import './live.css'

const endpoint = 'https://gatekeeper-gateway-gskq.onrender.com/time'
type Hit = {time:string, code:number, ms:number, body:string, id:string, remaining:string}

export function Live(){
  const [rows,update]=useState<Hit[]>([])
  const [stage,status]=useState('')
  const [error,fail]=useState('')
  const [selected,select]=useState<Hit>()
  const [job,setJob]=useState<AbortController>()
  async function send(){
    if(job)return
    const controller=new AbortController()
    const signal=controller.signal
    setJob(controller)
    fail('')
    try{
      if(!navigator.onLine)throw Error('Offline. Reconnect and try again.')
      const start=Date.now()
      while(true){
        const elapsed=Math.round((Date.now()-start)/1000)
        status(elapsed ? 'Starting free services · '+elapsed+'s elapsed. This can take several minutes.' : 'Checking gateway readiness')
        const ready=await fetch('/api/readiness',{cache:'no-store',signal:AbortSignal.any([signal,AbortSignal.timeout(13000)])})
          .then(r=>r.status===204).catch(()=>false)
        signal.throwIfAborted()
        if(ready)break
        if(!navigator.onLine || Date.now()-start>300000)throw Error('Gateway unavailable. Try again in a minute.')
        await new Promise<void>(resolve=>{
          const timer=setTimeout(resolve,6500)
          signal.addEventListener('abort',()=>{clearTimeout(timer);resolve()},{once:true})
        })
        signal.throwIfAborted()
      }
      status('Sending GET /time')
      const sent=performance.now()
      const res=await fetch(endpoint,{credentials:'omit',redirect:'error',cache:'no-store',signal:AbortSignal.any([signal,AbortSignal.timeout(20000)])})
      const data=await res.json().catch(()=>null)
      const hit={code:res.status,time:new Date().toLocaleTimeString(),ms:Math.round(performance.now()-sent),
        id:res.headers.get('x-gatekeeper-request-id')||'Unavailable',remaining:res.headers.get('x-ratelimit-remaining')||'—',
        body:data?.utc ? JSON.stringify({utc:data.utc},null,2) : res.status===429?'Rate limited. Retry in one minute.':'Unexpected response. Please retry.'}
      update(old=>[hit,...old].slice(0,20))
      select(hit)
    }catch(e){
      if(!signal.aborted)fail(e instanceof Error && e.name==='Error'?e.message:'Request failed. Check your connection and retry.')
    }finally{setJob(undefined);status('')}
  }
  return <main className="publicLive">
    <header><Layers size={22}/> GateKeeper <small>Public console</small><a href="https://github.com/Shubh-kumar1/gatekeeper-api-gateway"><Github size={16}/> Source</a></header>
    <h1>Live gateway test</h1>
    <p>Send a real request through the Spring Boot gateway. No sign-in required.</p>
    <section>
      <div className="flow"><span>Browser</span><ArrowRight/><strong>GateKeeper</strong><ArrowRight/><span>UTC time API</span></div>
      <div className="call"><b>GET</b><code>/time</code>{job?<button onClick={()=>job.abort()}>Cancel</button>:<button className="primary" onClick={send}><Send size={15}/>{error?'Retry':'Send request'}</button>}</div>
      <p role="status"><Clock3 size={15}/>{stage||error||'Free hosting can take several minutes to wake up. Latency excludes startup.'}</p>
    </section>
    <div className="results">
      <section><h2>Requests <small>This tab · {rows.length}</small></h2>
        <div className="logRow"><span>Time</span><span>Status</span><span>Latency</span></div>
        {!rows.length && <p>Send a request to start the log.</p>}
        {rows.map((r,i)=><button className="logRow" key={i} aria-pressed={selected===r} onClick={()=>select(r)}><span>{r.time}</span><strong>{r.code}</strong><span>{r.ms} ms</span></button>)}
      </section>
      <section><h2>Response</h2><div aria-live="polite">{selected?<><pre>{selected.body}</pre><p>Request ID</p><code>{selected.id}</code><p>Rate limit remaining · {selected.remaining}</p></>:<p>The UTC timestamp and gateway request ID will appear here.</p>}</div></section>
    </div>
    <footer><a href="/">Console sign-in</a> · <a href={endpoint}>Open raw endpoint</a></footer>
  </main>
}
