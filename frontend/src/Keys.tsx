import {useEffect,useState} from 'react'
import {management,type Route} from './model'

type KeyInfo={id:string;route:number;expires:number}

export function Keys({routes,token}:{routes:Route[];token:string}){
  const [keys,setKeys]=useState<KeyInfo[]>([])
  const [route,select]=useState(routes[0]?.id)
  const [busy,setBusy]=useState(true)
  const [error,setError]=useState('')
  const [secret,reveal]=useState('')
  const [revision,refresh]=useState(0)
  useEffect(()=>{
    let active=true
    setBusy(true)
    management('tenant/keys',token).then(rows=>{if(active){setKeys(rows);setError('')}})
      .catch(()=>{if(active)setError('Unable to load keys.')})
      .finally(()=>{if(active)setBusy(false)})
    return ()=>{active=false}
  },[token,revision])

  async function change(id?:string){
    if(id&&!window.confirm('Revoke key '+id.slice(0,8)+' immediately?'))return
    setBusy(true)
    try{
      if(id)await management('tenant/keys/'+id,token,'DELETE')
      else reveal((await management('tenant/keys',token,'POST',{route})).secret)
      refresh(n=>n+1)
    }catch{setBusy(false);setError('Change unconfirmed. Reload the key list before retrying.')}
  }
  return <section className="keyList">
    <h3>Route API keys</h3>
    <p className="hint">Keys expire in 30 days. Issuing a key does not change the gateway’s access policy. Replace a key by issuing its successor before revoking it.</p>
    {routes.length>0&&<div className="row">
      <select aria-label="Key route" value={route} onChange={e=>select(Number(e.target.value))}>
        {routes.map(r=><option key={r.id} value={r.id}>{r.pathPattern}</option>)}
      </select>
      <button disabled={busy||!!secret||!!error} onClick={()=>change()}>Issue key</button>
    </div>}
    {secret&&<section><label>Save this key now. It is shown once.
      <input readOnly value={secret} onFocus={e=>e.target.select()}/></label>
      <button onClick={()=>reveal('')}>Hide key</button></section>}
    {error&&<p role="alert">{error} <button onClick={()=>refresh(n=>n+1)}>Reload</button></p>}
    {!busy&&!error&&!keys.length&&<p>No active keys</p>}
    {keys.map(k=><div className="row" key={k.id}>
      <code>{k.id.slice(0,8)}</code><span>{routes.find(r=>r.id===k.route)?.pathPattern}</span>
      <small>Expires {new Date(k.expires*1000).toLocaleDateString()}</small>
      <button disabled={busy||!!secret} onClick={()=>change(k.id)}>Revoke</button>
    </div>)}
  </section>
}
