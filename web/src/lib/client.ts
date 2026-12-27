/**
 * Verbindung zum NaviraSOCIALS-Server, das Gegenstück zu core/SocialClient.java in der Mod.
 * Hält Freunde, Verläufe und den laufenden Call und spricht dasselbe Protokoll (Version 3).
 */
import { Adpcm } from './adpcm.ts'
import { b64, imageAad, openSealed, seal, unb64, Vault, newKeyPair, rawKey, type Bytes } from './crypto.ts'
import { FRAME, Voice } from './voice.ts'
import { type Stored, save } from './store.ts'

const PROTOCOL = 3
/** Nach so vielen Fehlversuchen wird langsamer neu verbunden. */
const WAIT = [500, 1000, 2000, 4000, 8000, 15000]

export type Friend = {
  id: string
  name: string
  key: string
  online: boolean
  activity: string
  server: string
  lastSeen: number
  unread: number
  typingUntil: number
}

export type Message = {
  id: number
  from: string
  to: string
  text: string
  image: string
  imageKey: string
  at: number
  mine: boolean
}

export type Conversation = {
  messages: Message[]
  loaded: boolean
  loading: boolean
  more: boolean
  oldest: number
}

export type Call = {
  id: string
  peer: string
  state: 'ringing' | 'incoming' | 'live'
  since: number
}

export type Device = { id: string; name: string; here: boolean }
export type Notice = { kind: 'notice' | 'error'; code: string; arg: string; at: number }
export type Status = 'connecting' | 'ready' | 'failed' | 'removed' | 'outdated'

const empty = (): Conversation => ({ messages: [], loaded: false, loading: false, more: false, oldest: Number.MAX_SAFE_INTEGER })

export class Client {
  private ws: WebSocket | null = null
  private failures = 0
  private timer = 0
  private token = ''
  private readonly listeners = new Set<() => void>()
  private cipher: Awaited<ReturnType<Vault['call']>> | null = null
  private callKeys: CryptoKeyPair | null = null
  private theirFresh = ''
  private readonly encoder = new Adpcm()
  private sending: Promise<unknown> = Promise.resolve()
  private lastTyping = 0

  readonly voice = new Voice()
  revision = 0
  status: Status = 'connecting'
  me = { id: '', name: '' }
  maxImage = 3 << 20
  friends: Friend[] = []
  incoming: Friend[] = []
  outgoing: Friend[] = []
  blocked: Friend[] = []
  devices: Device[] = []
  conversations = new Map<string, Conversation>()
  call: Call | null = null
  notice: Notice | null = null
  /** Zeigt an, dass gerade ein Bild hochgeladen wird. */
  busy = false

  readonly vault: Vault
  private readonly stored: Stored

  constructor(vault: Vault, stored: Stored) {
    this.vault = vault
    this.stored = stored
    this.me = { id: stored.id, name: stored.name }
  }

