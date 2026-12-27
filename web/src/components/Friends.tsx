import { useState } from 'react'
import type { Client, Friend } from '../lib/client.ts'
import type { Texts } from '../text.ts'
import { Head, Icon } from './Icon.tsx'
import { status } from './Chat.tsx'

/** Freunde hinzufügen, Anfragen beantworten, Liste zeigen. */
export function Friends({ client, t, onOpen }: { client: Client; t: Texts; onOpen: (id: string) => void }) {
  const [name, setName] = useState('')
  const add = (): void => {
    const value = name.trim()
    if (!value) return
    client.addFriend(value)
    setName('')
  }
  return (
    <div className="sheet">
      <section>
        <h2>{t.friends.add}</h2>
        <div className="wrap">
          <input
            className="field grow" style={{ minWidth: 180 }} value={name} placeholder={t.friends.hint} maxLength={16}
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') add() }}
          />
          <button className="button accent" type="button" onClick={add} disabled={!name.trim()}><Icon name="plus" />{t.friends.add}</button>
        </div>
      </section>

      {!!client.incoming.length && (
        <section>
          <h2>{t.friends.requests}</h2>
          {client.incoming.map((f) => (
            <div className="card between" key={f.id}>
              <div className="row" style={{ padding: 0 }}>
                <Head id={f.id} />
                <div className="texts"><span className="name">{f.name}</span><span className="under">{t.friends.wants}</span></div>
              </div>
              <div className="wrap">
                <button className="button small accent" type="button" onClick={() => client.acceptFriend(f.id)}>{t.friends.accept}</button>
                <button className="button small" type="button" onClick={() => client.removeFriend(f.id)}>{t.friends.decline}</button>
              </div>
            </div>
          ))}
        </section>
      )}

      {!!client.outgoing.length && (
        <section>
          <h2>{t.friends.sent}</h2>
          {client.outgoing.map((f) => (
            <div className="card between" key={f.id}>
              <div className="row" style={{ padding: 0 }}><Head id={f.id} /><span className="name">{f.name}</span></div>
              <button className="button small" type="button" onClick={() => client.removeFriend(f.id)}>{t.friends.cancel}</button>
            </div>
          ))}
        </section>
      )}

      <section>
        <h2>{t.friends.list}</h2>
        {client.friends.length ? client.friends.map((f: Friend) => (
          <button className="row card" key={f.id} type="button" onClick={() => onOpen(f.id)}>
            <span className="head" style={{ position: 'relative' }}>
              <Head id={f.id} />
              <i className={f.online ? 'dot on' : 'dot'} />
            </span>
            <span className="texts"><span className="name">{f.name}</span><span className="under">{status(f, t)}</span></span>
            <Icon name="chat" />
          </button>
        )) : <p className="muted small">{t.friends.none}</p>}
      </section>
    </div>
  )
}
