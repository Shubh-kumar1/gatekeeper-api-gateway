import {useState, type FormEvent} from 'react'
import {Layers} from 'lucide-react'
import {management, type Route} from './model'

export type Session = {token: string; organization: string; gatewayOrigin: string; routes: Route[]}

export function Login({onSignIn, message}: {onSignIn: (s: Session) => void; message: string}) {
  const [starting, setStarting] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      const username = String(fields.get('username')).trim().toLowerCase()
      const role = ['tenant','platform','admin'].find(name => name === username)
      if (role) {
        if (fields.get('password') !== role[0].toUpperCase()+role.slice(1)+'123') {
          throw Error('Incorrect demo password. Check capitalization under Demo accounts.')
        }
        const paths = ['/time','/v2/payments/charge','/auth/session']
        onSignIn({token:'demo:'+role,organization:role+' demo',gatewayOrigin:'https://gateway.invalid',
          routes:paths.slice(0,role === 'tenant'?1:3).map((pathPattern,index)=>({
            id:index+1,routeId:String(index+1),name:['Clock','Payments','Sessions'][index],
            pathPattern,targetBaseUrl:['https://clock.invalid','https://payments.invalid','https://auth.invalid'][index],
            active:true,allowedMethods:[index===0?'GET':'POST'],requestsPerMinute:3
          }))})
        return
      }
      if (location.hostname === 'gatekeeper-api-gateway.vercel.app') {
        setStarting(true)
        const deadline = Date.now()+300000
        while (true) {
          const ready = await fetch('/api/readiness',{cache:'no-store',signal:AbortSignal.timeout(15000)})
            .then(response=>response.status===204).catch(()=>false)
          if (ready) break
          if (Date.now()>=deadline) throw Error('Services are still starting. Please retry sign-in.')
          await new Promise(resolve=>setTimeout(resolve, 5000))
        }
        setStarting(false)
      }
      const login = await management('auth/login', '', 'POST', Object.fromEntries(fields))
      if (login.role !== 'TENANT_ADMIN') throw Error('This console requires a tenant administrator account.')
      const [settings, routes] = await Promise.all([
        management('tenant/console', login.token), management('tenant/routes', login.token)
      ])
      const origin = new URL(settings.gatewayOrigin)
      if (!['http:', 'https:'].includes(origin.protocol) || origin.origin === location.origin) {
        throw Error('Configure a separate HTTP origin for the public gateway.')
      }
      onSignIn({token: login.token, organization: settings.organization, gatewayOrigin: origin.origin, routes})
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Sign-in failed')
    } finally {
      setStarting(false)
      setBusy(false)
    }
  }
  return <main className="signin"><section className="formbox"><Layers aria-hidden size={24}/>
    <h1>GateKeeper</h1><a className="tryLive" href="/?live">Try the live gateway · No login required →</a><h2>Console sign-in</h2>
    <form onSubmit={submit}>
      <label>Username<input name="username" required autoComplete="username" autoFocus/></label>
      <label>Password<input name="password" required type="password" autoComplete="current-password"/></label>
      {(error || message) && <p role="alert" className="notice">{error || message}</p>}
      {starting && <p role="status">Starting free Render services. This can take several minutes.</p>}
      <button className="primary" disabled={busy}>{busy ? 'Signing in' : 'Sign in'}</button>
    </form><details className="hint"><summary>Demo accounts</summary><p>Browser only. Changes reset on sign-out.</p><code>tenant / Tenant123<br/>platform / Platform123<br/>admin / Admin123</code></details></section></main>
}

