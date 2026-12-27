import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { Client } from './lib/client.ts'
import { Vault } from './lib/crypto.ts'
import { load, type Stored } from './lib/store.ts'
import { fill, texts, type Texts } from './text.ts'
import { CallBar } from './components/CallBar.tsx'
import { Chat, status } from './components/Chat.tsx'
import { Friends } from './components/Friends.tsx'
import { Head, Icon, setSkins } from './components/Icon.tsx'
import { Pair } from './components/Pair.tsx'
import { Settings } from './components/Settings.tsx'

type Page = 'chats' | 'friends' | 'settings'

export function App() {
  const [stored, setStored] = useState<Stored | null | undefined>(undefined)
  useEffect(() => { void load().then((s) => setStored(s ?? null)) }, [])
  if (stored === undefined) return null
  if (!stored) return <Pair onDone={setStored} />
  return <Main key={stored.token} stored={stored} setStored={setStored} />
}

function Main({ stored, setStored }: { stored: Stored; setStored: (s: Stored | null) => void }) {
  const client = useMemo(() => new Client(new Vault(stored.secret, stored.publicKey, stored.trusted), stored), [stored.token])
  const [page, setPage] = useState<Page>('chats')
  const [open, setOpen] = useState('')
  const t: Texts = texts[stored.language]
  useSyncExternalStore(client.subscribe, client.snapshot)

  useEffect(() => {
    setSkins((id) => client.skin(id))
    client.voice.setVolume(stored.volume)
    client.start()
    return () => client.stop()
  }, [client])

  useEffect(() => { document.documentElement.dataset['accent'] = stored.accent }, [stored.accent])
  useEffect(() => { document.documentElement.lang = stored.language }, [stored.language])

  const friend = client.friend(open)
  const unread = client.friends.reduce((n, f) => n + f.unread, 0)
  const waiting = client.incoming.length

  return (
    <div className="app" data-page={page} data-open={friend && page === 'chats' ? 'chat' : 'list'}>
      <nav className="rail glass">
        <img className="logo" src="/icon.png" alt="" style={{ imageRendering: 'pixelated' }} />
        <button type="button" aria-pressed={page === 'chats'} aria-label={t.page.chats} onClick={() => setPage('chats')}>
          <Icon name="chat" />{!!unread && <span className="badge">{unread}</span>}
        </button>
        <button type="button" aria-pressed={page === 'friends'} aria-label={t.page.friends} onClick={() => setPage('friends')}>
          <Icon name="users" />{!!waiting && <span className="badge">{waiting}</span>}
        </button>
        <span className="spacer" />
        <button type="button" aria-pressed={page === 'settings'} aria-label={t.page.settings} onClick={() => setPage('settings')}>
          <Icon name="settings" />
        </button>
      </nav>

      {page === 'chats' && (
      <section className="column glass">
        <header>
          <h1>{t.page.chats}</h1>
          <span className="grow" />
          <Connection client={client} t={t} />
        </header>
        <div className="list">
          {client.friends.length ? client.friends.map((f) => (
            <button className="row" key={f.id} type="button" aria-selected={f.id === open} onClick={() => { setOpen(f.id); client.read(f.id) }}>
              <span style={{ position: 'relative', display: 'flex' }}>
                <Head id={f.id} />
                <i className={f.online ? 'dot on' : 'dot'} />
              </span>
              <span className="texts">
                <span className="name">{f.name}</span>
                <span className="under">{status(f, t)}</span>
              </span>
              {!!f.unread && <span className="badge" style={{ position: 'static' }}>{f.unread}</span>}
            </button>
          )) : <p className="muted small" style={{ padding: 10 }}>{t.friends.none}</p>}
        </div>
      </section>
      )}

      <main className="content glass">
        <div style={{ display: 'contents' }}>
          {page !== 'chats' && (
            <header className="sheet-head">
              <h1>{t.page[page]}</h1>
              <span className="grow" />
              <Connection client={client} t={t} />
            </header>
          )}
          {client.call && <CallBar client={client} t={t} />}
          {page === 'chats' && (friend
            ? <Chat client={client} friend={friend} t={t} lang={stored.language} onBack={() => setOpen('')} />
            : <div className="center"><Icon name="chat" size={34} /><b>{t.chat.pick}</b><p className="muted small">{t.chat.pickText}</p></div>)}
          {page === 'friends' && <Friends client={client} t={t} onOpen={(id) => { setOpen(id); setPage('chats') }} />}
          {page === 'settings' && <Settings client={client} stored={stored} t={t} onChange={setStored} onSignOut={() => setStored(null)} />}
        </div>
      </main>

      <Toast client={client} t={t} />
    </div>
  )
}

/** Kleiner Punkt oben in der Liste: zeigt, ob die Verbindung steht. */
function Connection({ client, t }: { client: Client; t: Texts }) {
  if (client.status === 'ready') return <i className="dot on" style={{ position: 'static' }} title={client.me.name} />
  const text = t.state[client.status]
  return (
    <span className="small muted" title={text}>
      {client.status === 'connecting' ? '…' : <button className="button small" type="button" onClick={() => location.reload()}>{t.state.again}</button>}
    </span>
  )
}

/** Hinweise und Fehler, wie die Einblendungen in der Mod. */
function Toast({ client, t }: { client: Client; t: Texts }) {
  const notice = client.notice
  const [shown, setShown] = useState(notice)
  const timer = useRef(0)
  useEffect(() => {
    if (!notice) return
    setShown(notice)
    clearTimeout(timer.current)
    timer.current = window.setTimeout(() => setShown(null), 5000)
    return () => clearTimeout(timer.current)
  }, [notice?.at])
  if (!shown) return null
  const table = shown.kind === 'error' ? t.error : t.notice
  const text = (table as Record<string, string>)[shown.code]
    ?? (t.call as Record<string, string>)[shown.code.replace('call.', '')]
    ?? shown.code
  return <div className={shown.kind === 'error' ? 'toast bad' : 'toast'} role="status">{fill(text, shown.arg)}</div>
}
