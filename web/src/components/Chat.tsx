import { useEffect, useRef, useState } from 'react'
import type { Client, Friend, Message } from '../lib/client.ts'
import { fill, type Texts } from '../text.ts'
import { Head, Icon } from './Icon.tsx'

const time = (at: number, lang: string): string =>
  new Date(at).toLocaleTimeString(lang, { hour: '2-digit', minute: '2-digit' })

const day = (at: number, lang: string): string =>
  new Date(at).toLocaleDateString(lang, { weekday: 'long', day: 'numeric', month: 'long' })

/** Ein Bild aus dem Chat: wird erst geholt und entschlüsselt, wenn es gebraucht wird. */
function Picture({ client, message, label }: { client: Client; message: Message; label: string }) {
  const [url, setUrl] = useState('')
  useEffect(() => {
    let alive = true
    client.image(message.image, message.imageKey).then((u) => { if (alive) setUrl(u) }, () => {})
    return () => { alive = false }
  }, [client, message.image, message.imageKey])
  if (!url) return <div className="small muted">{label} …</div>
  return <a href={url} target="_blank" rel="noreferrer"><img src={url} alt={label} /></a>
}

export function Chat({ client, friend, t, lang, onBack }: {
  client: Client
  friend: Friend
  t: Texts
  lang: string
  onBack: () => void
}) {
  const [text, setText] = useState('')
  const [menu, setMenu] = useState(false)
  const [code, setCode] = useState('')
  const box = useRef<HTMLDivElement>(null)
  const file = useRef<HTMLInputElement>(null)
  const conversation = client.conversation(friend.id)
  const last = conversation.messages.at(-1)
  const known = client.vault.isCurrent(friend.id, friend.key)

  useEffect(() => {
    client.history(friend.id)
    client.read(friend.id)
    setMenu(false)
    setCode('')
  }, [client, friend.id])

  // Beim Öffnen und bei jeder neuen Nachricht nach unten springen.
  useEffect(() => {
    const el = box.current
    if (el) el.scrollTop = el.scrollHeight
  }, [friend.id, last?.id, conversation.loaded])

  async function send(): Promise<void> {
    const value = text.trim()
    if (!value) return
    setText('')
    if (!(await client.sendMessage(friend.id, value))) setText(value)
  }

  async function pick(chosen: File | undefined): Promise<void> {
    if (!chosen) return
    try {
      const image = await client.uploadImage(chosen)
      await client.sendMessage(friend.id, text.trim(), image)
      setText('')
    } catch (e) {
      client.notice = { kind: 'error', code: String((e as Error).message), arg: '', at: Date.now() }
      client.revision++
    }
  }

  let lastDay = ''
  return (
    <div className="chat">
      <header>
        <button className="button small back" type="button" onClick={onBack} aria-label={t.chat.close}><Icon name="down" /></button>
        <Head id={friend.id} />
        <div className="grow">
          <b>{friend.name}</b>
          <div className="small muted">{status(friend, t)}</div>
        </div>
        <button className="button small" type="button" onClick={() => void client.startCall(friend.id)} disabled={!friend.online || !!client.call}>
          <Icon name="phone" />{t.chat.call}
        </button>
        <button className="button small" type="button" onClick={() => setMenu(!menu)} aria-label={t.chat.more}><Icon name="more" /></button>
      </header>

      {menu && (
        <div className="card" style={{ margin: '10px 14px 0' }}>
          <div className="wrap">
            <button className="button small" type="button" onClick={async () => setCode(await client.vault.safetyCode(client.me.id, friend.id, friend.key))}>
              <Icon name="lock" />{t.chat.code}
            </button>
            <button className="button small danger" type="button" onClick={() => { client.removeFriend(friend.id); onBack() }}>{t.chat.remove}</button>
            <button className="button small danger" type="button" onClick={() => { client.block(friend.id); onBack() }}>{t.chat.block}</button>
          </div>
          {code && <><p className="digits" style={{ marginTop: 10 }}>{code}</p><p className="small muted">{t.chat.codeText}</p></>}
        </div>
      )}

      {!known && friend.key && (
        <div className="card" style={{ margin: '10px 14px 0' }}>
          <p className="small">{fill(t.chat.changed, friend.name)}</p>
          <button className="button small accent" style={{ marginTop: 8 }} type="button"
            onClick={() => { client.vault.trust(friend.id, friend.key); client.revision++; client.history(friend.id) }}>
            {t.chat.trust}
          </button>
        </div>
      )}

      <div className="messages" ref={box}>
        {conversation.more && (
          <button className="button small" style={{ alignSelf: 'center' }} type="button" onClick={() => client.history(friend.id)}>
            {t.chat.older}
          </button>
        )}
        {!conversation.messages.length && conversation.loaded && <p className="muted" style={{ margin: 'auto' }}>{t.chat.empty}</p>}
        {conversation.messages.map((m) => {
          const d = day(m.at, lang)
          const first = d !== lastDay
          lastDay = d
          return (
            <div key={m.id} style={{ display: 'contents' }}>
              {first && <div className="small muted" style={{ alignSelf: 'center', margin: '10px 0 6px' }}>{d}</div>}
              <div className={m.mine ? 'bubble mine' : 'bubble'}>
                {m.image && <Picture client={client} message={m} label={t.chat.imageLabel} />}
                <span className="when">{time(m.at, lang)}</span>
                {m.text}
              </div>
            </div>
          )
        })}
      </div>

      <div className="write">
        <input ref={file} type="file" accept="image/*" hidden onChange={(e) => { void pick(e.target.files?.[0]); e.target.value = '' }} />
        <button className="button" type="button" onClick={() => file.current?.click()} disabled={client.busy} aria-label={t.chat.image}>
          <Icon name="image" />
        </button>
        <textarea
          className="field grow" rows={1} value={text} placeholder={t.chat.hint}
          onChange={(e) => { setText(e.target.value); client.typing(friend.id) }}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); void send() } }}
        />
        <button className="button accent" type="button" onClick={() => void send()} disabled={!text.trim()} aria-label={t.chat.hint}>
          <Icon name="send" />
        </button>
      </div>
    </div>
  )
}

/** Was unter dem Namen steht: schreibt gerade, spielt irgendwo oder war zuletzt da. */
export function status(f: Friend, t: Texts): string {
  if (f.typingUntil > Date.now()) return t.status.typing
  if (f.online) return f.server || t.status[f.activity as 'menu'] || t.status.none
  if (f.lastSeen <= 0) return t.status.offline
  const minutes = Math.floor((Date.now() - f.lastSeen) / 60000)
  if (minutes < 1) return t.status.just_now
  if (minutes < 60) return fill(t.status.minutes, minutes)
  if (minutes < 1440) return fill(t.status.hours, Math.floor(minutes / 60))
  return fill(t.status.days, Math.floor(minutes / 1440))
}
