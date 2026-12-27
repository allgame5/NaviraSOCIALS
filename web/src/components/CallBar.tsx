import { useEffect, useState } from 'react'
import type { Client } from '../lib/client.ts'
import { fill, type Texts } from '../text.ts'
import { Head, Icon } from './Icon.tsx'

const clock = (ms: number): string => {
  const s = Math.floor(ms / 1000)
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

/** Leiste über allem, solange ein Anruf läuft. */
export function CallBar({ client, t }: { client: Client; t: Texts }) {
  const call = client.call
  const [, tick] = useState(0)
  useEffect(() => {
    if (call?.state !== 'live') return
    const timer = setInterval(() => tick((n) => n + 1), 1000)
    return () => clearInterval(timer)
  }, [call?.state])
  if (!call) return null
  const friend = client.friend(call.peer)
  const name = friend?.name ?? ''
  return (
    <div className="callbar">
      {friend && <Head id={friend.id} />}
      <div className="grow">
        <b>{call.state === 'incoming' ? fill(t.call.incoming, name) : name}</b>
        <div className={call.state === 'live' ? 'small' : 'small ring'}>
          {call.state === 'live' ? clock(Date.now() - call.since) : call.state === 'ringing' ? t.call.ringing : t.call.connecting}
        </div>
      </div>
      {call.state === 'incoming' && (
        <button className="button" type="button" onClick={() => void client.acceptCall()}>
          <Icon name="phone" />{t.call.accept}
        </button>
      )}
      {call.state === 'live' && (
        <button className="button" type="button" onClick={() => client.toggleMute()} aria-pressed={client.muted}>
          <Icon name={client.muted ? 'mic_off' : 'mic'} />{client.muted ? t.call.unmute : t.call.mute}
        </button>
      )}
      <button className="button hang" type="button" onClick={() => client.hangUp()}>
        <Icon name="hangup" />{call.state === 'incoming' ? t.call.decline : t.call.hangUp}
      </button>
    </div>
  )
}
