import {useCallback, useEffect, useRef, useState} from 'react'
import type {Entry} from './model'

type Summary = Pick<Entry, 'id' | 'time' | 'path' | 'method' | 'service' | 'status' | 'ms' | 'release' | 'cache' | 'traceId' | 'circuit' | 'attempts'>
type Connection = 'Demo' | 'Connecting' | 'Live history' | 'Feed unavailable'

export function useTraffic(token: string, logout: (reason: string) => void) {
  const [entries, setEntries] = useState<Entry[]>([])
  const [connection, setConnection] = useState<Connection>('Connecting')
  const details = useRef(new Map<string, Entry>())
  const record = useCallback((entry: Entry) => {
    const cache = details.current
    cache.set(entry.id, entry)
    if (cache.size > 50) cache.delete(cache.keys().next().value!)
    setEntries(previous => [entry, ...previous.filter(row => row.id !== entry.id)].slice(0, 1000))
  }, [])

  useEffect(() => {
    if (token.startsWith('demo:')) { setConnection('Demo'); return }
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      try {
        const response = await fetch('/api/tenant/traffic', {
          cache: 'no-store', headers: {Authorization: 'Bearer ' + token},
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(5000)])
        })
        if (response.status === 401 || response.status === 403) {
          if (!controller.signal.aborted) logout('Your session ended. Sign in again.')
          return
        }
        if (!response.ok) throw Error('Feed unavailable')
        const rows: Summary[] = await response.json()
        if (!Array.isArray(rows)) throw Error('Invalid feed')
        if (controller.signal.aborted) return
        setEntries(rows.map(row => {
          const detail = details.current.get(row.id)
          return detail ? {...detail, release: row.release, cache: row.cache, traceId: row.traceId, circuit: row.circuit, attempts: row.attempts, service: row.service, time: row.time, ms: row.ms, browserMs: detail.ms} : {
            ...row, headers: {}, responseHeaders: {}, response: '', body: '', ttfb: 0, metadataOnly: true
          }
        }))
        setConnection('Live history')
      } catch {
        if (!controller.signal.aborted) setConnection('Feed unavailable')
      } finally {
        if (!controller.signal.aborted) timer = setTimeout(poll, 1000)
      }
    }
    void poll()
    return () => {controller.abort(); clearTimeout(timer)}
  }, [token, logout])

  return {entries, connection, record}
}
