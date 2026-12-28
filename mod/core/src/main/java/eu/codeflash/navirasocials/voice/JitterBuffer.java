package eu.codeflash.navirasocials.voice;

import java.util.ArrayDeque;

/** Gleicht ungleichmäßig eintreffende Sprachpakete aus. */
public final class JitterBuffer {
	private static final int START = 5;
	private static final int MAX = 25;
	private static final long START_WAIT_MS = 120;

	private final ArrayDeque<short[]> queue = new ArrayDeque<>();
	private boolean playing;
	private long firstAt;

	public synchronized void push(short[] frame) {
		if (queue.isEmpty()) firstAt = System.currentTimeMillis();
		queue.add(frame);
		// Zu viel angestaut: Altes verwerfen, damit das Gespräch nicht hinterherhinkt.
		if (queue.size() > MAX) while (queue.size() > START) queue.poll();
		notifyAll();
	}

	/** Nächster Block oder null, wenn gerade nichts abzuspielen ist (wartet höchstens 20 ms). */
	public synchronized short[] next() throws InterruptedException {
		if (!ready()) wait(20);
		if (!ready()) return null;
		playing = true;
		return queue.poll();
	}

	private boolean ready() {
		if (queue.isEmpty()) {
			playing = false;
			return false;
		}
		return playing || queue.size() >= START || System.currentTimeMillis() - firstAt >= START_WAIT_MS;
	}
}