  // ---------------------------------------------------------------- Zustand

  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn)
    return () => this.listeners.delete(fn)
  }

  snapshot = (): number => this.revision

  private changed(): void {
    this.revision++
    for (const fn of this.listeners) fn()
  }

  friend(id: string): Friend | undefined {
    return this.friends.find((f) => f.id === id)
  }

  conversation(id: string): Conversation {
    let c = this.conversations.get(id)
    if (!c) {
      c = empty()
      this.conversations.set(id, c)
    }
    return c
  }

  // ---------------------------------------------------------------- Verbinden

  start(): void {
    clearTimeout(this.timer)
    this.ws?.close()
    const url = new URL('/ws', location.href)
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    const ws = new WebSocket(url)
    ws.binaryType = 'arraybuffer'
    this.ws = ws
    this.status = this.failures ? 'connecting' : this.status
    ws.onmessage = (e) => void this.message(ws, e)
    ws.onclose = (e) => this.closed(ws, e.code)
    ws.onerror = () => {}
    this.changed()
  }

  private closed(ws: WebSocket, code: number): void {
    if (this.ws !== ws) return
    this.ws = null
    this.endedCall('connection')
    this.friends = this.friends.map((f) => ({ ...f, online: false }))
    if (code === 4003 || code === 4006) {
      // Das Gerät wurde entfernt oder gilt nicht mehr: Die Kopplung muss neu gemacht werden.
      this.status = 'removed'
      this.changed()
      return
    }
    if (code === 4004) {
      this.status = 'outdated'
      this.changed()
      return
    }
    this.status = 'failed'
    const wait = WAIT[Math.min(this.failures++, WAIT.length - 1)]!
    this.timer = window.setTimeout(() => this.start(), wait)
    this.changed()
  }

  private async message(ws: WebSocket, e: MessageEvent): Promise<void> {
    if (this.ws !== ws) return
    if (e.data instanceof ArrayBuffer) return void this.onVoice(new Uint8Array(e.data) as Bytes)
    let o: Record<string, never>
    try {
      o = JSON.parse(String(e.data))
    } catch {
      return
    }
    await this.handle(ws, o as Record<string, unknown>)
    this.changed()
  }

  private send(o: Record<string, unknown>): void {
    if (this.ws?.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify(o))
  }

  private async handle(ws: WebSocket, o: Record<string, unknown>): Promise<void> {
    const s = (k: string): string => String(o[k] ?? '')
    const n = (k: string): number => Number(o[k] ?? 0)
    switch (s('t')) {
      case 'hello': {
        if (n('v') !== PROTOCOL) {
          this.status = 'outdated'
          ws.close()
          return
        }
        this.send({ t: 'auth', v: PROTOCOL, device: this.stored.token, key: this.vault.publicKey })
        return
      }
      case 'ready': {
        const me = o['me'] as { id: string; name: string }
        this.me = { id: me.id, name: me.name }
        this.token = s('token')
        this.maxImage = n('maxImage') - 64 // Platz für die Verschlüsselung
        this.failures = 0
        this.status = 'ready'
        this.lists(o)
        this.send({ t: 'status', activity: 'web', server: '' })
        this.send({ t: 'devices' })
        if (this.stored.name !== this.me.name) void save({ ...this.stored, name: this.me.name })
        return
      }
      case 'lists':
        this.lists(o)
        return
      case 'presence': {
        const f = this.friend(s('id'))
        if (f) Object.assign(f, { online: !!o['online'], activity: s('activity'), server: s('server'), lastSeen: n('lastSeen') })
        this.sort()
        return
      }
      case 'typing': {
        const f = this.friend(s('from'))
        if (f) f.typingUntil = Date.now() + 4000
        return
      }
      case 'chat.history': {
        const c = this.conversation(s('with'))
        const page: Message[] = []
        for (const raw of (o['messages'] as Record<string, unknown>[]) ?? []) {
          if (Number(raw['id']) >= c.oldest) continue
          c.oldest = Math.min(c.oldest, Number(raw['id']))
          const m = await this.open(raw)
          if (m) page.push(m)
        }
        c.messages.unshift(...page)
        c.more = !!o['more']
        c.loaded = true
        c.loading = false
        return
      }
      case 'chat.msg': {
        const mine = s('from') === this.me.id
        const c = this.conversation(mine ? s('to') : s('from'))
        const m = await this.open(o)
        if (!m) return
        if (c.loaded) {
          c.messages.push(m)
          c.oldest = Math.min(c.oldest, m.id)
        }
        const f = this.friend(mine ? m.to : m.from)
        if (f && !mine) {
          f.unread++
          f.typingUntil = 0
          this.sort()
        }
        return
      }
      case 'devices':
        this.devices = ((o['devices'] as Device[]) ?? []).map((d) => ({ id: d.id, name: d.name, here: d.here }))
        return
      case 'notice':
        this.notice = { kind: 'notice', code: s('code'), arg: s('name'), at: Date.now() }
        return
      case 'error':
        this.notice = { kind: 'error', code: s('code'), arg: s('arg'), at: Date.now() }
        return
      case 'call.ringing':
        this.call = { id: s('call'), peer: s('with'), state: 'ringing', since: Date.now() }
        return
      case 'call.incoming':
        this.theirFresh = s('k')
        this.call = { id: s('call'), peer: s('from'), state: 'incoming', since: Date.now() }
        return
      case 'call.connected': {
        if (!this.call || this.call.id !== s('call')) return
        if (this.call.state === 'ringing') {
          const f = this.friend(this.call.peer)
          if (!f || !this.callKeys || !this.vault.isCurrent(f.id, f.key)) return this.hangUp()
          this.cipher = await this.vault.call(this.call.id, this.me.id, f.id, true, f.key, this.callKeys, s('k'))
        }
        if (!this.cipher) return this.hangUp()
        this.call.state = 'live'
        this.call.since = Date.now()
        await this.startVoice()
        return
      }
      case 'call.ended':
        if (this.call?.id === s('call')) this.endedCall(s('reason'))
        return
      default:
    }
  }

  private lists(o: Record<string, unknown>): void {
    const map = (list: unknown): Friend[] => ((list as Record<string, unknown>[]) ?? []).map((r) => {
      const old = this.friend(String(r['id']))
      const key = String(r['key'] ?? '')
      if (key) this.vault.observe(String(r['id']), key) && void save({ ...this.stored, trusted: this.vault.trusted })
      return {
        id: String(r['id']),
        name: String(r['name']),
        key,
        online: !!r['online'],
        activity: String(r['activity'] ?? 'none'),
        server: String(r['server'] ?? ''),
        lastSeen: Number(r['lastSeen'] ?? 0),
        unread: Number(r['unread'] ?? 0),
        typingUntil: old?.typingUntil ?? 0,
      }
    })
    this.friends = map(o['friends'])
    this.incoming = map(o['incoming'])
    this.outgoing = map(o['outgoing'])
    this.blocked = map(o['blocked'])
    this.sort()
  }

  /** Online zuerst, dann nach Namen – wie in der Mod. */
  private sort(): void {
    this.friends.sort((a, b) => Number(b.online) - Number(a.online) || a.name.localeCompare(b.name))
  }

  private async open(raw: Record<string, unknown>): Promise<Message | null> {
    const from = String(raw['from'])
    const to = String(raw['to'])
    const image = String(raw['image'] ?? '')
    const opened = await this.vault.openMessage(this.me.id, from, to, image, String(raw['box']))
    if (!opened) return null
    return {
      id: Number(raw['id']),
      from,
      to,
      text: opened.text,
      image,
      imageKey: opened.imageKey,
      at: Number(raw['at']),
      mine: from === this.me.id,
    }
  }

  // ---------------------------------------------------------------- Befehle

  addFriend(name: string): void { this.send({ t: 'friend.add', name }) }
  acceptFriend(id: string): void { this.send({ t: 'friend.accept', id }) }
  removeFriend(id: string): void { this.send({ t: 'friend.remove', id }) }
  block(id: string): void { this.send({ t: 'user.block', id }) }
  unblock(id: string): void { this.send({ t: 'user.unblock', id }) }
  removeDevice(id: string): void { this.send({ t: 'device.remove', id }) }

  typing(to: string): void {
    const now = Date.now()
    if (now - this.lastTyping < 2500) return
    this.lastTyping = now
    this.send({ t: 'typing', to })
  }

  history(id: string): void {
    const c = this.conversation(id)
    if (c.loading || (c.loaded && !c.more)) return
    c.loading = true
    this.send({ t: 'chat.history', with: id, before: c.loaded ? c.oldest : 0 })
    this.changed()
  }

  read(id: string): void {
    const f = this.friend(id)
    if (!f?.unread) return
    f.unread = 0
    this.send({ t: 'chat.read', with: id })
    this.changed()
  }

  /** false, wenn der Schlüssel des Freundes nicht bestätigt ist. */
  async sendMessage(to: string, text: string, image?: { id: string; key: string }): Promise<boolean> {
    const f = this.friend(to)
    if (!f || this.status !== 'ready') return false
    if (!this.vault.isCurrent(to, f.key)) {
      this.notice = { kind: 'error', code: f.key ? 'key_changed' : 'no_key', arg: f.name, at: Date.now() }
      this.changed()
      return false
    }
    const box = await this.vault.sealMessage(this.me.id, to, f.key, text, image?.id ?? '', image?.key ?? '')
    this.send({ t: 'chat.send', to, box, ...(image ? { image: image.id } : {}) })
    this.lastTyping = 0
    return true
  }

  /** Verkleinert, verschlüsselt und lädt ein Bild hoch. */
  async uploadImage(file: File): Promise<{ id: string; key: string }> {
    this.busy = true
    this.changed()
    try {
      const plain = await shrink(file, this.maxImage)
      const key = crypto.getRandomValues(new Uint8Array(32)) as Bytes
      const data = await seal(key, imageAad, plain)
      const res = await fetch('/images', {
        method: 'POST',
        headers: { authorization: `Bearer ${this.token}` },
        body: data as BodyInit,
      })
      if (res.status !== 201) {
        throw new Error(res.status === 413 ? 'too_large' : res.status === 429 ? 'slow_down' : res.status === 507 ? 'quota' : 'image_failed')
      }
      return { id: String(((await res.json()) as { id: string }).id), key: b64(key) }
    } finally {
      this.busy = false
      this.changed()
    }
  }

  private readonly images = new Map<string, Promise<string>>()
  private readonly skins = new Map<string, Promise<string>>()

  /** Kopf eines Spielers. Der Server holt ihn bei Mojang, der Browser darf das nicht selbst. */
  skin(id: string): Promise<string> {
    const key = id.replace(/-/g, '')
    let url = this.skins.get(key)
    if (!url) {
      url = (async () => {
        const res = await fetch(`/skin/${key}`, { headers: { authorization: `Bearer ${this.token}` } })
        if (!res.ok) return ''
        return URL.createObjectURL(await res.blob())
      })().catch(() => '')
      this.skins.set(key, url)
    }
    return url
  }

  /** Adresse zum Anzeigen; wird nur einmal je Bild geholt. */
  image(id: string, key: string): Promise<string> {
    let url = this.images.get(id)
    if (!url) {
      url = (async () => {
        const res = await fetch(`/images/${id}`, { headers: { authorization: `Bearer ${this.token}` } })
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const plain = await openSealed(unb64(key), imageAad, new Uint8Array(await res.arrayBuffer()) as Bytes)
        return URL.createObjectURL(new Blob([plain as BufferSource]))
      })()
      this.images.set(id, url)
    }
    return url
  }

  // ---------------------------------------------------------------- Calls

  async startCall(to: string): Promise<void> {
    const f = this.friend(to)
    if (this.call || !f || !this.vault.isCurrent(to, f.key)) return
    this.callKeys = await newKeyPair()
    this.send({ t: 'call.start', to, k: b64(await rawKey(this.callKeys.publicKey)) })
  }

  async acceptCall(): Promise<void> {
    const c = this.call
    const f = c && this.friend(c.peer)
    if (!c || c.state !== 'incoming' || !f || !this.vault.isCurrent(f.id, f.key)) return
    this.callKeys = await newKeyPair()
    this.cipher = await this.vault.call(c.id, f.id, this.me.id, false, f.key, this.callKeys, this.theirFresh)
    this.send({ t: 'call.accept', call: c.id, k: b64(await rawKey(this.callKeys.publicKey)) })
  }

  hangUp(): void {
    if (this.call) this.send({ t: 'call.end', call: this.call.id })
  }

  private endedCall(reason: string): void {
    if (!this.call) return
    this.call = null
    this.cipher = null
    this.callKeys = null
    void this.voice.stop()
    if (reason && reason !== 'ended') this.notice = { kind: 'notice', code: `call.${reason}`, arg: '', at: Date.now() }
    this.changed()
  }

  get muted(): boolean { return this.voice.muted }

  toggleMute(): void {
    this.voice.muted = !this.voice.muted
    this.changed()
  }

  private async startVoice(): Promise<void> {
    await this.voice.start({
      deviceId: this.stored.microphone,
      onProblem: (what) => {
        this.notice = { kind: 'error', code: what, arg: '', at: Date.now() }
        this.changed()
      },
      onFrame: (pcm) => {
        const cipher = this.cipher
        const ws = this.ws
        if (!cipher || ws?.readyState !== WebSocket.OPEN) return
        const packet = this.encoder.encode(pcm)
        // Der Reihe nach verschlüsseln, damit die Nummern in der richtigen Folge ankommen.
        this.sending = this.sending.then(async () => {
          if (ws.bufferedAmount > 64 * 1024) return // Leitung zu langsam: lieber Aussetzer als Verzögerung
          ws.send((await cipher.seal(packet)) as BufferSource)
        }).catch(() => {})
      },
    })
  }

  private async onVoice(packet: Bytes): Promise<void> {
    const pcm = await this.cipher?.open(packet)
    if (!pcm) return
    const samples = Adpcm.decode(pcm, FRAME)
    if (samples) this.voice.receive(samples)
  }

  stop(): void {
    clearTimeout(this.timer)
    this.ws?.close()
    this.ws = null
    void this.voice.stop()
  }
}

/** Verkleinert ein Bild und speichert es neu: Dabei fallen auch Angaben wie der Aufnahmeort weg. */
async function shrink(file: File, maxBytes: number): Promise<Bytes> {
  const bitmap = await createImageBitmap(file)
  let side = 1600
  let quality = 0.88
  for (;;) {
    const scale = Math.min(1, side / Math.max(bitmap.width, bitmap.height))
    const canvas = new OffscreenCanvas(Math.max(1, Math.round(bitmap.width * scale)), Math.max(1, Math.round(bitmap.height * scale)))
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('not_an_image')
    ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const blob = await canvas.convertToBlob({ type: 'image/jpeg', quality })
    if (blob.size <= maxBytes) {
      bitmap.close()
      return new Uint8Array(await blob.arrayBuffer()) as Bytes
    }
    if (side < 300) {
      bitmap.close()
      throw new Error('too_large')
    }
    side = (side * 3) / 4
    quality = Math.max(0.6, quality - 0.08)
  }
}
