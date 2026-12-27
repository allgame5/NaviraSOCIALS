package eu.codeflash.navirasozials.ui;

import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.core.Call;
import eu.codeflash.navirasozials.core.Friend;

import java.util.ArrayList;
import java.util.List;

/** Hinweise oben rechts und die Call-Anzeige – im Spiel und über anderen Menüs. */
public final class Overlay {
	private static final long SHOW_MS = 5000;
	private static final int WIDTH = 168;

	private record Toast(String head, String title, String text, long at) {}

	private final Sozials mod;
	private final List<Toast> toasts = new ArrayList<>();
	private final Hits hits = new Hits();

	public Overlay(Sozials mod) {
		this.mod = mod;
	}

	public void toast(String title, String text) {
		add(new Toast(null, title, text, System.currentTimeMillis()));
	}

	public void toast(Friend from, String text) {
		add(new Toast(from.id, from.name, text, System.currentTimeMillis()));
	}

	private void add(Toast t) {
		if (toasts.size() >= 3) toasts.remove(0);
		toasts.add(t);
	}

	public boolean click(double mx, double my) {
		return (mod.client.call != null || !toasts.isEmpty()) && hits.click(mx - left, my);
	}

	private static final int WIDTH_ALL = WIDTH + 18;
	private static final int HEIGHT = 208;
	private final Surface surface = new Surface();
	private long lastDraw;
	private int lastHover;
	private int left;
	/** Abstand vom oberen Rand. */
	public int top = 6;
	private int lastTop;

	/** Bild für oben rechts oder null, wenn es nichts zu zeigen gibt. mx/my = -1: keine Maus (im Spiel). */
	public Surface frame(int guiWidth, double guiScale, int mx, int my) {
		long now = System.currentTimeMillis();
		toasts.removeIf(t -> now - t.at > SHOW_MS);
		Call call = mod.client.call;
		if (call == null && toasts.isEmpty()) {
			hits.begin(-1, -1);
			return null;
		}
		left = guiWidth - WIDTH_ALL;
		int x = mx < 0 ? -1 : mx - left;
		int hover = hits.at(x, my);
		boolean moving = toasts.stream().anyMatch(t -> now - t.at < 260 || SHOW_MS - (now - t.at) < 260);
		if (surface.version != 0 && surface.x == left && top == lastTop && hover == lastHover && now - lastDraw < (moving ? 25 : 150)) return surface;
		lastDraw = now;
		hits.begin(x, my);
		Canvas g = surface.begin(0, 0, WIDTH_ALL, HEIGHT, guiScale);
		int y = top;
		lastTop = top;
		if (call != null) y = call(g, call, y, x, my);
		toasts(g, y);
		g.close();
		surface.settle();
		surface.x = left;
		lastHover = hits.at(x, my);
		return surface;
	}

	/** In der eigenen Oberfläche: nur der neueste Hinweis, als kleine Kapsel oben in der Mitte. Nachrichten zeigt schon der Zähler. */
	void inside(Canvas g, int cx, int top, int max) {
		long now = System.currentTimeMillis();
		toasts.removeIf(t -> now - t.at > SHOW_MS || t.head != null);
		if (toasts.isEmpty()) return;
		Toast t = toasts.get(toasts.size() - 1);
		List<String> lines = Ui.wrap(Ui.Type.SMALL, t.text, max - 30);
		int w = 0;
		for (String l : lines) w = Math.max(w, Ui.width(Ui.Type.SMALL, l));
		w += 30;
		int h = 10 + lines.size() * 10;
		int x = cx - w / 2;
		g.shadow(x, top, w, h, 6, 7, 30);
		Ui.round(g, x, top, w, h, 6, Ui.CARD_HOVER);
		Ui.rim(g, x, top, w, h, 6);
		g.dot(x + 10, top + 7.5, 5, Ui.ACCENT);
		for (int i = 0; i < lines.size(); i++) Ui.text(g, Ui.Type.SMALL, lines.get(i), x + 21, top + 10 + i * 10, Ui.TEXT);
	}

