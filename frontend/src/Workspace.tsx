import {useRef,useState,type FormEvent} from 'react'
import {ArrowUpRight,Check,Save,Send} from 'lucide-react'
import {Releases} from './Releases'
import {Keys} from './Keys'
import {Empty,Skeleton} from './components'
import {hostname,management,matches,type Entry,type Route} from './model'
import type {Page} from './App'
type Props={page:Page;routes:Route[];setRoutes:(r:Route[])=>void;token:string;logout:()=>void;gatewayOrigin:string;notify:(s:string)=>void;drill:(s:string)=>void;record:(e:Entry)=>void}
export function Workspace({page,routes,setRoutes,token,logout,gatewayOrigin,notify,drill,record}:Props){
 const [busy,wait]=useState(false),[error,fail]=useState(''),[chosen,select]=useState<number[]>([]),[edit,editing]=useState<number|null>(null),[name,rename]=useState(''),[method,verb]=useState('GET'),[path,url]=useState(routes.find(r=>r.active&&!r.pathPattern.includes('*')&&!r.pathPattern.includes('{'))?.pathPattern || '/health'),[body,payload]=useState(''),[headers,changeHeaders]=useState('{}')
 const demo=token.startsWith('demo:')
 const hits=useRef(new Map<string,number[]>())
 function simulate(){
   const route=routes.find(r=>r.active && r.pathPattern===path)
   const now=Date.now()
   const recent=(hits.current.get(path)??[]).filter(t=>now-t<60000)
   const status=!route?404:!route.allowedMethods.includes(method)?405:recent.length>=3?429:200
   if(status===200)hits.current.set(path,recent.concat(now))
   return new Response(JSON.stringify({demo:true,status,path,time:new Date(now).toISOString()}),{
     status,headers:{'X-GateKeeper-Request-Id':crypto.randomUUID(),'Content-Type':'application/json'}})
 }
 async function update(ids:number[],patch:Partial<Route>){
   const original=routes;const pending=routes.map(r=>ids.includes(r.id)?{...r,...patch}:r)
   if(demo){
     if(token==='demo:platform')return fail('Platform preview is read-only. Sign in as admin to edit all routes.')
     setRoutes(pending);editing(null);select([]);notify('Local demo updated');return
   }
   wait(true);setRoutes(pending);fail('');editing(null)
   const results=await Promise.allSettled(pending.filter(r=>ids.includes(r.id)).map(async r=>{return 'active' in patch?management('tenant/routes/'+r.id+'/status',token,'PATCH',{active:r.active}):management('tenant/routes/'+r.id,token,'PUT',r)}))
   const changes=pending.filter(r=>ids.includes(r.id));const resolved=new Map<number,Route>()
   results.forEach((s,i)=>resolved.set(changes[i].id,s.status==='fulfilled'?s.value:original.find(r=>r.id===changes[i].id)!))
   setRoutes(pending.map(r=>resolved.get(r.id)||r));const failures=results.filter(s=>s.status==='rejected')
   if(failures.length)fail(failures.length+' route updates failed. Restored their previous values. Check the connection and retry.')
   notify((results.length-failures.length)+' routes updated');select([]);wait(false)
 }
 async function send(e:FormEvent){e.preventDefault();wait(true);fail('');try{
   if(!new URL('/gateway'+path,location.origin).pathname.startsWith('/gateway/')||!/^\/(?!\/)/.test(path)||path.includes('\\')||path.split(/[/?#]/).includes('..'))throw Error('Enter a gateway path beginning with one slash.')
   const h=JSON.parse(headers);if(!h||typeof h!=='object'||Array.isArray(h)||Object.values(h).some(v=>typeof v!=='string'))throw Error('Headers must be a JSON object with string values.')
   if(body&&method!=='GET'&&!Object.keys(h).some(k=>k.toLowerCase()==='content-type'))h['Content-Type']='application/json'
   const start=performance.now();const res=demo?simulate():await fetch(gatewayOrigin+path,{credentials:'omit',referrerPolicy:'no-referrer',method,headers:h,body:method==='GET'||!body?undefined:body,signal:AbortSignal.timeout(15000),redirect:'manual'});const ttfb=Math.round(performance.now()-start);const text=await res.text()
   const requestId=res.headers.get('X-GateKeeper-Request-Id')
   if(!requestId)throw Error('The gateway request ID is unavailable. Check the gateway origin and CORS configuration.')
   const route=routes.find(r=>matches(r,path.split('?')[0]))
   record({id:requestId,time:Date.now(),method,path,body:method==='GET'?'':body,headers:Object.fromEntries(Object.entries(h as Record<string,string>).filter(([key])=>!["x-api-key","authorization","cookie","proxy-authorization"].includes(key.toLowerCase()))),response:text,responseHeaders:Object.fromEntries(res.headers),service:route?hostname(route.targetBaseUrl):'gateway',ms:Math.round(performance.now()-start),ttfb,status:res.status})
 }catch(e){fail((e as Error).message+' Check the request and try again.')}finally{wait(false)}}
 const feedback=error&&<p className="notice" role="alert">{error}</p>
 if(demo && (page==='Settings'||page==='Releases'))return <section className="formbox"><h2>{token.slice(5)} demo</h2><p>Changes stay in this tab. Releases and API keys require a connected account.</p><p>Send GET /time four times in one minute to simulate HTTP 429.</p><button onClick={logout}>Sign out</button></section>
 if(page==='Releases')return <Releases routes={routes} token={token} setRoutes={setRoutes} notify={notify}/>
 if(page==='Settings')return <section className="formbox"><h2>Management connection</h2><p className="hint">Signed in as a tenant administrator.</p><button disabled={busy} onClick={async()=>{
   wait(true)
   try{await management('auth/logout',token,'POST');logout()}
   catch{fail('Session revocation could not be confirmed. Retry sign out.');wait(false)}
 }}>Sign out</button>{feedback}<Keys routes={routes} token={token}/><h4>Keyboard shortcuts</h4><p><kbd>Ctrl / ⌘ K</kbd> Jump to a destination</p><p><kbd>/</kbd> Find requests　<kbd>P</kbd> Pause　<kbd>T</kbd> Route tester</p></section>
 if(page==='Route tester')return <section className="formbox"><h2>Send gateway request</h2><p className="hint">{demo?'Simulated in this tab. Three requests per minute per route.':'Sends HTTP traffic to the configured gateway.'} Responses appear in the request inspector.</p>{feedback}<form onSubmit={send}><label>Request<div className="row"><select aria-label="Method" value={method} onChange={e=>verb(e.target.value)}>{['GET','POST','PUT','PATCH','DELETE'].map(m=><option key={m}>{m}</option>)}</select><input required aria-label="Gateway path" value={path} onChange={e=>url(e.target.value)}/></div></label><label>Headers · JSON<textarea value={headers} onChange={e=>changeHeaders(e.target.value)}/></label>{method!=='GET'&&<label>Body<textarea value={body} onChange={e=>payload(e.target.value)}/></label>}<button className="primary" disabled={busy}><Send size={14}/>Send request</button>{busy&&<Skeleton/>}</form></section>
 if(page==='Upstreams')return <section>{feedback}<div className="sectionhead"><h2>Upstream services</h2></div>{!routes.length?<Empty text="No upstreams configured" action="Refresh routes" go={async()=>{try{setRoutes(await management("tenant/routes",token))}catch(e){fail((e as Error).message)}}}/>:<div className="scroll"><table><thead><tr><th>Service</th><th>Destination</th><th>Routes</th><th>Traffic</th></tr></thead><tbody>{Array.from(new Set(routes.map(r=>r.targetBaseUrl))).map(s=><tr key={s}><td>{hostname(s)}</td><td>{s}</td><td>{routes.filter(r=>r.targetBaseUrl===s).length}</td><td><button onClick={()=>drill(hostname(s))}>Requests <ArrowUpRight size={13}/></button></td></tr>)}</tbody></table></div>}</section>
 return <section>{feedback}<div className="sectionhead"><h2>Route inventory <em>{routes.length}</em></h2><div className="row"><button disabled={busy||!chosen.length} onClick={()=>update(chosen,{active:true})}>Enable</button><button disabled={busy||!chosen.length} onClick={()=>update(chosen,{active:false})}>Disable</button></div></div><div className="scroll"><table><thead><tr><th><input type="checkbox" aria-label="Select all routes" checked={!!routes.length&&chosen.length===routes.length} onChange={e=>select(e.target.checked?routes.map(r=>r.id):[])}/></th><th>Name</th><th>Path</th><th>Upstream</th><th>Status</th></tr></thead><tbody>{routes.map(r=><tr key={r.id}><td><input aria-label={'Select '+r.name} type="checkbox" checked={chosen.includes(r.id)} onChange={e=>select(e.target.checked?[...chosen,r.id]:chosen.filter(id=>id!==r.id))}/></td><td>{edit===r.id?<form className="row" onSubmit={e=>{e.preventDefault();if(name.trim())update([r.id],{name:name.trim()})}}><input autoFocus aria-label="Route name" required value={name} onChange={e=>rename(e.target.value)} onKeyDown={e=>{if(e.key==='Escape')editing(null)}}/><button aria-label="Save name"><Save size={14}/></button></form>:<button disabled={busy} className="path" title="Edit route name" onClick={()=>{editing(r.id);rename(r.name)}}>{r.name}</button>}</td><td>{r.pathPattern}</td><td>{hostname(r.targetBaseUrl)}</td><td><button disabled={busy} onClick={()=>update([r.id],{active:!r.active})}>{r.active&&<Check size={12}/>} {r.active?'Enabled':'Disabled'}</button></td></tr>)}</tbody></table></div>{!routes.length&&<Empty text="No tenant routes yet" action="Reload routes" go={async()=>{try{setRoutes(await management('tenant/routes',token))}catch(e){fail((e as Error).message)}}}/>}</section>
}
