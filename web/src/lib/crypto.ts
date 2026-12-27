/**
 * Dieselbe Verschlüsselung wie in der Mod (core/Crypto.java und core/Vault.java):
 * X25519, HKDF-SHA256 und AES-256-GCM, hier aus der WebCrypto des Browsers.
 * Jede Abweichung würde bedeuten, dass Mod und Website einander nicht mehr lesen können.
 */
/** In TypeScript 7 unterscheiden sich Uint8Array je nach Speicher; wir nutzen immer den gewöhnlichen. */
export type Bytes = Uint8Array<ArrayBuffer>

const subtle = crypto.subtle
const UTF8 = new TextEncoder()

export const b64 = (bytes: Bytes): string => btoa(String.fromCharCode(...bytes))
export const unb64 = (text: string): Bytes => Uint8Array.from(atob(text), (c) => c.charCodeAt(0))
export const utf8 = (text: string): Bytes => UTF8.encode(text)

export function concat(...parts: Bytes[]): Bytes {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0))
  let at = 0
  for (const p of parts) { out.set(p, at); at += p.length }
  return out
}

const same = (a: Bytes, b: Bytes): boolean => a.length === b.length && a.every((v, i) => v === b[i])

/** Zwei Zeichenketten in fester Reihenfolge, damit beide Seiten denselben Schlüssel bilden. */
const sorted = (a: string, b: string): string => (a < b ? `${a}|${b}` : `${b}|${a}`)

export const newKeyPair = (): Promise<CryptoKeyPair> =>
  subtle.generateKey({ name: 'X25519' }, true, ['deriveBits']) as Promise<CryptoKeyPair>

export const rawKey = async (key: CryptoKey): Promise<Bytes> => new Uint8Array(await subtle.exportKey('raw', key))

/** keepable = false: Der Schlüssel lässt sich nie wieder auslesen, auch nicht von fremdem Code auf der Seite. */
export const importSecret = (pkcs8: Bytes, keepable = false): Promise<CryptoKey> =>
  subtle.importKey('pkcs8', pkcs8, { name: 'X25519' }, keepable, ['deriveBits'])

const importPublic = (raw: Bytes): Promise<CryptoKey> =>
  subtle.importKey('raw', raw, { name: 'X25519' }, true, [])

export async function agree(mine: CryptoKey, theirs: Bytes): Promise<Bytes> {
  const key = await importPublic(theirs)
  return new Uint8Array(await subtle.deriveBits({ name: 'X25519', public: key }, mine, 256))
}

/** HKDF nach RFC 5869 mit leerem Salz, wie in der Mod. */
export async function hkdf(secret: Bytes, info: Bytes, length: number): Promise<Bytes> {
  const key = await subtle.importKey('raw', secret, 'HKDF', false, ['deriveBits'])
  const bits = await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(32), info: info }, key, length * 8)
  return new Uint8Array(bits)
}

const aesKey = (key: Bytes, use: KeyUsage[]): Promise<CryptoKey> =>
  subtle.importKey('raw', key, 'AES-GCM', false, use)

/** Zufälliger Startwert, dahinter der verschlüsselte Inhalt. */
export async function seal(key: Bytes | CryptoKey, aad: Bytes, plain: Bytes): Promise<Bytes> {
  const nonce = crypto.getRandomValues(new Uint8Array(12))
  const k = key instanceof Uint8Array ? await aesKey(key, ['encrypt']) : key
  const ct = await subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: aad, tagLength: 128 }, k, plain)
  return concat(nonce, new Uint8Array(ct))
}

export async function openSealed(key: Bytes | CryptoKey, aad: Bytes, sealed: Bytes): Promise<Bytes> {
  if (sealed.length < 28) throw new Error('zu kurz')
  const k = key instanceof Uint8Array ? await aesKey(key, ['decrypt']) : key
  const plain = await subtle.decrypt(
    { name: 'AES-GCM', iv: sealed.subarray(0, 12), additionalData: aad, tagLength: 128 },
    k, sealed.subarray(12))
  return new Uint8Array(plain)
}

export type Opened = { uid: string; text: string; imageKey: string }
export type Trusted = Record<string, string[]>

