package eu.codeflash.navirasozials.ui;

import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.core.Call;
import eu.codeflash.navirasozials.core.ChatMessage;
import eu.codeflash.navirasozials.core.Conversation;
import eu.codeflash.navirasozials.core.Friend;
import eu.codeflash.navirasozials.core.ImageTool;
import eu.codeflash.navirasozials.core.SocialClient;
import eu.codeflash.navirasozials.voice.VoiceEngine;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/** Hauptfenster: links Freunde, rechts Chat oder Einstellungen. */
public final class SocialView {
	private static final int SIDE = 146;
	private static final int HEAD = 36;
	private static final int IMG_W = 150;
	private static final int IMG_H = 96;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private final Sozials mod;
	private final SocialClient net;
	private final ImageCache images = new ImageCache();
	private final Surface surface = new Surface();
	private final Hits hits = new Hits();
	private final TextInput add;
	private final TextInput write;
	private final TextInput address;
	private final Map<Long, List<String>> wrapped = new HashMap<>();

	private String selected;
	private boolean settings;
	private boolean menu;
	private boolean code;
	private String confirm = "";
	private int listScroll, listMax;
	private int chatScroll, chatMax;
	private int settingsScroll, settingsMax;
	private int px, py, pw, ph;

	// Bild, das gerade ausgewählt, aber noch nicht gesendet ist
	private byte[] pending;
	private ImageCache.Entry pendingView;
	private boolean busy;
	private ImageCache.Entry fullscreen;
	private BufferedImage fullImage;
	private int width, height;
	private boolean dirty = true;
	private long lastDraw;
	private int lastHover;
	private long lastRevision = -1;
	private List<String> mics = List.of();
	private List<String> speakers = List.of();

	public SocialView(Sozials mod, String friendId) {
		this.mod = mod;
		this.net = mod.client;
		address = new TextInput(mod.platform, () -> tr("settings.server.hint"), 200);
		write = new TextInput(mod.platform, () -> tr("chat.hint"), 1000);
		add = new TextInput(mod.platform, () -> tr("add.hint"), 16);
		if (friendId != null) select(friendId);
	}

	private String tr(String key, Object... args) {
		return mod.tr(key, args);
	}

