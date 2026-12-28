package eu.codeflash.navirasocials.voice;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/**
 * Mikrofon und Lautsprecher während eines Calls, 20-ms-Blöcke in ADPCM.
 * Gesendet wird in 16 kHz, außer die Gegenseite meldet, dass sie 48 kHz versteht. Ältere Mods und die Website
 * verwerfen diese Meldung einfach, deshalb bleiben Anrufe mit ihnen möglich.
 */
public final class VoiceEngine {
	public static final int RATE = 16000;
	public static final int FRAME = RATE / 50;
	/** Gute Qualität: dreifache Abtastrate. */
	static final int HQ_RATE = 48000;
	static final int HQ_FRAME = HQ_RATE / 50;
	/** „Ich verstehe 48 kHz.“ Zu kurz für ein Sprachpaket. */
	private static final byte[] HELLO = {'H', 'Q'};
	private static final double GATE = 260; // Lautstärke, ab der gesendet wird
	private static final int GATE_HOLD = 20; // danach noch 400 ms offen lassen

	private static final AudioFormat[] FORMATS = {
		new AudioFormat(HQ_RATE, 16, 1, true, false),
		new AudioFormat(HQ_RATE, 16, 2, true, false),
		new AudioFormat(RATE, 16, 1, true, false),
	};

	private final Consumer<byte[]> sender;
	private final BooleanSupplier transmit; // stumm / Push-to-Talk
	private final DoubleSupplier volume;
	private final Consumer<String> onProblem; // "mic" oder "speaker"

	private volatile Session session;

	public VoiceEngine(Consumer<byte[]> sender, BooleanSupplier transmit, DoubleSupplier volume, Consumer<String> onProblem) {
		this.sender = sender;
		this.transmit = transmit;
		this.volume = volume;
		this.onProblem = onProblem;
	}

	public void start(String mic, String speaker) {
		stop();
		session = new Session(mic, speaker);
	}

	public void stop() {
		Session s = session;
		session = null;
		if (s != null) s.stop();
	}

	public void receive(byte[] packet) {
		Session s = session;
		if (s == null) return;
		if (Arrays.equals(packet, HELLO)) {
			s.peerHq = true;
			return;
		}
		short[] pcm = Adpcm.decode(packet, packet.length == Adpcm.HEADER + HQ_FRAME / 2 ? HQ_FRAME : FRAME);
		if (pcm == null) return;
		s.jitter.push(pcm.length == HQ_FRAME ? pcm : upsample(pcm, s.lastSample));
		s.lastSample = pcm[pcm.length - 1];
		s.lastHeard = System.currentTimeMillis();
	}

	public boolean peerTalking() {
		Session s = session;
		return s != null && System.currentTimeMillis() - s.lastHeard < 250;
	}

	public boolean iAmTalking() {
		Session s = session;
		return s != null && System.currentTimeMillis() - s.lastSent < 250;
	}

	// ---------------------------------------------------------------- Geräte

	public static List<String> microphones() { return devices(TargetDataLine.class); }

	public static List<String> speakers() { return devices(SourceDataLine.class); }

	private static List<String> devices(Class<?> line) {
		List<String> out = new ArrayList<>();
		for (Mixer.Info info : AudioSystem.getMixerInfo()) {
			try {
				if (supported(AudioSystem.getMixer(info), line) != null) out.add(info.getName());
			} catch (RuntimeException ignored) {
				// Gerät nicht nutzbar
			}
		}
		return out;
	}

	private static AudioFormat supported(Mixer mixer, Class<?> line) {
		for (AudioFormat f : FORMATS) {
			DataLine.Info info = new DataLine.Info(line, f);
			if (mixer == null ? AudioSystem.isLineSupported(info) : mixer.isLineSupported(info)) return f;
		}
		return null;
	}

	/** Öffnet das gewünschte Gerät; ist es weg, das Standardgerät. */
	private static DataLine open(Class<?> type, String device) throws LineUnavailableException {
		Mixer mixer = null;
		for (Mixer.Info info : AudioSystem.getMixerInfo()) {
			if (info.getName().equals(device) && supported(AudioSystem.getMixer(info), type) != null) {
				mixer = AudioSystem.getMixer(info);
				break;
			}
		}
		AudioFormat f = supported(mixer, type);
		if (f == null) throw new LineUnavailableException("kein passendes Gerät");
		DataLine.Info info = new DataLine.Info(type, f);
		try {
			DataLine l = (DataLine) (mixer == null ? AudioSystem.getLine(info) : mixer.getLine(info));
			int buffer = (int) (f.getSampleRate() / 10) * f.getFrameSize(); // 100 ms
			if (l instanceof TargetDataLine t) t.open(f, buffer);
			else ((SourceDataLine) l).open(f, buffer);
			return l;
		} catch (IllegalArgumentException | SecurityException e) {
			throw new LineUnavailableException(String.valueOf(e.getMessage()));
		}
	}

	static SourceDataLine openSpeaker(String device) throws LineUnavailableException {
		return (SourceDataLine) open(SourceDataLine.class, device);
	}

	// ---------------------------------------------------------------- Umrechnung

