/**
 * IMA-ADPCM, Zeile für Zeile dieselbe Rechnung wie voice/Adpcm.java in der Mod.
 * 16 Bit werden zu 4 Bit je Abtastwert. Jedes Paket enthält seinen Startzustand,
 * ein verlorenes Paket schadet den folgenden also nicht.
 */
const INDEX = [-1, -1, -1, -1, 2, 4, 6, 8]
const STEP = [
  7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
  118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
  1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
  6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767]

export const HEADER = 3
const clamp = (v: number, lo: number, hi: number): number => (v < lo ? lo : v > hi ? hi : v)

export class Adpcm {
  private predictor = 0
  private index = 0

  private advance(code: number): void {
    const step = STEP[this.index]!
    let d = step >> 3
    if (code & 4) d += step
    if (code & 2) d += step >> 1
    if (code & 1) d += step >> 2
    this.predictor = clamp(code & 8 ? this.predictor - d : this.predictor + d, -32768, 32767)
    this.index = clamp(this.index + INDEX[code & 7]!, 0, 88)
  }

  encode(pcm: Int16Array): Uint8Array<ArrayBuffer> {
    const out = new Uint8Array(HEADER + pcm.length / 2)
    out[0] = (this.predictor >> 8) & 0xff
    out[1] = this.predictor & 0xff
    out[2] = this.index & 0xff
    for (let i = 0; i < pcm.length; i++) {
      const step = STEP[this.index]!
      let diff = pcm[i]! - this.predictor
      let code = 0
      if (diff < 0) { code = 8; diff = -diff }
      if (diff >= step) { code |= 4; diff -= step }
      if (diff >= step >> 1) { code |= 2; diff -= step >> 1 }
      if (diff >= step >> 2) code |= 1
      this.advance(code)
      out[HEADER + (i >> 1)]! |= (i & 1) === 0 ? code << 4 : code
    }
    return out
  }

  /** null bei einem ungültigen Paket. */
  static decode(data: Uint8Array, samples: number): Int16Array<ArrayBuffer> | null {
    if (data.length !== HEADER + samples / 2) return null
    const s = new Adpcm()
    const first = (data[0]! << 8) | data[1]!
    s.predictor = first > 32767 ? first - 65536 : first
    s.index = clamp(data[2]! > 127 ? data[2]! - 256 : data[2]!, 0, 88)
    const out = new Int16Array(samples)
    for (let i = 0; i < samples; i++) {
      const b = data[HEADER + (i >> 1)]!
      s.advance((i & 1) === 0 ? (b >> 4) & 15 : b & 15)
      out[i] = s.predictor
    }
    return out
  }
}