const VERSION = 2
const KEY = 32
const HEAD = 1 + 2 * KEY
const PAD = 64
/** Steuerzeichen und das Minecraft-Zeichen § fliegen raus, Zeilenumbrüche bleiben. */
const CLEAN = /[\p{Cc}§]/gu

/**
 * Der eigene Schlüssel und die bestätigten Schlüssel der Freunde.
 * Kommt von der Mod und liegt danach im Browser.
 */
export class Vault {
  private readonly chatKeys = new Map<string, Bytes>()
  readonly secret: CryptoKey
  readonly publicKey: string
  readonly trusted: Trusted

  constructor(secret: CryptoKey, publicKey: string, trusted: Trusted) {
    this.secret = secret
    this.publicKey = publicKey
    this.trusted = trusted
  }

  /** Der erste Schlüssel einer Person wird übernommen, spätere Änderungen müssen bestätigt werden. */
  observe(person: string, key: string): boolean {
    if (!key || this.trusted[person]) return false
    this.trust(person, key)
    return true
  }

  trust(person: string, key: string): void {
    const list = (this.trusted[person] ??= []).filter((k) => k !== key)
    list.push(key)
    this.trusted[person] = list
  }

  isCurrent(person: string, key: string): boolean {
    const list = this.trusted[person]
    return !!key && !!list?.length && list[list.length - 1] === key
  }

  knows(person: string, key: string): boolean {
    return !!this.trusted[person]?.includes(key)
  }

  private async chatKey(other: string): Promise<Bytes> {
    let key = this.chatKeys.get(other)
    if (!key) {
      const shared = await agree(this.secret, unb64(other))
      key = await hkdf(shared, utf8(`navirasocials chat v2|${sorted(this.publicKey, other)}`), 32)
      this.chatKeys.set(other, key)
    }
    return key
  }

  /** Alles, was der Server offen sieht, wird mitgesichert: Er kann nichts umhängen oder vertauschen. */
  private bind(from: string, to: string, image: string, head: Bytes): Bytes {
    return concat(utf8(`msg|${from}|${to}|${image}|`), head)
  }

  async sealMessage(me: string, to: string, key: string, text: string, image: string, imageKey: string): Promise<string> {
    const plain = utf8(JSON.stringify({ i: crypto.randomUUID(), t: text, k: imageKey }))
    const full = Math.ceil(plain.length / PAD) * PAD // Länge verschleiern
    const padded = new Uint8Array(full).fill(0x20)
    padded.set(plain)
    const head = concat(new Uint8Array([VERSION]), unb64(this.publicKey), unb64(key))
    const box = await seal(await this.chatKey(key), this.bind(me, to, image, head), padded)
    return b64(concat(head, box))
  }

  /** null, wenn die Nachricht nicht lesbar oder nicht echt ist. */
  async openMessage(me: string, from: string, to: string, image: string, box: string): Promise<Opened | null> {
    try {
      const raw = unb64(box)
      if (raw.length < HEAD || raw[0] !== VERSION) return null
      const own = from === me
      const sender = b64(raw.subarray(1, 1 + KEY))
      const receiver = b64(raw.subarray(1 + KEY, HEAD))
      const other = own ? receiver : sender
      if ((own ? sender : receiver) !== this.publicKey) return null // mit einem früheren eigenen Schlüssel geschrieben
      if (!this.knows(own ? to : from, other)) return null
      const head = raw.slice(0, HEAD)
      const plain = await openSealed(await this.chatKey(other), this.bind(from, to, image, head), raw.subarray(HEAD))
      const o = JSON.parse(new TextDecoder().decode(plain)) as { i: string; t: string; k: string }
      const text = String(o.t).replace(CLEAN, (c) => (c === '\n' ? c : ''))
      return { uid: String(o.i), text: text.slice(0, 1000), imageKey: String(o.k ?? '') }
    } catch {
      return null
    }
  }