	private void toasts(Canvas g, int y) {
		long now = System.currentTimeMillis();
		toasts.removeIf(t -> now - t.at > SHOW_MS);
		for (Toast t : toasts) {
			long age = now - t.at;
			float in = Math.min(1, Math.min(age, SHOW_MS - age) / 180f);
			int x = WIDTH_ALL - 6 - WIDTH + Math.round((1 - in) * (WIDTH + 10));
			int left = t.head == null ? 9 : 32;
			List<String> lines = Ui.wrap(Ui.Type.SMALL, t.text, WIDTH - left - 8);
			if (t.head != null && lines.size() > 2) { // lange Nachrichten kürzen, Fehler nie
				String cut = lines.get(1);
				lines = List.of(lines.get(0), cut + "…");
			}
			int h = 20 + lines.size() * 10;
			panel(g, x, y, WIDTH, h);
			if (t.head != null) Heads.draw(g, mod, t.head, x + 8, y + 8, 16);
			Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, t.title, WIDTH - left - 8), x + left, y + 11, t.head == null ? Ui.ACCENT : Ui.TEXT);
			for (int i = 0; i < lines.size(); i++) Ui.text(g, Ui.Type.SMALL, lines.get(i), x + left, y + 21 + i * 10, Ui.MUTED);
			y += h + 5;
		}
	}

	private static void panel(Canvas g, int x, int y, int w, int h) {
		g.shadow(x, y, w, h, 7, 6, 22);
		g.gradient(x, y, w, h, 7, 0xF51F2533, 0xF5141924, false);
		g.border(x, y, w, h, 7, 0x1CFFFFFF);
	}

	private int call(Canvas g, Call c, int y, int mx, int my) {
		Friend f = mod.client.friend(c.peer);
		String name = f == null ? "?" : f.name;
		boolean mouse = mx >= 0;
		int x = WIDTH_ALL - 6 - WIDTH;
		panel(g, x, y, WIDTH, 32);
		if (mod.voice.peerTalking()) Ui.round(g, x + 6, y + 6, 20, 20, 7, Ui.ONLINE);
		Heads.draw(g, mod, c.peer, x + 8, y + 8, 16);
		int buttons = !mouse ? 0 : c.state == Call.State.RINGING ? 1 : 2;
		int room = WIDTH - 40 - buttons * 23;
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, name, room), x + 32, y + 11, Ui.TEXT);
		String line = !mouse && c.state == Call.State.INCOMING
			? mod.tr("call.press", mod.platform.keyName("open")) : status(mod, c);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, line, room), x + 32, y + 21, c.state == Call.State.LIVE && !mod.muted ? Ui.ONLINE : Ui.MUTED);
		if (mouse) {
			int bx = x + WIDTH - 27;
			callButtons(mod, g, hits, c, bx, y + 6);
		}
		return y + 37;
	}

	/** Zeichnet die Knöpfe von rechts nach links; bx ist die Position des rechten. */
	static void callButtons(Sozials mod, Canvas g, Hits hits, Call c, int bx, int y) {
		hits.button(g, "hangup", bx, y, 20, Ui.DANGER, Ui.TEXT, mod.client::endCall);
		if (c.state == Call.State.INCOMING) {
			hits.button(g, "phone", bx - 23, y, 20, Ui.ONLINE, Ui.ON_ACCENT, mod.client::acceptCall);
		} else if (c.state == Call.State.LIVE) {
			hits.button(g, mod.muted ? "mic_off" : "mic", bx - 23, y, 20, mod.muted ? Ui.ACCENT : Ui.CARD_HOVER,
				mod.muted ? Ui.ON_ACCENT : Ui.TEXT, mod::toggleMute);
		}
	}

	static String status(Sozials mod, Call c) {
		return switch (c.state) {
			case RINGING -> mod.tr("call.ringing");
			case INCOMING -> mod.tr("call.incoming");
			case LIVE -> {
				long s = (System.currentTimeMillis() - c.since) / 1000;
				String time = String.format("%d:%02d", s / 60, s % 60);
				yield mod.muted ? time + " · " + mod.tr("call.muted") : time;
			}
		};
	}
}
