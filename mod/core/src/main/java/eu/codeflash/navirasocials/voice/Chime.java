package eu.codeflash.navirasocials.voice;

import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Kurze Töne für Klingeln und Hinweise, selbst erzeugt. */
public final class Chime {
	private static final ExecutorService PLAYER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(2), r -> {
		Thread t = new Thread(r, "NaviraSOCIALS-Hinweiston");
		t.setDaemon(true);
		return t;
	}, new ThreadPoolExecutor.DiscardPolicy());

	private Chime() {}

	/** Spielt die Tonhöhen nacheinander. */
	public static void play(String speaker, double... hertz) {
		PLAYER.execute(() -> {
			SourceDataLine line = null;
			try {
				line = VoiceEngine.openSpeaker(speaker);
				line.start();
				for (short[] frame : tones(hertz)) {
					byte[] raw = VoiceEngine.fromFrame(frame, line.getFormat(), 1, (short) 0);
					line.write(raw, 0, raw.length);
				}
				line.drain();
			} catch (Exception ignored) {
				// Kein Tongerät: Der Hinweis ist trotzdem zu sehen.
			} finally {
				if (line != null) line.close();
			}
		});
	}

	static short[][] tones(double... hertz) {
		int note = VoiceEngine.RATE * 13 / 100;
		int total = note * (hertz.length - 1) + VoiceEngine.RATE * 35 / 100;
		short[][] out = new short[(total + VoiceEngine.FRAME - 1) / VoiceEngine.FRAME][VoiceEngine.FRAME];
		for (int i = 0; i < total; i++) {
			double v = 0;
			for (int n = 0; n < hertz.length; n++) {
				double t = (i - n * note) / (double) VoiceEngine.RATE;
				if (t < 0) continue;
				double fade = Math.min(1, t * 200) * Math.exp(-t * 11);
				v += fade * (Math.sin(2 * Math.PI * hertz[n] * t) + 0.3 * Math.sin(4 * Math.PI * hertz[n] * t));
			}
			out[i / VoiceEngine.FRAME][i % VoiceEngine.FRAME] = (short) Math.max(-32768, Math.min(32767, v * 5200));
		}
		return out;
	}
}
