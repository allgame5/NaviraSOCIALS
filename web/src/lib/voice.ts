/** Mikrofon und Lautsprecher während eines Calls. 16 kHz mono, 20-ms-Blöcke, genau wie in der Mod. */
export const RATE = 16000
export const FRAME = RATE / 50
/** Lautstärke, ab der gesendet wird, und wie lange danach offen bleibt. */
const GATE = 260
const GATE_HOLD = 20

/**
 * Die beiden Rechenknechte laufen im Audio-Thread, damit der Ton nicht stockt,
 * wenn die Seite gerade etwas anderes tut.
 */
const WORKLET = `
class Capture extends AudioWorkletProcessor {
  constructor() { super(); this.buf = new Float32Array(${FRAME}); this.at = 0 }
  process(inputs) {
    const ch = inputs[0] && inputs[0][0]
    if (!ch) return true
    for (let i = 0; i < ch.length; i++) {
      this.buf[this.at++] = ch[i]
      if (this.at === ${FRAME}) {
        const out = new Int16Array(${FRAME})
        for (let k = 0; k < ${FRAME}; k++) {
          const v = Math.max(-1, Math.min(1, this.buf[k]))
          out[k] = v < 0 ? v * 32768 : v * 32767
        }
        this.port.postMessage(out, [out.buffer])
        this.at = 0
      }
    }
    return true
  }
}
registerProcessor('capture', Capture)

/** Sammelt ankommende Blöcke und gibt sie gleichmäßig aus, auch wenn sie ungleichmäßig eintreffen. */
class Play extends AudioWorkletProcessor {
  constructor() {
    super()
    this.queue = []
    this.current = null
    this.pos = 0
    this.running = false
    this.port.onmessage = (e) => {
      if (e.data === 'clear') { this.queue.length = 0; this.current = null; this.running = false }
      else if (this.queue.length < 25) this.queue.push(e.data)
      else { this.queue.splice(0, 10) } // Rückstand abwerfen statt immer weiter hinterherzuhinken
    }
  }
  process(inputs, outputs) {
    const out = outputs[0][0]
    if (!out) return true
    if (!this.running && this.queue.length < 3) { out.fill(0); return true }
    this.running = true
    for (let i = 0; i < out.length; i++) {
      if (!this.current || this.pos >= this.current.length) {
        this.current = this.queue.shift() || null
        this.pos = 0
      }
      if (!this.current) { out[i] = 0; this.running = false; continue }
      out[i] = this.current[this.pos++] / 32768
    }
    return true
  }
}
registerProcessor('play', Play)
`

export type VoiceOptions = {
  /** Ein fertiger 20-ms-Block vom Mikrofon. */
  onFrame: (pcm: Int16Array) => void
  /** Wird gerufen, wenn das Mikrofon nicht geht. */
  onProblem: (what: string) => void
  deviceId?: string | undefined
}

export class Voice {
  private ctx: AudioContext | null = null
  private stream: MediaStream | null = null
  private play: AudioWorkletNode | null = null
  private gain: GainNode | null = null
  private open = 0
  muted = false
  /** Lautstärke 0 bis 1. */
  volume = 1

  async start(options: VoiceOptions): Promise<void> {
    await this.stop()
    const ctx = new AudioContext({ sampleRate: RATE, latencyHint: 'interactive' })
    this.ctx = ctx
    const url = URL.createObjectURL(new Blob([WORKLET], { type: 'text/javascript' }))
    try {
      await ctx.audioWorklet.addModule(url)
    } finally {
      URL.revokeObjectURL(url)
    }
    this.play = new AudioWorkletNode(ctx, 'play', { numberOfInputs: 0, outputChannelCount: [1] })
    this.gain = new GainNode(ctx, { gain: this.volume })
    this.play.connect(this.gain).connect(ctx.destination)
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({
        audio: {
          channelCount: 1,
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true,
          ...(options.deviceId ? { deviceId: { exact: options.deviceId } } : {}),
        },
      })
    } catch {
      options.onProblem('mic')
      return
    }
    const capture = new AudioWorkletNode(ctx, 'capture', { numberOfOutputs: 0 })
    capture.port.onmessage = (e: MessageEvent<Int16Array>) => {
      const pcm = e.data
      if (this.muted) return
      // Stille wird nicht gesendet, das spart Leitung und Strom.
      let sum = 0
      for (let i = 0; i < pcm.length; i++) sum += pcm[i]! * pcm[i]!
      if (Math.sqrt(sum / pcm.length) >= GATE) this.open = GATE_HOLD
      else if (this.open > 0) this.open--
      if (this.open > 0) options.onFrame(pcm)
    }
    new MediaStreamAudioSourceNode(ctx, { mediaStream: this.stream }).connect(capture)
    if (ctx.state === 'suspended') await ctx.resume().catch(() => {})
  }

  /** Ein empfangener Block geht in den Puffer. */
  receive(pcm: Int16Array): void {
    this.play?.port.postMessage(pcm, [pcm.buffer])
  }

  setVolume(v: number): void {
    this.volume = v
    if (this.gain) this.gain.gain.value = v
  }

  async stop(): Promise<void> {
    this.play?.port.postMessage('clear')
    this.stream?.getTracks().forEach((t) => t.stop())
    this.stream = null
    this.play = null
    this.gain = null
    const ctx = this.ctx
    this.ctx = null
    this.open = 0
    if (ctx) await ctx.close().catch(() => {})
  }
}
