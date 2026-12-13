import {useEffect, useState} from 'react'

export function History({token,paused}:{token:string;paused:boolean}){
  const [rows,setRows]=useState<{_id:number;count:number}[]>()
  const [error,setError]=useState('')
  const [tick,refresh]=useState(0)
  useEffect(()=>{
    if(paused)return
    const abort=new AbortController()
    let timer:ReturnType<typeof setTimeout>
    async function read(){
      try{
        const res=await fetch('/api/tenant/history',{headers:{Authorization:'Bearer '+token},
          signal:AbortSignal.any([abort.signal,AbortSignal.timeout(5000)])})
        if(res.status===404){setError('disabled');return}
        if(!res.ok)throw Error()
        const data=await res.json()
        if(!Array.isArray(data))throw Error()
        if(!abort.signal.aborted){setRows(data);setError('')}
      }catch{
        if(!abort.signal.aborted)setError('History unavailable')
      }
      if(!abort.signal.aborted)timer=setTimeout(read,15000)
    }
    void read()
    return ()=>{abort.abort();clearTimeout(timer)}
  },[token,paused,tick])
  if(error==='disabled')return null
  return <section className="history"><strong>Stored traffic · 24 h</strong>
    {error?<button onClick={()=>refresh(tick+1)}>{error} · Retry</button>:
      !rows?<span>Reading MongoDB</span>:rows.length?rows.map(r=>
        <code key={r._id}>HTTP {r._id} · {r.count}</code>):<span>Send a request to start history</span>}
  </section>
}
