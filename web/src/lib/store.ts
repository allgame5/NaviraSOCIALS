/**
 * Was der Browser behält: der Schlüssel dieses Geräts und ein paar Einstellungen.
 * Der geheime Schlüssel liegt als CryptoKey in der Datenbank des Browsers und lässt sich
 * von keinem Skript auslesen – benutzen kann ihn nur diese Seite.
 */
import type { Trusted } from './crypto.ts'

const DB = 'navirasocials'
const STORE = 'identity'
const KEY = 'me'

export type Stored = {
  token: string
  id: string
  name: string
  publicKey: string
  secret: CryptoKey
  trusted: Trusted
  accent: string
  language: 'de' | 'en'
  microphone?: string | undefined
  volume: number
}

function open(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB, 1)
    request.onupgradeneeded = () => request.result.createObjectStore(STORE)
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error ?? new Error('Datenbank'))
  })
}

async function run<T>(mode: IDBTransactionMode, step: (store: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const db = await open()
  try {
    return await new Promise<T>((resolve, reject) => {
      const request = step(db.transaction(STORE, mode).objectStore(STORE))
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error ?? new Error('Datenbank'))
    })
  } finally {
    db.close()
  }
}

export const load = (): Promise<Stored | undefined> => run('readonly', (s) => s.get(KEY) as IDBRequest<Stored | undefined>)
export const save = (value: Stored): Promise<unknown> => run('readwrite', (s) => s.put(value, KEY) as IDBRequest<unknown>)
export const forget = (): Promise<unknown> => run('readwrite', (s) => s.delete(KEY) as IDBRequest<unknown>)

/** Die Sprache des Browsers, falls noch nichts gewählt wurde. */
export const browserLanguage = (): 'de' | 'en' => (navigator.language.toLowerCase().startsWith('de') ? 'de' : 'en')
