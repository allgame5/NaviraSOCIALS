import { useEffect, useRef, useState } from 'react'
import { startPairing, type PairState } from '../lib/pair.ts'
import type { Stored } from '../lib/store.ts'
import { texts } from '../text.ts'
import { browserLanguage } from '../lib/store.ts'

/** Erster Bildschirm: Code anzeigen, bis die Mod ihn bestätigt. */
export function Pair({ onDone }: { onDone: (stored: Stored) => void }) {
  const [state, setState] = useState<PairState>({ step: 'connecting' })
  const [left, setLeft] = useState(0)
  const total = useRef(1)
  const [round, setRound] = useState(0)
  const stop = useRef<(() => void) | null>(null)
  const t = texts[browserLanguage()]

  useEffect(() => {
    stop.current = startPairing((s) => {
      setState(s)
      if (s.step === 'done') onDone(s.stored)
    })
    return () => stop.current?.()
  }, [onDone, round])

  const until = state.step === 'code' ? state.until : 0
  useEffect(() => {
    if (!until) return
    total.current = Math.max(1, until - Date.now())
    const tick = () => setLeft(Math.max(0, until - Date.now()))
    tick()
    const timer = setInterval(tick, 500)
    return () => clearInterval(timer)
  }, [until])

  const again = (
    <button className="button accent" type="button" onClick={() => setRound((r) => r + 1)}>{t.pair.again}</button>
  )

  return (
    <div className="pair">
      <div className="box glass">
        <img src="/icon.png" alt="" width="52" height="52" style={{ imageRendering: 'pixelated' }} />
        <h1>{t.title}</h1>
        <p className="lead">{t.pair.lead}</p>
        {state.step === 'code' ? (
          <>
            <p dangerouslySetInnerHTML={{ __html: t.pair.how }} />
            <div className="code">{[...state.code].map((c, i) => <span key={i}>{c}</span>)}</div>
            <p className="small muted">{t.pair.check} <span className="check">{state.check}</span></p>
            <div className="bar"><i style={{ width: `${Math.round((left / total.current) * 100)}%` }} /></div>
            <p className="small muted">{t.pair.waiting} {Math.ceil(left / 1000)}s</p>
          </>
        ) : state.step === 'connecting' ? (
          <p className="muted">{t.pair.connecting}</p>
        ) : (
          <div className="stack">
            <p className={state.step === 'failed' ? 'small' : ''}>{t.pair[state.step as 'expired' | 'denied' | 'failed']}</p>
            {again}
          </div>
        )}
        <p className="small muted" style={{ marginTop: 18 }}>{t.pair.note}</p>
      </div>
    </div>
  )
}