	private void layout(int w, int h) {
		if (w == width && h == height) return;
		width = w;
		height = h;
		pw = Math.min(480, width - 20);
		ph = Math.min(290, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		wrapped.clear();
		dirty = true;
	}

	public void dispose() {
		dropPending();
	}

	public void invalidate() {
		dirty = true;
	}

	/** Ob gerade in ein Feld geschrieben wird. */
	public boolean typing() {
		return focusedInput() != null;
	}

	public boolean isShowing(String friendId) {
		return !settings && friendId.equals(selected);
	}

	private void select(String id) {
		if (!id.equals(selected)) {
			dropPending();
			write.set("");
		}
		selected = id;
		settings = false;
		menu = false;
		code = false;
		confirm = "";
		chatScroll = 0;
		focus(write);
	}

	private void focus(TextInput t) {
		add.focused = t == add;
		write.focused = t == write;
		address.focused = t == address;
	}

	private void openSettings() {
		settings = true;
		menu = false;
		settingsScroll = 0;
		address.set(mod.config.server);
		focus(null);
		// Geräte abfragen kann dauern, deshalb nicht im Bildaufbau.
		CompletableFuture.runAsync(() -> {
			List<String> m = VoiceEngine.microphones();
			List<String> s = VoiceEngine.speakers();
			mod.platform.execute(() -> {
				mics = m;
				speakers = s;
			});
		});
	}

	// ================================================================ Zeichnen

	/** Das aktuelle Bild des Fensters. Neu gezeichnet wird nur, wenn sich etwas geändert hat. */
	public Surface frame(int guiWidth, int guiHeight, double guiScale, int mx, int my) {
		layout(guiWidth, guiHeight);
		long now = System.currentTimeMillis();
		int hover = hits.at(mx, my);
		if (!dirty && hover == lastHover && net.revision == lastRevision && now - lastDraw < 250) return surface;
		dirty = false;
		lastDraw = now;
		lastRevision = net.revision;
		boolean whole = code || fullscreen != null;
		Canvas g = whole ? surface.begin(0, 0, width, height, guiScale) : surface.begin(px, py, pw, ph, guiScale);
		draw(g, mx, my);
		g.close();
		lastHover = hits.at(mx, my);
		return surface;
	}

	private void draw(Canvas g, int mx, int my) {
		hits.clear();
		if (selected != null && net.friend(selected) == null) {
			selected = null;
			dropPending();
		}
		Ui.round(g, px, py, pw, ph, 9, Ui.PANEL);
		Ui.round(g, px, py, SIDE, ph, 9, Ui.SIDE);
		g.fill(px + SIDE - 9, py, px + SIDE, py + ph, Ui.SIDE);
		boolean top = menu || code || fullscreen != null;
		int hx = top ? -1 : mx;
		int hy = top ? -1 : my;
		sidebar(g, hx, hy);
		if (settings) settings(g, hx, hy);
		else if (net.state != SocialClient.State.READY) connection(g, hx, hy);
		else if (selected != null) chat(g, net.friend(selected), hx, hy);
		else empty(g);
		if (code && selected != null) code(g, net.friend(selected), mx, my);
		if (menu && selected != null) menu(g, net.friend(selected), mx, my);
		if (fullscreen != null) fullscreen(g, mx, my);
		mod.overlay.inside(g, px + 5, py + ph - 5, SIDE - 10);
	}

	// ---------------------------------------------------------------- Seitenleiste

	private void sidebar(Canvas g, int mx, int my) {
		int x = px + 9;
		int w = SIDE - 18;
		Ui.text(g, Ui.Type.TITLE, "Sozials", x, py + 18, Ui.TEXT);
		hits.button(g, "settings", px + SIDE - 27, py + 9, 18, settings ? Ui.ACCENT : Ui.RAISED, settings ? Ui.ON_ACCENT : Ui.TEXT, mx, my, () -> {
			if (settings) settings = false;
			else openSettings();
		});
		add.render(g, x, py + HEAD, w - 23, 20);
		hits.add(x, py + HEAD, w - 23, 20, () -> focus(add));
		hits.button(g, "plus", x + w - 20, py + HEAD, 20, Ui.ACCENT, Ui.ON_ACCENT, mx, my, this::submitFriend);

		int top = py + HEAD + 26;
		int bottom = py + ph - 6;
		int y = top - listScroll;
		boolean over = Hits.inside(mx, my, px, top, SIDE, bottom - top);
		int lx = over ? mx : -1;
		int ly = over ? my : -1;
		g.enableScissor(px, top, px + SIDE, bottom);
		if (!net.incoming.isEmpty()) {
			y = section(g, tr("list.requests"), y);
			for (Friend f : net.incoming) {
				if (y > top - 26 && y < bottom) {
					Heads.draw(g, mod, f.id, x + 3, y + 5, 14);
					Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, f.name, w - 64), x + 22, y + 12, Ui.TEXT);
					if (visible(top, bottom, y + 4, 16)) {
						hits.button(g, "check", x + w - 36, y + 4, 16, Ui.ONLINE, Ui.ON_ACCENT, lx, ly, () -> net.accept(f.id));
						hits.button(g, "close", x + w - 17, y + 4, 16, Ui.RAISED, Ui.TEXT, lx, ly, () -> net.remove(f.id));
					}
				}
				y += 25;
			}
		}
		if (!net.friends.isEmpty()) y = section(g, tr("list.friends", net.friends.size()), y);
		for (Friend f : net.friends) {
			if (y > top - 28 && y < bottom) friendRow(g, f, x - 3, y, w + 6, top, bottom, lx, ly);
			y += 28;
		}
		if (!net.outgoing.isEmpty()) {
			y = section(g, tr("list.sent"), y + 2);
			for (Friend f : net.outgoing) {
				if (y > top - 26 && y < bottom) {
					Heads.draw(g, mod, f.id, x + 3, y + 5, 14);
					Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, f.name, w - 44), x + 22, y + 12, Ui.MUTED);
					if (visible(top, bottom, y + 4, 16)) {
						hits.button(g, "close", x + w - 17, y + 4, 16, Ui.RAISED, Ui.TEXT, lx, ly, () -> net.remove(f.id));
					}
				}
				y += 25;
			}
		}
		g.disableScissor();
		listMax = Math.max(0, y + listScroll - bottom);
		listScroll = Math.min(listScroll, listMax);
	}

	/** Knöpfe in Listen nur anbieten, wenn sie vollständig sichtbar sind – sonst wären sie außerhalb der Liste klickbar. */
	private static boolean visible(int top, int bottom, int y, int h) {
		return y >= top && y + h <= bottom;
	}

	private int section(Canvas g, String label, int y) {
		Ui.text(g, Ui.Type.SMALL, label, px + 9, y + 6, Ui.MUTED);
		return y + 14;
	}

	private void friendRow(Canvas g, Friend f, int x, int y, int w, int top, int bottom, int mx, int my) {
		boolean active = isShowing(f.id);
		if (active || Hits.inside(mx, my, x, y, w, 26)) Ui.round(g, x, y, w, 26, 6, active ? Ui.HOVER : Ui.RAISED);
		Heads.draw(g, mod, f.id, x + 6, y + 5, 16);
		if (f.online) {
			Ui.round(g, x + 17, y + 16, 8, 8, 4, active ? Ui.HOVER : Ui.SIDE);
			Ui.round(g, x + 18, y + 17, 6, 6, 3, Ui.ONLINE);
		}
		int right = f.unread > 0 ? 22 : 6;
		Ui.text(g, f.unread > 0 ? Ui.Type.BOLD : Ui.Type.REGULAR, Ui.fit(Ui.Type.BOLD, f.name, w - 28 - right), x + 28, y + 9, f.online ? Ui.TEXT : Ui.MUTED);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, status(f), w - 28 - right), x + 28, y + 19, Ui.MUTED);
		if (f.unread > 0) {
			String n = f.unread > 99 ? "99+" : String.valueOf(f.unread);
			int bw = Math.max(13, Ui.width(Ui.Type.SMALL, n) + 7);
			Ui.round(g, x + w - bw - 5, y + 7, bw, 13, 6, Ui.ACCENT);
			Ui.centered(g, Ui.Type.SMALL, n, x + w - 5 - bw / 2f, y + 13.5f, Ui.ON_ACCENT);
		}
		int from = Math.max(y, top);
		int to = Math.min(y + 26, bottom);
		if (to > from) hits.add(x, from, w, to - from, () -> select(f.id));
	}

	private String status(Friend f) {
		Call c = net.call;
		if (c != null && c.peer.equals(f.id)) return Overlay.status(mod, c);
		if (f.typingUntil > System.currentTimeMillis()) return tr("status.typing");
		if (f.online) return f.server.isEmpty() ? tr("status." + f.activity) : f.server;
		if (f.lastSeen <= 0) return tr("status.offline");
		long min = (System.currentTimeMillis() - f.lastSeen) / 60000;
		if (min < 1) return tr("status.just_now");
		if (min < 60) return tr("status.minutes", min);
		if (min < 60 * 24) return tr("status.hours", min / 60);
		return tr("status.days", min / (60 * 24));
	}

	// ---------------------------------------------------------------- Rechte Seite ohne Chat

	private int cx() {
		return px + SIDE + (pw - SIDE) / 2;
	}

	private void empty(Canvas g) {
		boolean none = net.friends.isEmpty();
		Ui.centered(g, Ui.Type.TITLE, tr(none ? "empty.none" : "empty.pick"), cx(), py + ph / 2f - 10, Ui.TEXT);
		int y = py + ph / 2 + 8;
		for (String l : Ui.wrap(Ui.Type.REGULAR, tr(none ? "empty.none.text" : "empty.pick.text"), pw - SIDE - 60)) {
			Ui.centered(g, Ui.Type.REGULAR, l, cx(), y, Ui.MUTED);
			y += 12;
		}
	}

	private void connection(Canvas g, int mx, int my) {
		String s = switch (net.state) {
			case LOGIN_FAILED -> "login";
			case REPLACED -> "replaced";
			case BAD_ADDRESS -> "address";
			case INSECURE -> "insecure";
			case WRONG_SERVER -> "wrong_server";
			case OUTDATED -> "outdated";
			case NO_KEY -> "no_key";
			default -> "connecting";
		};
		Ui.centered(g, Ui.Type.TITLE, tr("connection." + s), cx(), py + ph / 2f - 28, Ui.TEXT);
		int y = py + ph / 2 - 10;
		for (String l : Ui.wrap(Ui.Type.REGULAR, tr("connection." + s + ".text", mod.config.address()), pw - SIDE - 50)) {
			Ui.centered(g, Ui.Type.REGULAR, l, cx(), y, Ui.MUTED);
			y += 12;
		}
		hits.textButton(g, tr("connection.retry"), cx() - 55, y + 4, 110, 20, Ui.ACCENT, Ui.ON_ACCENT, mx, my, () -> net.connect(mod.config.address()));
	}

	// ---------------------------------------------------------------- Chat

	private void openFullscreen(ImageCache.Entry e) {
		fullscreen = e;
		fullImage = e.thumb;
		byte[] raw = e.data;
		CompletableFuture.runAsync(() -> {
			try {
				BufferedImage big = ImageTool.view(raw, 1600);
				mod.platform.execute(() -> {
					if (fullscreen == e) fullImage = big;
					dirty = true;
				});
			} catch (IOException ignored) {
				// Dann bleibt die verkleinerte Fassung stehen.
			}
		});
	}

	private void chat(Canvas g, Friend f, int mx, int my) {
		int x = px + SIDE;
		int w = pw - SIDE;
		Conversation c = net.conversation(f.id);
		if (!c.loaded) net.loadHistory(f.id);
		net.markRead(f);

		// Kopfzeile
		if (net.call != null && net.call.peer.equals(f.id) && mod.voice.peerTalking()) Ui.round(g, x + 9, py + 7, 22, 22, 4, Ui.ONLINE);
		Heads.draw(g, mod, f.id, x + 11, py + 9, 18);
		int bx = x + w - 29;
		hits.button(g, "more", bx, py + 8, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> {
			menu = true;
			confirm = "";
		});
		bx -= 24;
		Call call = net.call;
		if (call != null && call.peer.equals(f.id)) {
			Overlay.callButtons(mod, g, hits, call, bx, py + 8, mx, my);
			bx -= call.state == Call.State.RINGING ? 24 : 47;
		} else if (call == null && f.online) {
			hits.button(g, "phone", bx, py + 8, 20, Ui.ACCENT, Ui.ON_ACCENT, mx, my, () -> net.startCall(f.id));
			bx -= 24;
		}
		if (f.online && !f.server.isEmpty()) {
			hits.button(g, "join", bx, py + 8, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> mod.platform.join(f.server));
			bx -= 24;
		}
		int room = bx + 18 - (x + 37);
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, f.name, room), x + 37, py + 13, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, status(f), room), x + 37, py + 24, f.online ? Ui.ONLINE : Ui.MUTED);
		g.fill(x, py + HEAD, x + w, py + HEAD + 1, Ui.LINE);

		// Eingabe
		int bottom = py + ph - 30;
		if (pending != null || busy) {
			bottom -= 58;
			pendingBar(g, f, x + 9, bottom + 3, w - 18, mx, my);
		}
		if (net.keyChanged(f)) {
			bottom -= 46;
			keyWarning(g, f, x + 9, bottom + 3, w - 18, mx, my);
		}
		int iy = py + ph - 26;
		hits.button(g, "image", x + 9, iy, 20, Ui.RAISED, Ui.TEXT, mx, my, this::pickImage);
		hits.button(g, "camera", x + 32, iy, 20, Ui.RAISED, Ui.TEXT, mx, my, this::latestScreenshot);
		write.render(g, x + 56, iy, w - 56 - 33, 20);
		hits.add(x + 56, iy, w - 56 - 33, 20, () -> focus(write));
		boolean ready = !write.value().isBlank() || pending != null;
		hits.button(g, "send", x + w - 29, iy, 20, ready ? Ui.ACCENT : Ui.RAISED, ready ? Ui.ON_ACCENT : Ui.MUTED, mx, my, this::submitMessage);
		tooltip(g, mx, my, x + 9, iy, tr("chat.image"));
		tooltip(g, mx, my, x + 32, iy, tr("chat.screenshot"));

		messages(g, f, c, x, py + HEAD + 1, w, bottom, mx, my);
	}

	private void tooltip(Canvas g, int mx, int my, int x, int y, String text) {
		if (!Hits.inside(mx, my, x, y, 20, 20)) return;
		int w = Ui.width(Ui.Type.SMALL, text) + 10;
		Ui.round(g, x, y - 18, w, 15, 4, Ui.HOVER);
		Ui.text(g, Ui.Type.SMALL, text, x + 5, y - 10.5f, Ui.TEXT);
	}

	private static LocalDate day(ChatMessage m) {
		return Instant.ofEpochMilli(m.at()).atZone(ZoneId.systemDefault()).toLocalDate();
	}

	/** Von unten nach oben, damit nachgeladene ältere Nachrichten die Ansicht nicht verschieben. */
	private void messages(Canvas g, Friend f, Conversation c, int x, int top, int w, int bottom, int mx, int my) {
		if (c.loaded && c.messages.isEmpty()) {
			Ui.centered(g, Ui.Type.REGULAR, tr("chat.empty", f.name), x + w / 2f, (top + bottom) / 2f, Ui.MUTED);
			return;
		}
		int textMax = Math.min(210, w - 80);
		g.enableScissor(x, top, x + w, bottom);
		int y = bottom - 4 + chatScroll;
		int total = 4;
		for (int i = c.messages.size() - 1; i >= 0; i--) {
			ChatMessage m = c.messages.get(i);
			ChatMessage prev = i > 0 ? c.messages.get(i - 1) : null;
			boolean mine = m.from().equals(net.myId);
			boolean newDay = prev == null || !day(prev).equals(day(m));
			boolean grouped = !newDay && prev.from().equals(m.from()) && m.at() - prev.at() < 300_000;

			String shown = m.locked() ? tr("message.locked") : m.text();
			List<String> lines = shown.isEmpty() ? List.of() : wrapped.computeIfAbsent(m.id(), k -> Ui.wrap(Ui.Type.REGULAR, shown, m.hasImage() ? IMG_W - 8 : textMax));
			int imgH = m.hasImage() ? IMG_H + 6 : 0;
			int h = imgH + (lines.isEmpty() ? 0 : lines.size() * 11 + 7);
			int by = y - h;
			if (by < bottom && y > top) {
				hits.add(x, Math.max(by, top), w, Math.max(0, Math.min(y, bottom) - Math.max(by, top)), () -> {});
				int bw = m.hasImage() ? IMG_W + 6 : 0;
				for (String l : lines) bw = Math.max(bw, Ui.width(Ui.Type.REGULAR, l) + 14);
				int left = mine ? x + w - 9 - bw : x + 9;
				Ui.round(g, left, by, bw, h, 6, mine ? Ui.MINE : Ui.RAISED);
				if (m.hasImage()) picture(g, m, left + 3, by + 3, top, bottom);
				for (int k = 0; k < lines.size(); k++) Ui.text(g, Ui.Type.REGULAR, lines.get(k), left + 7, by + imgH + 9 + k * 11, m.locked() ? Ui.MUTED : Ui.TEXT);
				String time = Instant.ofEpochMilli(m.at()).atZone(ZoneId.systemDefault()).format(TIME);
				if (!grouped || Hits.inside(mx, my, x, by, w, h)) {
					Ui.text(g, Ui.Type.SMALL, time, mine ? left - 5 - Ui.width(Ui.Type.SMALL, time) : left + bw + 5, y - 7, Ui.MUTED);
				}
			}
			int step = h + (grouped ? 2 : 7);
			y -= step;
			total += step;
			if (newDay) {
				if (y > top - 20 && y < bottom + 20) Ui.centered(g, Ui.Type.SMALL, dayName(day(m)), x + w / 2f, y - 5, Ui.MUTED);
				y -= 18;
				total += 18;
			}
		}
		g.disableScissor();
		chatMax = Math.max(0, total - (bottom - top));
		chatScroll = Math.min(chatScroll, chatMax);
		if (c.more && chatScroll >= chatMax - 40) net.loadHistory(f.id);
	}

	private String dayName(LocalDate d) {
		LocalDate today = LocalDate.now();
		if (d.equals(today)) return tr("day.today");
		if (d.equals(today.minusDays(1))) return tr("day.yesterday");
		return d.format(DAY);
	}

	private void picture(Canvas g, ChatMessage m, int x, int y, int top, int bottom) {
		ImageCache.Entry e = images.get(mod, m.image(), m.imageKey());
		g.fill(x, y, x + IMG_W, y + IMG_H, 0x50000000);
		if (e.ready()) {
			int[] s = inside(e, IMG_W, IMG_H);
			g.image(e.thumb, x + (IMG_W - s[0]) / 2, y + (IMG_H - s[1]) / 2, s[0], s[1], true);
			int from = Math.max(y, top);
			int to = Math.min(y + IMG_H, bottom);
			if (to > from) hits.add(x, from, IMG_W, to - from, () -> openFullscreen(e));
		} else {
			Ui.centered(g, Ui.Type.SMALL, tr(e.failed ? "image.failed" : "image.loading"), x + IMG_W / 2f, y + IMG_H / 2f, Ui.MUTED);
		}
	}

	private static int[] inside(ImageCache.Entry e, int w, int h) {
		double k = Math.min(w / (double) e.thumb.getWidth(), h / (double) e.thumb.getHeight());
		return new int[] {Math.max(1, (int) (e.thumb.getWidth() * k)), Math.max(1, (int) (e.thumb.getHeight() * k))};
	}

	private void pendingBar(Canvas g, Friend f, int x, int y, int w, int mx, int my) {
		Ui.round(g, x, y, w, 52, 6, Ui.RAISED);
		if (pendingView != null && pendingView.ready()) {
			int[] s = inside(pendingView, 70, 44);
			g.image(pendingView.thumb, x + 4 + (70 - s[0]) / 2, y + 4 + (44 - s[1]) / 2, s[0], s[1], true);
		}
		Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, tr(busy ? "image.working" : "image.ready", f.name), w - 110), x + 82, y + 26, Ui.TEXT);
		if (!busy) hits.button(g, "close", x + w - 24, y + 17, 18, Ui.HOVER, Ui.TEXT, mx, my, this::dropPending);
	}

	/** Senden bleibt gesperrt, bis der neue Schlüssel bestätigt ist. */
	private void keyWarning(Canvas g, Friend f, int x, int y, int w, int mx, int my) {
		Ui.round(g, x, y, w, 40, 6, Ui.RAISED);
		List<String> lines = Ui.wrap(Ui.Type.SMALL, tr("key.changed", f.name), w - 104);
		for (int i = 0; i < Math.min(3, lines.size()); i++) Ui.text(g, Ui.Type.SMALL, lines.get(i), x + 9, y + 10 + i * 10, Ui.TEXT);
		hits.textButton(g, tr("key.check"), x + w - 87, y + 10, 78, 20, Ui.ACCENT, Ui.ON_ACCENT, mx, my, () -> code = true);
	}

	private void code(Canvas g, Friend f, int mx, int my) {
		hits.clear();
		hits.add(0, 0, width, height, () -> code = false);
		boolean changed = net.keyChanged(f);
		int w = Math.min(280, width - 30);
		List<String> text = Ui.wrap(Ui.Type.REGULAR, tr(changed ? "code.changed" : "code.text", f.name), w - 28);
		int h = 92 + text.size() * 12;
		int x = (width - w) / 2;
		int y = (height - h) / 2;
		g.fill(0, 0, width, height, 0xA0100D13);
		Ui.round(g, x, y, w, h, 9, Ui.SIDE);
		hits.add(x, y, w, h, () -> {});
		Ui.text(g, Ui.Type.TITLE, tr("code.title"), x + 14, y + 18, Ui.TEXT);
		String c = net.safetyCode(f);
		Ui.centered(g, Ui.Type.TITLE, c.isEmpty() ? "–" : c.substring(0, 17), x + w / 2f, y + 38, Ui.ACCENT);
		if (!c.isEmpty()) Ui.centered(g, Ui.Type.TITLE, c.substring(18), x + w / 2f, y + 53, Ui.ACCENT);
		for (int i = 0; i < text.size(); i++) Ui.text(g, Ui.Type.REGULAR, text.get(i), x + 14, y + 70 + i * 12, Ui.MUTED);
		int by = y + h - 25;
		if (changed) {
			int half = (w - 32) / 2;
			hits.textButton(g, tr("code.later"), x + 14, by, half, 18, Ui.RAISED, Ui.TEXT, mx, my, () -> code = false);
			hits.textButton(g, tr("code.trust"), x + 18 + half, by, half, 18, Ui.ACCENT, Ui.ON_ACCENT, mx, my, () -> {
				net.trustKey(f);
				wrapped.clear();
				code = false;
			});
		} else {
			hits.textButton(g, tr("code.close"), x + 14, by, w - 28, 18, Ui.RAISED, Ui.TEXT, mx, my, () -> code = false);
		}
	}

	// ---------------------------------------------------------------- Menü und Vollbild

	private void menu(Canvas g, Friend f, int mx, int my) {
		hits.clear();
		hits.add(0, 0, width, height, () -> menu = false);
		int w = 130;
		int x = px + pw - w - 9;
		int y = py + 31;
		Ui.round(g, x, y, w, 72, 7, Ui.HOVER);
		hits.add(x, y, w, 72, () -> {});
		hits.textButton(g, tr("code.title"), x + 4, y + 4, w - 8, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> {
			menu = false;
			code = true;
		});
		String[] keys = {"remove", "block"};
		for (int i = 0; i < 2; i++) {
			String key = keys[i];
			boolean sure = confirm.equals(key);
			hits.textButton(g, tr("menu." + key + (sure ? ".sure" : "")), x + 4, y + 26 + i * 22, w - 8, 20, sure ? Ui.DANGER : Ui.RAISED, Ui.TEXT, mx, my, () -> {
				if (!sure) {
					confirm = key;
					return;
				}
				menu = false;
				if (key.equals("block")) net.block(f.id);
				else net.remove(f.id);
			});
		}
	}

	private void fullscreen(Canvas g, int mx, int my) {
		ImageCache.Entry e = fullscreen;
		if (!e.ready()) {
			fullscreen = null;
			return;
		}
		hits.clear();
		hits.add(0, 0, width, height, () -> fullscreen = null);
		g.fill(0, 0, width, height, 0xE0100D13);
		int[] s = inside(e, width - 40, height - 56);
		g.image(fullImage, (width - s[0]) / 2, 34 + (height - 56 - s[1]) / 2, s[0], s[1], true);
		hits.button(g, "close", width - 28, 7, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> fullscreen = null);
		hits.button(g, "save", width - 52, 7, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> save(e.data));
	}

	private Path screenshots() {
		return mod.platform.gameDir().resolve("screenshots");
	}

	private void save(byte[] data) {
		String name = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS")) + (data[0] == (byte) 0x89 ? ".png" : ".jpg");
		try {
			Path dir = Files.createDirectories(screenshots().resolve("NaviraSOZIALS"));
			Files.write(dir.resolve(name), data);
			mod.overlay.toast(tr("title.image"), tr("image.saved"));
		} catch (IOException e) {
			mod.onError("save_failed", "");
		}
	}

	// ---------------------------------------------------------------- Einstellungen

	private void settings(Canvas g, int mx, int my) {
		int x = px + SIDE + 14;
		int w = pw - SIDE - 28;
		int top = py + 9;
		int bottom = py + ph - 9;
		boolean over = Hits.inside(mx, my, px + SIDE, top, pw - SIDE, bottom - top);
		int hx = over ? mx : -1;
		int hy = over ? my : -1;
		g.enableScissor(px + SIDE, top, px + pw, bottom);
		int y = top - settingsScroll;
		Ui.text(g, Ui.Type.TITLE, tr("settings.title"), x, y + 9, Ui.TEXT);
		y += 26;
		y = option(g, "share", tr(mod.config.shareServer ? "on" : "off"), x, y, w, top, bottom, hx, hy, () -> mod.config.shareServer ^= true);
		y = option(g, "notify", tr(mod.config.notifications ? "on" : "off"), x, y, w, top, bottom, hx, hy, () -> mod.config.notifications ^= true);
		y = option(g, "mode", tr(mod.config.pushToTalk ? "settings.mode.ptt" : "settings.mode.open", mod.platform.keyName("talk")),
			x, y, w, top, bottom, hx, hy, () -> mod.config.pushToTalk ^= true);
		y = option(g, "mic", device(mod.config.microphone), x, y, w, top, bottom, hx, hy, () -> {
			mod.config.microphone = next(mics, mod.config.microphone);
			restartVoice();
		});
		y = option(g, "speaker", device(mod.config.speaker), x, y, w, top, bottom, hx, hy, () -> {
			mod.config.speaker = next(speakers, mod.config.speaker);
			restartVoice();
		});
		y = option(g, "volume", mod.config.volume + " %", x, y, w, top, bottom, hx, hy,
			() -> mod.config.volume = mod.config.volume >= 200 ? 0 : mod.config.volume / 25 * 25 + 25);

		Ui.text(g, Ui.Type.REGULAR, tr("settings.server"), x, y + 8, Ui.TEXT);
		y += 16;
		address.render(g, x, y, w - 84, 20);
		if (y >= top && y + 20 <= bottom) {
			hits.add(x, y, w - 84, 20, () -> focus(address));
			hits.textButton(g, tr("settings.connect"), x + w - 80, y, 80, 20, Ui.ACCENT, Ui.ON_ACCENT, hx, hy, this::submitAddress);
		}
		y += 30;
		if (!net.blocked.isEmpty()) {
			Ui.text(g, Ui.Type.REGULAR, tr("settings.blocked"), x, y + 6, Ui.TEXT);
			y += 16;
			for (Friend b : net.blocked) {
				Heads.draw(g, mod, b.id, x, y + 3, 14);
				Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, b.name, w - 110), x + 20, y + 10, Ui.MUTED);
				if (y >= top && y + 20 <= bottom) {
					hits.textButton(g, tr("settings.unblock"), x + w - 80, y, 80, 20, Ui.RAISED, Ui.TEXT, hx, hy, () -> net.unblock(b.id));
				}
				y += 23;
			}
		}
		g.disableScissor();
		settingsMax = Math.max(0, y + settingsScroll - bottom);
		settingsScroll = Math.min(settingsScroll, settingsMax);
	}

	private int option(Canvas g, String key, String value, int x, int y, int w, int top, int bottom, int mx, int my, Runnable change) {
		int bw = Math.min(130, w / 2);
		Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, tr("settings." + key), w - bw - 8), x, y + 7, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, tr("settings." + key + ".text"), w - bw - 8), x, y + 17, Ui.MUTED);
		if (y + 1 >= top && y + 21 <= bottom) {
			hits.textButton(g, value, x + w - bw, y + 1, bw, 20, Ui.RAISED, Ui.TEXT, mx, my, () -> {
				change.run();
				mod.config.save();
			});
		}
		return y + 28;
	}

	private String device(String name) {
		return name == null || name.isEmpty() ? tr("settings.default") : name;
	}

	/** Standard → Gerät 1 → Gerät 2 → … → Standard */
	private static String next(List<String> all, String current) {
		int i = all.indexOf(current) + 1;
		return i < all.size() ? all.get(i) : "";
	}

	private void restartVoice() {
		if (net.call != null && net.call.state == Call.State.LIVE) mod.voice.start(mod.config.microphone, mod.config.speaker);
	}

	// ================================================================ Aktionen

	private void submitFriend() {
		String name = add.value().trim();
		if (name.isEmpty()) {
			focus(add);
			return;
		}
		net.addFriend(name);
		add.set("");
	}

	private void submitAddress() {
		mod.config.server = address.value().trim();
		mod.config.save();
		settings = false;
		net.connect(mod.config.address());
	}

	private void submitMessage() {
		focus(write);
		if (selected == null || busy) return;
		String to = selected;
		String text = write.value().trim();
		if (pending == null) {
			if (text.isEmpty()) return;
			if (!net.sendMessage(to, text, null)) return; // Text stehen lassen
			write.set("");
			chatScroll = 0;
			return;
		}
		if (net.friend(to) != null && net.keyChanged(net.friend(to))) {
			mod.onError("key_changed", net.friend(to).name);
			return;
		}
		busy = true;
		net.uploadImage(pending).whenCompleteAsync((image, error) -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				String code = String.valueOf(cause.getMessage());
				mod.onError(code.equals("too_large") || code.equals("slow_down") || code.equals("quota") ? code : "image_failed", "");
				return;
			}
			if (!net.sendMessage(to, text, image)) return;
			if (to.equals(selected)) {
				dropPending();
				write.set("");
				chatScroll = 0;
			}
		}, mod.platform::execute);
	}

	private void dropPending() {
		pending = null;
		pendingView = null;
	}

	private void pickImage() {
		if (busy) return;
		// Der Dateidialog blockiert, deshalb ein eigener Thread.
		String title = tr("image.pick");
		Thread t = new Thread(() -> {
			try {
				Object path = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs").getMethod("tinyfd_openFileDialog", CharSequence.class,
					CharSequence.class, Class.forName("org.lwjgl.PointerBuffer"), CharSequence.class, boolean.class)
					.invoke(null, title, null, null, null, false);
				if (path != null) mod.platform.execute(() -> attach(Path.of(path.toString())));
			} catch (ReflectiveOperationException | LinkageError e) {
				mod.platform.execute(() -> mod.onError("no_dialog", ""));
			}
		}, "NaviraSOZIALS-Dateiauswahl");
		t.setDaemon(true);
		t.start();
	}

	private void latestScreenshot() {
		try (Stream<Path> files = Files.list(screenshots())) {
			Optional<Path> newest = files.filter(p -> p.toString().endsWith(".png"))
				.max(Comparator.comparingLong(p -> p.toFile().lastModified()));
			if (newest.isPresent()) {
				attach(newest.get());
				return;
			}
		} catch (IOException ignored) {
			// Ordner gibt es noch nicht
		}
		mod.onError("no_screenshot", "");
	}

	/** Bereitet ein Bild vor; gesendet wird erst nach Klick auf Senden. */
	private void attach(Path file) {
		if (selected == null || busy) return;
		String to = selected;
		long max = net.maxImage;
		dropPending();
		busy = true;
		CompletableFuture.supplyAsync(() -> {
			try {
				return ImageTool.prepare(file, max);
			} catch (IOException e) {
				throw new IllegalStateException("too_large".equals(e.getMessage()) ? "too_large" : "not_an_image");
			}
		}).whenCompleteAsync((data, error) -> {
			busy = false;
			if (error != null) {
				mod.onError(error.getCause() != null && "too_large".equals(error.getCause().getMessage()) ? "too_large" : "not_an_image", "");
			} else if (to.equals(selected) && mod.view == this) {
				pending = data;
				pendingView = ImageCache.preview(mod, data);
				focus(write);
			}
		}, mod.platform::execute);
	}

	// ================================================================ Eingaben

	public void filesDropped(List<Path> files) {
		if (!files.isEmpty() && !settings) attach(files.get(0));
	}

	/** Klick mit der linken Maustaste. */
	public void click(double mx, double my) {
		focus(null);
		hits.click(mx, my);
		dirty = true;
	}

	public void scroll(double mx, double my, double dy) {
		int step = (int) Math.round(dy * 22);
		if (menu || code || fullscreen != null) return;
		if (mx < px + SIDE) listScroll = clamp(listScroll - step, listMax);
		else if (settings) settingsScroll = clamp(settingsScroll - step, settingsMax);
		else chatScroll = clamp(chatScroll + step, chatMax);
		dirty = true;
	}

	private static int clamp(int v, int max) {
		return Math.max(0, Math.min(max, v));
	}

	private TextInput focusedInput() {
		return add.focused ? add : address.focused && settings ? address : write.focused && selected != null && !settings ? write : null;
	}

	public void typed(String text) {
		TextInput t = focusedInput();
		if (t == null) return;
		t.insert(text);
		if (t == write) net.typing(selected);
		dirty = true;
	}

	public void key(Key key, boolean ctrl) {
		dirty = true;
		if (key == Key.ESCAPE) {
			if (fullscreen != null) fullscreen = null;
			else if (menu) menu = false;
			else if (code) code = false;
			else mod.platform.closeScreen();
			return;
		}
		TextInput t = focusedInput();
		if (t == null) return;
		if (key == Key.ENTER) {
			if (t == add) submitFriend();
			else if (t == address) submitAddress();
			else submitMessage();
			return;
		}
		t.key(key, ctrl);
	}
}
