/**
 * Kopplung mit der Mod: Diese Seite zeigt einen Code, der in der Mod eingetippt wird.
 * Die Mod schickt daraufhin ihren Schlüssel, verpackt für genau diesen Browser.
 */
import { b64, importSecret, newKeyPair, rawKey, Vault } from './crypto.ts'
import { browserLanguage, save, type Stored } from './store.ts'

export type PairState =
  | { step: 'connecting' }
  | { step: 'code'; code: string; check: string; until: number }
  | { step: 'expired' }
  | { step: 'denied' }
  | { step: 'failed' }
  | { step: 'done'; stored: Stored }

/** Ein Name, an dem man das Gerät in der Mod wiedererkennt. */
export function deviceName(): string {
  const agent = navigator.userAgent
  const browser = /Firefox\/\d/.test(agent) ? 'Firefox'
    : /Edg\/\d/.test(agent) ? 'Edge'
    : /OPR\/\d/.test(agent) ? 'Opera'
    : /Chrome\/\d/.test(agent) ? 'Chrome'
    : /Safari\/\d/.test(agent) ? 'Safari'
    : 'Browser'
  const system = /Windows/.test(agent) ? 'Windows'
    : /Android/.test(agent) ? 'Android'
    : /iPhone|iPad/.test(agent) ? 'iOS'
    : /Mac OS X/.test(agent) ? 'macOS'
    : /Linux/.test(agent) ? 'Linux'
    : ''
  return system ? `${browser} auf ${system}` : browser
}

/** Baut die Verbindung auf und meldet jeden Schritt. Das Ergebnis beendet die Kopplung. */
export function startPairing(onState: (state: PairState) => void): () => void {
  let closed = false
  const url = new URL('/ws', location.href)
  url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
  const ws = new WebSocket(url)
  const keys = newKeyPair()
  onState({ step: 'connecting' })

  ws.onmessage = async (e) => {
    const o = JSON.parse(String(e.data)) as Record<string, string | number>
    if (o['t'] === 'hello') {
      const pair = await keys
      ws.send(JSON.stringify({ t: 'pair.start', pub: b64(await rawKey(pair.publicKey)), name: deviceName() }))
      return
    }
    if (o['t'] === 'pair.code') {
      onState({ step: 'code', code: String(o['code']), check: String(o['check']), until: Date.now() + Number(o['seconds']) * 1000 })
      return
    }
    if (o['t'] === 'pair.expired') return onState({ step: 'expired' })
    if (o['t'] === 'pair.denied') return onState({ step: 'denied' })
    if (o['t'] === 'pair.ok') {
      try {
        const pair = await keys
        const me = o['me'] as unknown as { id: string; name: string }
        const got = await Vault.openHandover(pair.privateKey, String(o['eph']), b64(await rawKey(pair.publicKey)), String(o['box']))
        const stored: Stored = {
          token: String(o['token']),
          id: me.id,
          name: me.name,
          publicKey: got.publicKey,
          // Ab jetzt nicht mehr auslesbar: Der Schlüssel verlässt diesen Browser nicht wieder.
          secret: await importSecret(got.secret, false),
          trusted: got.trusted,
          accent: 'navira',
          language: browserLanguage(),
          volume: 1,
        }
        got.secret.fill(0)
        await save(stored)
        closed = true
        ws.close()
        onState({ step: 'done', stored })
      } catch {
        onState({ step: 'failed' })
      }
    }
  }
  ws.onclose = () => { if (!closed) onState({ step: 'failed' }) }
  ws.onerror = () => {}

  return () => {
    closed = true
    ws.close()
  }
}
