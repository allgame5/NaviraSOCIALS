package eu.codeflash.navirasozials.voice;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/** Mikrofon und Lautsprecher während eines Calls. 16 kHz mono, 20-ms-Blöcke. */
public final class VoiceEngine {
	public static final int RATE = 16000;
	public static final int FRAME = RATE / 50;
	private static final double GATE = 260; // Lautstärke, ab der gesendet wird
	private static final int GATE_HOLD = 20; // danach noch 400 ms offen lassen

	private static final AudioFormat[] FORMATS = {
		new AudioFormat(RATE, 16, 1, true, false),
		new AudioFormat(48000, 16, 1, true, false),
		new AudioFormat(48000, 16, 2, true, false),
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
		short[] pcm = Adpcm.decode(packet, FRAME);
		if (pcm == null) return;
		s.jitter.push(pcm);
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

	static short[] toFrame(byte[] raw, AudioFormat f) {
		int ch = f.getChannels();
		int step = (int) f.getSampleRate() / RATE * ch;
		short[] out = new short[FRAME];
		for (int i = 0; i < FRAME; i++) {
			int sum = 0;
			for (int k = 0; k < step; k++) {
				int p = (i * step + k) * 2;
				sum += (short) ((raw[p] & 0xff) | (raw[p + 1] << 8));
			}
			out[i] = (short) (sum / step);
		}
		return out;
	}

	static byte[] fromFrame(short[] pcm, AudioFormat f, double volume, short previous) {
		int ch = f.getChannels();
		int up = (int) f.getSampleRate() / RATE;
		byte[] out = new byte[FRAME * up * ch * 2];
		int p = 0;
		double last = previous;
		for (short s : pcm) {
			for (int k = 1; k <= up; k++) {
				double v = (last + (s - last) * k / up) * volume;
				int o = (int) Math.max(-32768, Math.min(32767, v));
				for (int c = 0; c < ch; c++) {
					out[p++] = (byte) o;
					out[p++] = (byte) (o >> 8);
				}
			}
			last = s;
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
		private final Thread in;
		private final Thread out;

		Session(String mic, String speaker) {
			in = thread("NaviraSOZIALS-Mikrofon", () -> capture(mic));
			out = thread("NaviraSOZIALS-Ton", () -> play(speaker));
		}

		private Thread thread(String name, Runnable r) {
			Thread t = new Thread(r, name);
			t.setDaemon(true);
			t.start();
			return t;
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
				byte[] raw = new byte[FRAME * ((int) f.getSampleRate() / RATE) * f.getFrameSize()];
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
					sender.accept(codec.encode(pcm));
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
				while (running) {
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
