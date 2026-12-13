import {useState, type FormEvent} from 'react'
import {Layers} from 'lucide-react'
import {management, type Route} from './model'

export type Session = {token: string; organization: string; gatewayOrigin: string; routes: Route[]}

export function Login({onSignIn, message}: {onSignIn: (s: Session) => void; message: string}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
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
      setBusy(false)
    }
  }
  return <main className="signin"><section className="formbox"><Layers aria-hidden size={24}/>
    <h1>GateKeeper</h1><h2>Tenant sign-in</h2>
    <form onSubmit={submit}>
      <label>Username<input name="username" required autoComplete="username" autoFocus/></label>
      <label>Password<input name="password" required type="password" autoComplete="current-password"/></label>
      {(error || message) && <p role="alert" className="notice">{error || message}</p>}
      <button className="primary" disabled={busy}>{busy ? 'Signing in' : 'Sign in'}</button>
    </form><p className="hint"><a href="/index.html" target="_blank" rel="noopener">Platform administration</a></p></section></main>
}
