import { useEffect, useState } from 'react'
import type { Client } from '../lib/client.ts'
import { save, forget, type Stored } from '../lib/store.ts'
import type { Texts } from '../text.ts'
import { Icon } from './Icon.tsx'

const ACCENTS = ['navira', 'violet', 'pink', 'coral', 'green']
const COLORS: Record<string, string> = {
  navira: '#3d7dfa', violet: '#6d5dfc', pink: '#e8458b', coral: '#ff8a5b', green: '#2fd183',
}

export function Settings({ client, stored, t, onChange, onSignOut }: {
  client: Client
  stored: Stored
  t: Texts
  onChange: (stored: Stored) => void
  onSignOut: () => void
}) {
  const [mics, setMics] = useState<MediaDeviceInfo[]>([])
  const [sure, setSure] = useState(false)

  useEffect(() => {
    navigator.mediaDevices?.enumerateDevices()
      .then((all) => setMics(all.filter((d) => d.kind === 'audioinput' && d.deviceId)))
      .catch(() => {})
  }, [])

  const set = (patch: Partial<Stored>): void => {
    const next = { ...stored, ...patch }
    onChange(next)
    void save(next)
  }

  return (
    <div className="sheet">
      <section>
        <h2>{t.settings.general}</h2>
        <div className="card between">
          <span>{t.settings.color}</span>
          <div className="wrap">
            {ACCENTS.map((a) => (
              <button key={a} className="swatch" type="button" aria-label={a} aria-pressed={stored.accent === a}
                style={{ background: COLORS[a] }} onClick={() => set({ accent: a })} />
            ))}
          </div>
        </div>
        <div className="card between">
          <span>{t.settings.language}</span>
          <select className="field" style={{ width: 'auto' }} value={stored.language}
            onChange={(e) => set({ language: e.target.value as 'de' | 'en' })}>
            <option value="de">Deutsch</option>
            <option value="en">English</option>
          </select>
        </div>
      </section>

      <section>
        <h2>{t.settings.voice}</h2>
        <div className="card between">
          <span>{t.settings.mic}</span>
          <select className="field" style={{ width: 'auto', maxWidth: '60%' }} value={stored.microphone ?? ''}
            onChange={(e) => set({ microphone: e.target.value || undefined })}>
            <option value="">{t.settings.micDefault}</option>
            {mics.map((m) => <option key={m.deviceId} value={m.deviceId}>{m.label || m.deviceId.slice(0, 8)}</option>)}
          </select>
        </div>
        <div className="card between">
          <span>{t.settings.volume}</span>
          <input type="range" min={0} max={100} value={Math.round(stored.volume * 100)}
            onChange={(e) => { const v = Number(e.target.value) / 100; client.voice.setVolume(v); set({ volume: v }) }} />
        </div>
      </section>

      <section>
        <h2>{t.settings.devices}</h2>
        {client.devices.map((d) => (
          <div className="card between" key={d.id}>
            <span className="row" style={{ padding: 0 }}>
              <Icon name="laptop" />
              <span className="texts">
                <span className="name">{d.name}</span>
                {d.here && <span className="under">{t.settings.thisDevice}</span>}
              </span>
            </span>
            <button className="button small danger" type="button" onClick={() => client.removeDevice(d.id)}>{t.settings.remove}</button>
          </div>
        ))}
      </section>

      {!!client.blocked.length && (
        <section>
          <h2>{t.settings.blocked}</h2>
          {client.blocked.map((f) => (
            <div className="card between" key={f.id}>
              <span>{f.name}</span>
              <button className="button small" type="button" onClick={() => client.unblock(f.id)}>{t.settings.unblock}</button>
            </div>
          ))}
        </section>
      )}

      <section>
        <h2>{t.settings.signOut}</h2>
        <div className="card">
          <p className="small muted">{t.settings.signOutText}</p>
          <button className="button small danger" style={{ marginTop: 10 }} type="button"
            onClick={() => (sure ? void forget().then(onSignOut) : setSure(true))}>
            {sure ? t.settings.sure : t.settings.signOut}
          </button>
        </div>
      </section>
    </div>
  )
}