	/** Aufnahme des Geräts als 20-ms-Block in 48 kHz mono. */
	static short[] toFrame(byte[] raw, AudioFormat f) {
		int ch = f.getChannels();
		int samples = (int) f.getSampleRate() / 50;
		short[] in = new short[samples];
		for (int i = 0; i < samples; i++) {
			int sum = 0;
			for (int c = 0; c < ch; c++) {
				int p = (i * ch + c) * 2;
				sum += (short) ((raw[p] & 0xff) | (raw[p + 1] << 8));
			}
			in[i] = (short) (sum / ch);
		}
		return samples == HQ_FRAME ? in : upsample(in, in[0]);
	}

	/** 16 kHz auf 48 kHz, mit geraden Linien zwischen den Werten. */
	static short[] upsample(short[] in, short previous) {
		int up = HQ_RATE / RATE;
		short[] out = new short[in.length * up];
		int last = previous;
		for (int i = 0; i < in.length; i++) {
			for (int k = 1; k <= up; k++) out[i * up + k - 1] = (short) (last + (in[i] - last) * k / up);
			last = in[i];
		}
		return out;
	}

	/** 48 kHz auf 16 kHz: Mittelwert aus je drei Werten. */
	static short[] downsample(short[] in) {
		int down = HQ_RATE / RATE;
		short[] out = new short[in.length / down];
		for (int i = 0; i < out.length; i++) {
			int sum = 0;
			for (int k = 0; k < down; k++) sum += in[i * down + k];
			out[i] = (short) (sum / down);
		}
		return out;
	}

	/** Ein 20-ms-Block (16 oder 48 kHz) im Format des Lautsprechers. */
	static byte[] fromFrame(short[] pcm, AudioFormat f, double volume, short previous) {
		int ch = f.getChannels();
		int samples = (int) f.getSampleRate() / 50;
		if (samples > pcm.length) pcm = upsample(pcm, previous);
		else if (samples < pcm.length) pcm = downsample(pcm);
		byte[] out = new byte[pcm.length * ch * 2];
		int p = 0;
		for (short s : pcm) {
			int o = (int) Math.max(-32768, Math.min(32767, s * volume));
			for (int c = 0; c < ch; c++) {
				out[p++] = (byte) o;
				out[p++] = (byte) (o >> 8);
			}
		}
		return out;
	}

	static double loudness(short[] pcm) {
		double sum = 0;
		for (short s : pcm) sum += (double) s * s;
		return Math.sqrt(sum / pcm.length);
	}

	// ---------------------------------------------------------------- Ein Call

	private final class Session {
		final JitterBuffer jitter = new JitterBuffer();
		volatile boolean running = true;
		volatile long lastHeard;
		volatile long lastSent;
		/** Die Gegenseite versteht 48 kHz. */
		volatile boolean peerHq;
		short lastSample;
		private final Thread in;
		private final Thread out;

		Session(String mic, String speaker) {
			in = thread("NaviraSOCIALS-Mikrofon", () -> capture(mic));
			out = thread("NaviraSOCIALS-Ton", () -> play(speaker));
		}

		private Thread thread(String name, Runnable r) {
			Thread t = new Thread(r, name);
			t.setDaemon(true);
			t.start();
			return t;
		}

		/** Mikrofon- und Ton-Thread senden beide, die Paketnummern müssen in Reihenfolge bleiben. */
		private synchronized void send(byte[] packet) {
			if (running) sender.accept(packet);
		}

		void stop() {
			running = false;
			in.interrupt();
			out.interrupt();
		}

		private void capture(String device) {
			TargetDataLine line = null;
			try {
				line = (TargetDataLine) open(TargetDataLine.class, device);
				AudioFormat f = line.getFormat();
				byte[] raw = new byte[(int) f.getSampleRate() / 50 * f.getFrameSize()];
				Adpcm codec = new Adpcm();
				int hold = 0;
				line.start();
				while (running) {
					int n = 0;
					while (n < raw.length && running) {
						int r = line.read(raw, n, raw.length - n);
						if (r <= 0) Thread.sleep(5);
						else n += r;
					}
					if (!running) break;
					short[] pcm = toFrame(raw, f);
					if (!transmit.getAsBoolean()) {
						hold = 0;
						continue;
					}
					if (loudness(pcm) >= GATE) hold = GATE_HOLD;
					if (hold-- <= 0) {
						hold = 0;
						continue;
					}
					lastSent = System.currentTimeMillis();
					send(codec.encode(peerHq ? pcm : downsample(pcm)));
				}
			} catch (InterruptedException ignored) {
				// Call beendet
			} catch (LineUnavailableException | RuntimeException e) {
				if (running) onProblem.accept("mic");
			} finally {
				if (line != null) line.close();
			}
		}

		private void play(String device) {
			SourceDataLine line = null;
			try {
				line = (SourceDataLine) open(SourceDataLine.class, device);
				line.start();
				short previous = 0;
				long helloAt = 0;
				while (running) {
					long now = System.currentTimeMillis();
					if (now - helloAt >= 1000) {
						helloAt = now;
						send(HELLO);
					}
					short[] pcm = jitter.next();
					if (pcm == null) {
						previous = 0;
						continue;
					}
					byte[] raw = fromFrame(pcm, line.getFormat(), volume.getAsDouble(), previous);
					previous = pcm[pcm.length - 1];
					line.write(raw, 0, raw.length);
				}
			} catch (InterruptedException ignored) {
				// Call beendet
			} catch (LineUnavailableException | RuntimeException e) {
				if (running) onProblem.accept("speaker");
			} finally {
				if (line != null) line.close();
			}
		}
	}
}
