import {useEffect,useState} from 'react'
import {management,type Route} from './model'
import {Skeleton} from './components'

type Live={candidate:string;version:number;stale:boolean;state:Record<string,string>;quota:string;used:string}
type Version={versionNumber:number;configurationSnapshot:string;createdAt:string;changeType:string}
type Props={routes:Route[];token:string;setRoutes:(routes:Route[])=>void;notify:(message:string)=>void}

export function Releases(props:Props){
 const [id,select]=useState(props.routes.find(r=>r.routeId==='catalog')?.id??props.routes[0]?.id)
 const route=props.routes.find(r=>r.id===id)
 if(!route)return <p>Create a route in management to configure releases.</p>
 return <section className="release">
   <label>Route <select value={id} onChange={e=>select(Number(e.target.value))}>
     {props.routes.map(r=><option value={r.id} key={r.id}>{r.pathPattern}</option>)}
   </select></label>
   <Control key={id} {...props} route={route}/>
 </section>
}

function Control({route,routes,setRoutes,token,notify}:Props&{route:Route}){
 const [live,update]=useState<Live>(),[versions,list]=useState<Version[]>([])
 const [draft,setDraft]=useState({revision:'0',weight:0,ttl:0,version:0})
 const [budget,limit]=useState(0),[error,fail]=useState(''),[reload,refresh]=useState(0),[busy,lock]=useState(false)
 const path='tenant/releases/'+route.id
 useEffect(()=>{
   let active=true,first=true,timer:ReturnType<typeof setTimeout>
   async function poll(){
     try{
       const data:Live=await management(path,token)
       const history=first?await management('tenant/route-versions/'+encodeURIComponent(route.routeId),token):null
       if(!active)return
       if(first){
         list(history)
         setDraft({revision:data.state.revision||'0',weight:data.stale?0:Number(data.state.weight||0),ttl:Number(data.state.ttl||0),version:data.version})
         limit(Number(data.quota))
         first=false
       }
       update(data)
     }catch(e){if(active)fail((e as Error).message)}
     if(active)timer=setTimeout(poll,2000)
   }
   void poll()
   return ()=>{active=false;clearTimeout(timer)}
 },[path,route.routeId,token,reload])
 function reset(){update(undefined);fail('');refresh(n=>n+1)}
 async function save(action:()=>Promise<unknown>){
   lock(true)
   try{await action();notify('Configuration saved');reset()}
   catch(e){fail((e as Error).message)}
   finally{lock(false)}
 }
 if(error)return <p role="alert">{error} <button onClick={reset}>Reload configuration</button></p>
 if(!live)return <Skeleton/>
 const s=live.state
 const changed=(s.revision||'0')!==draft.revision||live.version!==draft.version
 const weight=live.stale?0:Number(s.weight||0)
 function apply(w:number){void save(()=>management(path,token,'PUT',{...draft,weight:w}))}
 return <>
 <section className="releaseBox">
 <div className="sectionhead"><h2>Traffic split</h2><code aria-live="polite">{live.stale?'ROUTE CHANGED':s.state||'BLUE'}</code></div>
 <div className="split"><span>Blue {100-weight}%</span><span>Green {weight}%</span></div>
 <div className="meter"><div style={{width:weight+'%'}}/></div>
 <div className="split"><code>{route.targetBaseUrl}</code><code>{live.candidate||'No candidate configured'}</code></div>
 <div className="counts">{['blue','green','errors','hits'].map((key,i)=><div key={key}>{['Blue requests','Green requests','Green failures','Cache hits'][i]}<strong>{s[key]||0}</strong></div>)}</div>
 <p>Three consecutive green failures switch traffic back to blue. Applying a split resets the counters.</p>
 {changed&&<p role="alert">Release changed. <button onClick={reset}>Load active settings</button></p>}
 <fieldset disabled={busy||changed}>
 <label>Green traffic · {draft.weight}%<input type="range" min="0" max="100" disabled={!live.candidate} value={draft.weight} onChange={e=>setDraft({...draft,weight:Number(e.target.value)})}/></label>
 <label>Public GET cache · seconds <input type="number" min="0" max="300" value={draft.ttl} onChange={e=>setDraft({...draft,ttl:Number(e.target.value)})}/></label>
 <div className="row"><button className="primary" onClick={()=>apply(draft.weight)}>Apply split</button>
 <button disabled={!live.candidate} onClick={()=>apply(100)}>Switch to green</button>
 <button onClick={()=>apply(0)}>Return to blue</button></div>
 </fieldset>
 </section>
 <section className="releaseBox"><h2>Tenant quota</h2><p>Across all routes · {live.used} of {Number(live.quota)||'unlimited'} requests this minute</p>
 <label>Requests per minute · 0 disables <input type="number" min="0" max="10000000" value={budget} onChange={e=>limit(Number(e.target.value))}/></label>
 <button disabled={busy} onClick={()=>save(()=>management('tenant/releases/quota',token,'PUT',{limit:budget}))}>Save quota</button></section>
 <section className="releaseBox"><h2>Route versions</h2>
 {versions.map(v=><div className="split" key={v.versionNumber}>
 <code>v{v.versionNumber} · {v.changeType} · {new Date(v.createdAt).toLocaleString()}</code>
 <button disabled={busy||v.versionNumber===live.version} onClick={()=>{
   if(window.confirm('Restore v'+v.versionNumber+' as a new version? Traffic will return to blue.')){
     void save(async()=>{
       const saved=await management('tenant/routes/'+route.id,token,'PUT',JSON.parse(v.configurationSnapshot))
       setRoutes(routes.map(r=>r.id===route.id?saved:r))
     })
   }
 }}>Restore</button></div>)}</section>
 </>
}