  /** Beide Seiten sehen dieselben 30 Ziffern, solange niemand dazwischen sitzt. */
  async safetyCode(me: string, person: string, key: string): Promise<string> {
    const text = `navirasocials code|${sorted(`${me}:${this.publicKey}`, `${person}:${key}`)}`
    const h = new Uint8Array(await subtle.digest('SHA-512', utf8(text)))
    const groups: string[] = []
    for (let i = 0; i < 6; i++) {
      let v = 0n
      for (let k = 0; k < 5; k++) v = (v << 8n) | BigInt(h[i * 5 + k]!)
      groups.push(String(v % 100000n).padStart(5, '0'))
    }
    return groups.join(' ')
  }

  /** Pro Call neue Schlüssel, die nie gespeichert werden. */
  async call(id: string, caller: string, callee: string, iCall: boolean, friendKey: string,
    fresh: CryptoKeyPair, theirFresh: string): Promise<CallCipher> {
    const myFresh = b64(await rawKey(fresh.publicKey))
    const shared = concat(await agree(fresh.privateKey, unb64(theirFresh)), await agree(this.secret, unb64(friendKey)))
    const info = ['navirasocials call v2', id, caller, callee,
      iCall ? this.publicKey : friendKey, iCall ? friendKey : this.publicKey,
      iCall ? myFresh : theirFresh, iCall ? theirFresh : myFresh].join('|')
    const k = await hkdf(shared, utf8(info), 64)
    const a = k.subarray(0, 32)
    const b = k.subarray(32, 64)
    return new CallCipher(iCall ? a : b, iCall ? b : a)
  }

  /** Packt den eigenen Schlüssel für ein weiteres Gerät ein – die Gegenstelle zu Vault.handover in der Mod. */
  static async openHandover(mine: CryptoKey, theirFresh: string, myPublic: string, box: string):
  Promise<{ secret: Bytes; publicKey: string; trusted: Trusted }> {
    const shared = await agree(mine, unb64(theirFresh))
    const key = await hkdf(shared, utf8(`navirasocials pair v1|${myPublic}|${theirFresh}`), 32)
    const plain = await openSealed(key, utf8('pair'), unb64(box))
    const o = JSON.parse(new TextDecoder().decode(plain)) as { secret: string; public: string; trusted: Trusted }
    return { secret: unb64(o.secret), publicKey: o.public, trusted: o.trusted ?? {} }
  }
}

/** Verschlüsselt Sprachpakete. Jede Nummer gilt nur einmal, alte Pakete lassen sich nicht wieder abspielen. */
export class CallCipher {
  private sent = 0
  private received = 0
  private readonly out: Promise<CryptoKey>
  private readonly in: Promise<CryptoKey>
  private static readonly AAD = utf8('voice')

  constructor(out: Bytes, incoming: Bytes) {
    this.out = aesKey(out.slice(), ['encrypt'])
    this.in = aesKey(incoming.slice(), ['decrypt'])
  }

  private static nonce(n: number): Bytes {
    const b = new Uint8Array(12)
    new DataView(b.buffer).setBigUint64(4, BigInt(n))
    return b
  }

  async seal(packet: Bytes): Promise<Bytes> {
    const n = ++this.sent
    const ct = await subtle.encrypt(
      { name: 'AES-GCM', iv: CallCipher.nonce(n), additionalData: CallCipher.AAD, tagLength: 128 },
      await this.out, packet)
    const out = new Uint8Array(8 + ct.byteLength)
    new DataView(out.buffer).setBigUint64(0, BigInt(n))
    out.set(new Uint8Array(ct), 8)
    return out
  }

  /** null bei einem alten, doppelten oder gefälschten Paket. */
  async open(packet: Bytes): Promise<Bytes | null> {
    if (packet.length < 24) return null
    const n = Number(new DataView(packet.buffer, packet.byteOffset, packet.byteLength).getBigUint64(0))
    if (n <= this.received) return null
    try {
      const pcm = await subtle.decrypt(
        { name: 'AES-GCM', iv: CallCipher.nonce(n), additionalData: CallCipher.AAD, tagLength: 128 },
        await this.in, packet.subarray(8))
      if (n > this.received) this.received = n
      return new Uint8Array(pcm)
    } catch {
      return null
    }
  }
}

export const imageAad = utf8('navirasocials image v2')
export { same }
