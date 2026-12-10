import {useCallback, useEffect, useRef, useState} from 'react'
import type {Entry} from './model'

type Summary = Pick<Entry, 'id' | 'time' | 'path' | 'method' | 'service' | 'status' | 'ms'>
type Connection = 'Connecting' | 'Gateway live' | 'Feed unavailable'

export function useTraffic() {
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
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      try {
        const response = await fetch('/console-traffic', {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(5000)])
        })
        if (!response.ok) throw Error('Feed unavailable')
        const rows: Summary[] = await response.json()
        if (!Array.isArray(rows)) throw Error('Invalid feed')
        if (controller.signal.aborted) return
        setEntries(rows.map(row => {
          const detail = details.current.get(row.id)
          return detail ? {...detail, service: row.service, time: row.time, ms: row.ms, browserMs: detail.ms} : {
            ...row, headers: {}, responseHeaders: {}, response: '', body: '', ttfb: 0, metadataOnly: true
          }
        }))
        setConnection('Gateway live')
      } catch {
        if (!controller.signal.aborted) setConnection('Feed unavailable')
      } finally {
        if (!controller.signal.aborted) timer = setTimeout(poll, 1000)
      }
    }
    void poll()
    return () => {controller.abort(); clearTimeout(timer)}
  }, [])

  return {entries, connection, record}
}
