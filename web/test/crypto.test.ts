/**
 * Prüft die Verschlüsselung gegen Werte, die der echte Java-Code der Mod erzeugt hat.
 * Schlägt einer dieser Tests fehl, können Mod und Website einander nicht mehr lesen.
 */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { Adpcm } from '../src/lib/adpcm.ts'
import { b64, imageAad, importSecret, openSealed, unb64, Vault, type Bytes } from '../src/lib/crypto.ts'

const v = JSON.parse(readFileSync(new URL('vectors.json', import.meta.url), 'utf8')) as Record<string, string> & { bTrusted: Record<string, string[]> }
const vault = async (): Promise<Vault> =>
  new Vault(await importSecret(unb64(v['bSecret']!), true), v['bPub']!, v.bTrusted)

test('Kopplung: Schlüssel und Vertrauen kommen aus der Mod an', async () => {
  const mine = await importSecret(unb64(v['pairSecret']!), true)
  const got = await Vault.openHandover(mine, v['handoverKey']!, v['pairPub']!, v['handoverBox']!)
  assert.equal(got.publicKey, v['aPub'])
  assert.deepEqual(Object.keys(got.trusted), [v['bId']])
})

test('Chat: Nachricht der Mod lesen und eine zurückschreiben', async () => {
  const b = await vault()
  const opened = await b.openMessage(v['bId']!, v['aId']!, v['bId']!, v['imageId']!, v['box']!)
  assert.equal(opened?.text, v['text'])
  assert.equal(opened?.imageKey, v['imageKey'])
  // Was wir selbst verpacken, müssen wir auch selbst wieder öffnen können.
  const mine = await b.sealMessage(v['bId']!, v['aId']!, v['aPub']!, 'Hallo zurück', '', '')
  assert.equal((await b.openMessage(v['bId']!, v['bId']!, v['aId']!, '', mine))?.text, 'Hallo zurück')
})

test('Sicherheitscode ist auf beiden Seiten gleich', async () => {
  assert.equal(await (await vault()).safetyCode(v['bId']!, v['aId']!, v['aPub']!), v['safety'])
})

test('Bild der Mod entschlüsseln', async () => {
  const plain = await openSealed(unb64(v['imageKey']!), imageAad, unb64(v['imageData']!))
  assert.equal(new TextDecoder().decode(plain), v['imagePlain'])
})

test('Call: Sprachpaket der Mod öffnen, altes Paket abweisen', async () => {
  const b = await vault()
  const fresh = {
    privateKey: await importSecret(unb64(v['callSecret']!), true),
    publicKey: await crypto.subtle.importKey('raw', unb64(v['jsCallPub']!) as Bytes, { name: 'X25519' }, true, []),
  } as CryptoKeyPair
  const cipher = await b.call(v['callId']!, v['aId']!, v['bId']!, false, v['aPub']!, fresh, v['callPub']!)
  const got = await cipher.open(unb64(v['voice']!))
  assert.equal(got && b64(got), v['voicePlain'])
  assert.equal(await cipher.open(unb64(v['voice']!)), null)
})

test('ADPCM: aus und wieder ein ergibt fast dasselbe', () => {
  const pcm = new Int16Array(320)
  for (let i = 0; i < pcm.length; i++) pcm[i] = Math.round(8000 * Math.sin(i / 9))
  const back = Adpcm.decode(new Adpcm().encode(pcm), 320)
  assert.ok(back)
  // Die ersten Werte sind noch ungenau, weil das Verfahren sich erst einschwingt.
  let worst = 0
  for (let i = 40; i < pcm.length; i++) worst = Math.max(worst, Math.abs(pcm[i]! - back[i]!))
  assert.ok(worst < 900, `Abweichung ${worst}`)
})
