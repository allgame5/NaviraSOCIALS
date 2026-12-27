package eu.codeflash.navirasocials.ui;

import eu.codeflash.navirasocials.Socials;
import eu.codeflash.navirasocials.core.Call;
import eu.codeflash.navirasocials.core.ChatMessage;
import eu.codeflash.navirasocials.core.Conversation;
import eu.codeflash.navirasocials.core.Friend;
import eu.codeflash.navirasocials.core.ImageTool;
import eu.codeflash.navirasocials.core.SocialClient;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/** Hauptfenster: Leiste mit Bereichen, Liste der Chats, daneben der Chat, die Freunde oder die Einstellungen. */
public final class SocialView {
	private enum Page { CHATS, FRIENDS, SETTINGS }

	static final int RAIL = 40;
	static final int COLUMN = 144;
	private static final int SHADOW = 14;
	private static final int HEAD = 38;
	private static final int IMG_W = 160;
	private static final int IMG_H = 100;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd.MM.");

	final Socials mod;
	final SocialClient net;
	final Hits hits = new Hits();
	private final ImageCache images = new ImageCache();
	private final Surface surface = new Surface();
	private final FriendsPage friendsPage;
	private final SettingsPage settingsPage;
	final TextInput add;
	private final TextInput search;
	private final TextInput write;
	private final Map<Long, List<String>> wrapped = new HashMap<>();
	private TextInput focused;

	private Page page = Page.CHATS;
	private String selected;
	private boolean menu;
	private boolean code;
	private String confirm = "";
	private final Scroll list = new Scroll();
	private final Scroll chat = new Scroll();
	int px, py, pw, ph;

	// Bild, das gerade ausgewählt, aber noch nicht gesendet ist
	private byte[] pending;
	private ImageCache.Entry pendingView;
	private boolean busy;
	private ImageCache.Entry fullscreen;
	private BufferedImage fullImage;
	int width, height;
	private boolean dirty = true;
	private long lastDraw;
	private int lastHover;
	private long lastRevision = -1;
	private long lastPreview;
	private final long opened = System.currentTimeMillis();
	private static final int OPEN_MS = 160;
	private static final int ME = 34;

	/** Verschiebbarer Bereich. */
	static final class Scroll {
		int pos;
		private int max;

		void move(int by) {
			pos = Math.max(0, Math.min(max, pos + by));
		}

		/** Nach dem Zeichnen: wie viel höher der Inhalt ist als sein Platz. */
		void limit(int overflow) {
			max = Math.max(0, overflow);
			pos = Math.min(pos, max);
		}

		/** Schmaler Balken rechts, solange es etwas zu verschieben gibt. */
		void bar(Canvas g, int right, int top, int h, boolean fromBottom) {
			if (max <= 0) return;
			int size = Math.max(16, h * h / (h + max));
			int off = Math.round((h - size) * (pos / (float) max));
			Ui.round(g, right - 3, fromBottom ? top + h - size - off : top + off, 2, size, 1, 0x38FFFFFF);
		}
	}

	public SocialView(Socials mod, String friendId) {
		this.mod = mod;
		this.net = mod.client;
		write = new TextInput(mod.platform, () -> tr("chat.hint"), 1000);
		add = new TextInput(mod.platform, () -> tr("add.hint"), 16);
		search = new TextInput(mod.platform, () -> tr("search.hint"), 16);
		friendsPage = new FriendsPage(this);
		settingsPage = new SettingsPage(this);
		if (friendId != null) select(friendId);
	}

	String tr(String key, Object... args) {
		return mod.tr(key, args);
	}

	private void layout(int w, int h) {
		if (w == width && h == height) return;
		width = w;
		height = h;
		pw = Math.min(560, width - 24);
		ph = Math.min(330, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		wrapped.clear();
		dirty = true;
	}

	public void dispose() {
		dropPending();
		settingsPage.close();
	}

	public void invalidate() {
		dirty = true;
	}

	/** Ob gerade in ein Feld geschrieben wird. */
	public boolean typing() {
		return focused != null;
	}

	/** Die Funktion, für die gerade eine neue Taste gesucht wird, sonst null. */
	public String capturing() {
		return page == Page.SETTINGS ? settingsPage.capturing : null;
	}

	/** Der Adapter hat eine Taste belegt oder die Eingabe wurde abgebrochen. */
	public void captured() {
		settingsPage.capturing = null;
		dirty = true;
	}

	public boolean isShowing(String friendId) {
		return page == Page.CHATS && friendId.equals(selected);
	}

	void select(String id) {
		if (!id.equals(selected)) {
			dropPending();
			write.set("");
		}
		selected = id;
		show(Page.CHATS);
		chat.pos = 0;
		focus(write);
	}

	private void show(Page p) {
		if (page == Page.SETTINGS && p != page) settingsPage.close();
		page = p;
		menu = false;
		code = false;
		confirm = "";
		focus(null);
		if (p == Page.SETTINGS) settingsPage.open();
		dirty = true;
	}

	public void showSettings() {
		show(Page.SETTINGS);
	}

	void focus(TextInput t) {
		if (focused != null) focused.focused = false;
		focused = t;
		if (t != null) t.focused = true;
	}

	// ================================================================ Zeichnen

	private double zoom = 1;

	/** Das Fenster füllt nur einen Teil des Bildschirms, egal welche GUI-Skalierung eingestellt ist. */
	static double zoom(String size, int guiWidth, int guiHeight, double guiScale) {
		double share = switch (size) {
			case "small" -> 0.55;
			case "medium" -> 0.68;
			case "large" -> 0.85;
			default -> 0;
		};
		if (share == 0) return 1;
		double scale = Math.min(guiWidth / 560.0, guiHeight / 330.0) * guiScale * share;
		// Nie größer als Minecraft selbst und nie so klein, dass die Schrift unlesbar wird.
		scale = Math.max(Math.min(2, guiScale), Math.min(guiScale, scale));
		return scale / guiScale;
	}

	public double zoom() {
		return zoom;
	}

	/** Das aktuelle Bild des Fensters. Neu gezeichnet wird nur, wenn sich etwas geändert hat. */
	public Surface frame(int guiWidth, int guiHeight, double guiScale, int mx, int my) {
		zoom = zoom(mod.config.windowSize, guiWidth, guiHeight, guiScale);
		layout((int) Math.round(guiWidth / zoom), (int) Math.round(guiHeight / zoom));
		guiScale *= zoom;
		mx = (int) Math.floor(mx / zoom);
		my = (int) Math.floor(my / zoom);
		surface.zoom = (float) zoom;
		long now = System.currentTimeMillis();
		if (page == Page.SETTINGS && settingsPage.drag(mx)) dirty = true;
		int hover = hits.at(mx, my);
		float in = Math.min(1, (now - opened) / (float) OPEN_MS);
		if (in >= 1 && !dirty && hover == lastHover && net.revision == lastRevision && now - lastDraw < 250) return surface;
		dirty = in < 1; // nach dem Einblenden noch einmal ohne Effekt zeichnen
		Ui.theme(mod.config.color);
		lastDraw = now;
		lastRevision = net.revision;
		boolean whole = code || fullscreen != null;
		int x = Math.max(0, px - SHADOW);
		int y = Math.max(0, py - SHADOW);
		boolean column = page != Page.FRIENDS;
		String key = pw + " " + ph + " " + page + " " + Ui.ACCENT;
		Canvas g = whole ? surface.begin(0, 0, width, height, guiScale, key, c -> backdrop(c, column))
			: surface.begin(x, y, Math.min(width, px + pw + SHADOW) - x, Math.min(height, py + ph + SHADOW) - y, guiScale, key, c -> backdrop(c, column));
		draw(g, mx, my);
		g.close();
		if (in < 1) fadeIn(1 - (1 - in) * (1 - in));
		surface.settle();
		lastHover = hits.at(mx, my);
		return surface;
	}

	/** Beim Öffnen weich von unten hereinkommen. */
	private void fadeIn(float t) {
		for (int i = 0; i < surface.pixels.length; i++) {
			int p = surface.pixels[i];
			surface.pixels[i] = (int) ((p >>> 24) * t) << 24 | p & 0xFFFFFF;
		}
		surface.y += Math.round((1 - t) * 8);
	}

	private void backdrop(Canvas g, boolean column) {
		g.shadow(px, py, pw, ph, 10, SHADOW - 2, 16);
		g.round(px, py, pw, ph, 10, Ui.BG);
		Ui.rim(g, px, py, pw, ph, 10);
		// Schwebende Flächen mit Abstand statt Trennlinien.
		int x = px + RAIL;
		if (column) {
			g.round(x, py + 4, COLUMN - 4, ph - 8, 7, Ui.PANEL);
			Ui.rim(g, x, py + 4, COLUMN - 4, ph - 8, 7);
			x += COLUMN;
		}
		g.round(x, py + 4, px + pw - 4 - x, ph - 8, 7, Ui.CONTENT);
		Ui.rim(g, x, py + 4, px + pw - 4 - x, ph - 8, 7);
		// Zarter Schein in der Akzentfarbe von oben.
		g.gradient(x, py + 4, px + pw - 4 - x, 90, 7, Ui.alpha(Ui.ACCENT, 0x1C), Ui.alpha(Ui.ACCENT, 0), false);
	}

	private void draw(Canvas g, int mx, int my) {
		if (selected != null && net.friend(selected) == null) {
			selected = null;
			menu = false;
			code = false;
			dropPending();
			if (focused == write) focus(null);
		}
		Friend f = selected == null ? null : net.friend(selected);
		boolean modal = menu || code || fullscreen != null || page == Page.SETTINGS && settingsPage.popupOpen();
		hits.begin(modal ? -1 : mx, modal ? -1 : my);

		rail(g);
		boolean ready = net.state == SocialClient.State.READY;
		switch (page) {
			case SETTINGS -> settingsPage.draw(g);
			case FRIENDS -> {
				if (ready) friendsPage.draw(g);
				else connection(g, px + RAIL, pw - RAIL);
			}
			case CHATS -> {
				chats(g);
				if (!ready) connection(g, px + RAIL + COLUMN, pw - RAIL - COLUMN);
				else if (f != null) chat(g, f);
				else empty(g);
			}
		}
		int from = px + RAIL + (page == Page.FRIENDS ? 0 : COLUMN);
		int top = py + (page == Page.CHATS ? HEAD + 8 : 10);
		Call call = net.call;
		if (call != null && !(page == Page.CHATS && call.peer.equals(selected) && net.friend(selected) != null)) {
			callBar(g, call, (from + px + pw - 4) / 2, top);
			top += 36;
		}
		mod.overlay.inside(g, (from + px + pw - 4) / 2, top, 210);
		if (modal) hits.begin(mx, my);
		if (page == Page.SETTINGS) settingsPage.popup(g);
		if (code && f != null) code(g, f);
		if (menu && f != null) menu(g, f);
		if (fullscreen != null) fullscreen(g);
	}

	/** Läuft ein Call, dessen Chat gerade nicht offen ist, bleibt er trotzdem bedienbar. */
	private void callBar(Canvas g, Call c, int cx, int y) {
		Friend f = net.friend(c.peer);
		String name = f == null ? "?" : f.name;
		int w = 180;
		int x = cx - w / 2;
		g.shadow(x, y, w, 32, 7, 8, 30);
		Ui.round(g, x, y, w, 32, 7, Ui.CARD_HOVER);
		g.border(x, y, w, 32, 7, Ui.alpha(Ui.ACCENT, 0x90));
		hits.add(x, y, w, 32, () -> select(c.peer));
		Heads.draw(g, mod, c.peer, x + 8, y + 8, 16);
		int room = w - 40 - (c.state == Call.State.RINGING ? 1 : 2) * 23;
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, name, room), x + 32, y + 11, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, Overlay.status(mod, c), room), x + 32, y + 21.5f,
			c.state == Call.State.LIVE && !mod.muted ? Ui.ONLINE : Ui.MUTED);
		Overlay.callButtons(mod, g, hits, c, x + w - 27, y + 6);
	}

	// ---------------------------------------------------------------- Leiste

	private void rail(Canvas g) {
		int x = px + 8;
		Ui.logo(g, x + 2, py + 11, 20);
		int y = py + 46;
		railItem(g, "chat", tr("page.chats"), x, y, Page.CHATS, net.unreadTotal());
		railItem(g, "users", tr("page.friends"), x, y + 30, Page.FRIENDS, net.incoming.size());
		railItem(g, "settings", tr("page.settings"), x, py + ph - 34, Page.SETTINGS, 0);
	}

	private void railItem(Canvas g, String icon, String label, int x, int y, Page p, int count) {
		boolean active = page == p;
		if (active) Ui.round(g, x, y, 24, 24, 6, Ui.alpha(Ui.ACCENT, 0x30));
		hits.button(g, icon, x, y, 24, Ui.NONE, active ? Ui.mix(Ui.ACCENT, 0xFFFFFFFF, 0.35) : Ui.MUTED, () -> show(p));
		if (count > 0) Ui.badge(g, count, x + 27, y + 3);
		tooltip(g, label, x, y, 24);
	}

	/** Eigener Name und Zustand unten in der Liste. */
	private void me(Canvas g) {
		if (net.myId.isEmpty()) return;
		int x = px + RAIL + 5;
		int y = py + ph - 9 - ME + 1;
		int w = COLUMN - 14;
		Ui.card(g, x, y, w, ME - 2, Ui.CARD);
		boolean ready = net.state == SocialClient.State.READY;
		Heads.withDot(g, mod, net.myId, x + 6, y + 6, 20, ready, Ui.CARD);
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, net.myName, w - 38), x + 32, y + 11, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, tr(ready ? "me.online" : "me.offline"), x + 32, y + 21.5f, ready ? Ui.ONLINE : Ui.MUTED);
	}

	/** Beschriftung rechts neben einem Knopf der Leiste. */
	private void tooltip(Canvas g, String text, int x, int y, int size) {
		if (hits.hover(x, y, size, size)) later = () -> label(g, text, x + size + 6, y + size / 2 - 8);
	}

	/** Wird am Ende der jeweiligen Seite gezeichnet, damit nichts darüber liegt. */
	private Runnable later;

	private void label(Canvas g, String text, int x, int y) {
		int w = Ui.width(Ui.Type.SMALL, text) + 12;
		x = Math.min(x, px + pw - w - 4);
		g.shadow(x, y, w, 16, 6, 4, 30);
		Ui.card(g, x, y, w, 16, Ui.CARD_HOVER);
		Ui.text(g, Ui.Type.SMALL, text, x + 6, y + 8, Ui.TEXT);
	}

	void flushTooltip() {
		if (later != null) later.run();
		later = null;
	}

	// ---------------------------------------------------------------- Liste der Chats

	private ChatMessage last(Friend f) {
		Conversation c = net.conversation(f.id);
		return c.messages.isEmpty() ? null : c.messages.get(c.messages.size() - 1);
	}

	private void chats(Canvas g) {
		int x = px + RAIL + 10;
		int w = COLUMN - 20;
		Ui.text(g, Ui.Type.BIG, tr("page.chats"), x, py + 21, Ui.TEXT);
		field(g, search, x, py + 36, w, 20);

		int top = py + 62;
		int bottom = py + ph - 9 - ME;
		me(g);
		String filter = search.value().toLowerCase(Locale.ROOT);
		List<Friend> shown = new ArrayList<>(net.friends);
		shown.removeIf(f -> !f.name.toLowerCase(Locale.ROOT).contains(filter));
		// Zuletzt geschrieben zuerst; ohne Nachrichten bleibt die Reihenfolge online, dann Name.
		shown.sort(Comparator.comparingLong(f -> last(f) == null ? 0 : -last(f).at()));
		int y = top - list.pos;
		g.enableScissor(px + RAIL, top, px + RAIL + COLUMN, bottom);
		hits.clip(px + RAIL, top, px + RAIL + COLUMN, bottom);
		for (Friend f : shown) {
			if (y > top - 34 && y < bottom) chatRow(g, f, x - 4, y, w + 8);
			y += 35;
		}
		hits.unclip();
		g.disableScissor();
		list.limit(y + list.pos - bottom);
		list.bar(g, px + RAIL + COLUMN - 1, top, bottom - top, false);
		if (shown.isEmpty() && net.state == SocialClient.State.READY) {
			Ui.centered(g, Ui.Type.SMALL, tr(net.friends.isEmpty() ? "empty.none" : "search.none"), x + w / 2f, top + 18, Ui.MUTED);
		}
	}

	private void chatRow(Canvas g, Friend f, int x, int y, int w) {
		boolean active = isShowing(f.id);
		boolean hover = hits.hover(x, y, w, 33);
		if (active) {
			Ui.round(g, x, y, w, 33, 6, Ui.alpha(Ui.ACCENT, 0x2A));
			Ui.accent(g, x, y + 9, 3, 15, 2);
		}
		else if (hover) Ui.round(g, x, y, w, 33, 6, Ui.CARD);
		preview(f);
		Heads.withDot(g, mod, f.id, x + 6, y + 6, 21, f.online, active ? Ui.mix(Ui.LIST, Ui.ACCENT, 0.17) : hover ? Ui.CARD : Ui.LIST);

		ChatMessage m = last(f);
		String time = m == null ? "" : shortTime(m);
		int tw = Ui.width(Ui.Type.TINY, time);
		int text = x + 34;
		int room = w - 40;
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, f.name, room - tw - 5), text, y + 11, f.online || f.unread > 0 ? Ui.TEXT : Ui.SOFT);
		Ui.text(g, Ui.Type.TINY, time, x + w - 7 - tw, y + 11, f.unread > 0 ? Ui.ACCENT : Ui.MUTED);

		boolean live = net.call != null && net.call.peer.equals(f.id) || f.typingUntil > System.currentTimeMillis();
		String line = live || m == null ? status(f) : m.locked() ? tr("message.locked")
			: (m.from().equals(net.myId) ? tr("preview.me") + " " : "") + (m.text().isEmpty() ? tr("preview.image") : m.text().replace('\n', ' '));
		int right = f.unread > 0 ? 18 : 0;
		Ui.text(g, f.unread > 0 ? Ui.Type.SMALL_BOLD : Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL_BOLD, line, room - right), text, y + 22,
			live ? Ui.ONLINE : f.unread > 0 ? Ui.TEXT : Ui.MUTED);
		if (f.unread > 0) Ui.badge(g, f.unread, x + w - 6, y + 23);
		hits.add(x, y, w, 33, () -> select(f.id));
	}

	/** Lädt den Verlauf für die Vorschau, höchstens ein paar pro Sekunde. */
	private void preview(Friend f) {
		Conversation c = net.conversation(f.id);
		long now = System.currentTimeMillis();
		if (c.loaded || c.loading || now - lastPreview < 200) return;
		lastPreview = now;
		net.loadHistory(f.id);
	}

	private String shortTime(ChatMessage m) {
		LocalDate d = day(m);
		LocalDate today = LocalDate.now();
		return d.equals(today) ? time(m) : d.equals(today.minusDays(1)) ? tr("day.yesterday") : d.format(SHORT_DAY);
	}

	private static String time(ChatMessage m) {
		return Instant.ofEpochMilli(m.at()).atZone(ZoneId.systemDefault()).format(TIME);
	}

	void field(Canvas g, TextInput t, int x, int y, int w, int h) {
		t.render(g, x, y, w, h, false);
		hits.add(x, y, w, h, () -> focus(t));
	}

	String status(Friend f) {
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

	// ---------------------------------------------------------------- Seiten ohne Chat

	private void centeredPage(Canvas g, String icon, String title, String text, int x, int w, String button, Runnable action) {
		List<String> lines = Ui.wrap(Ui.Type.REGULAR, text, Math.min(230, w - 40));
		int h = 58 + 18 + lines.size() * 12 + (button == null ? 0 : 32);
		int cx = x + w / 2;
		int y = py + (ph - h) / 2;
		g.dot(cx - 34, y - 12, 68, Ui.alpha(Ui.ACCENT, 0x10));
		g.dot(cx - 27, y - 5, 54, Ui.alpha(Ui.ACCENT, 0x18));
		Ui.accent(g, cx - 19, y + 3, 38, 38, 19);
		Ui.icon(g, icon, cx - 10, y + 12, 20, Ui.ON_ACCENT);
		y += 62;
		Ui.centered(g, Ui.Type.TITLE, title, cx, y, Ui.TEXT);
		y += 17;
		for (String l : lines) {
			Ui.centered(g, Ui.Type.REGULAR, l, cx, y, Ui.MUTED);
			y += 12;
		}
		if (button != null) hits.textButton(g, button, cx - 60, y + 3, 120, 22, Ui.ACCENT, Ui.ON_ACCENT, action);
		flushTooltip();
	}

	private void empty(Canvas g) {
		boolean none = net.friends.isEmpty();
		centeredPage(g, none ? "users" : "chat", tr(none ? "empty.none" : "empty.pick"), tr(none ? "empty.none.text" : "empty.pick.text"),
			px + RAIL + COLUMN, pw - RAIL - COLUMN, none ? tr("empty.add") : null, () -> {
				show(Page.FRIENDS);
				focus(add);
			});
	}

	private void connection(Canvas g, int x, int w) {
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
		String address = mod.config.address().replaceFirst("#.*", "");
		centeredPage(g, s.equals("connecting") ? "globe" : "lock", tr("connection." + s), tr("connection." + s + ".text", address), x, w,
			tr("connection.retry"), () -> net.connect(mod.config.address()));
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

	private void chat(Canvas g, Friend f) {
		int x = px + RAIL + COLUMN;
		int w = pw - RAIL - COLUMN;
		Conversation c = net.conversation(f.id);
		if (!c.loaded) net.loadHistory(f.id);
		net.markRead(f);
		header(g, f, x, w);

		// Eingabeleiste
		int iy = py + ph - 34;
		int bottom = iy - 5;
		if (pending != null || busy) {
			bottom -= 58;
			pendingBar(g, f, x + 10, bottom + 3, w - 20);
		}
		if (net.keyChanged(f)) {
			bottom -= 46;
			keyWarning(g, f, x + 10, bottom + 3, w - 20);
		}
		Ui.round(g, x + 10, iy, w - 24, 26, 7, Ui.CARD);
		g.border(x + 10, iy, w - 24, 26, 7, focused == write ? Ui.alpha(Ui.ACCENT, 0xB0) : Ui.LINE);
		hits.button(g, "image", x + 13, iy + 3, 20, Ui.NONE, Ui.MUTED, this::pickImage);
		hits.button(g, "camera", x + 34, iy + 3, 20, Ui.NONE, Ui.MUTED, this::latestScreenshot);
		write.render(g, x + 53, iy + 3, w - 53 - 38, 20, true);
		hits.add(x + 55, iy, w - 55 - 38, 26, () -> focus(write));
		boolean ready = !write.value().isBlank() || pending != null;
		hits.button(g, "send", x + w - 37, iy + 3, 20, ready ? Ui.ACCENT : Ui.CARD_HOVER, ready ? Ui.ON_ACCENT : Ui.MUTED, this::submitMessage);

		messages(g, f, c, x, py + HEAD + 1, w, bottom);
		if (hits.hover(x + 13, iy + 3, 20, 20)) label(g, tr("chat.image"), x + 13, iy - 16);
		if (hits.hover(x + 34, iy + 3, 20, 20)) label(g, tr("chat.screenshot"), x + 34, iy - 16);
		flushTooltip();
	}

	private void header(Canvas g, Friend f, int x, int w) {
		Call call = net.call;
		boolean here = call != null && call.peer.equals(f.id);
		if (here && mod.voice.peerTalking()) Ui.round(g, x + 10, py + 7, 26, 26, 9, Ui.ONLINE);
		Heads.withDot(g, mod, f.id, x + 12, py + 9, 22, f.online, Ui.CONTENT);
		int bx = x + w - 36;
		hits.button(g, "more", bx, py + 9, 22, Ui.CARD, Ui.SOFT, () -> {
			menu = true;
			confirm = "";
		});
		if (here) {
			Overlay.callButtons(mod, g, hits, call, bx - 24, py + 10);
			bx -= call.state == Call.State.RINGING ? 24 : 47;
		} else if (call == null && f.online) {
			bx -= 26;
			hits.button(g, "phone", bx, py + 9, 22, Ui.ACCENT, Ui.ON_ACCENT, () -> net.startCall(f.id));
		}
		if (f.online && !f.server.isEmpty()) {
			bx -= 26;
			hits.button(g, "join", bx, py + 9, 22, Ui.CARD, Ui.SOFT, () -> mod.platform.join(f.server));
			int at = bx;
			if (hits.hover(bx, py + 9, 22, 22)) later = () -> label(g, tr("friends.join"), at - 20, py + 34);
		}
		int room = bx - 6 - (x + 41);
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, f.name, room), x + 41, py + 15, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, status(f), room), x + 41, py + 26, f.online ? Ui.ONLINE : Ui.MUTED);
	}

	private static LocalDate day(ChatMessage m) {
		return Instant.ofEpochMilli(m.at()).atZone(ZoneId.systemDefault()).toLocalDate();
	}

	/** Von unten nach oben, damit nachgeladene ältere Nachrichten die Ansicht nicht verschieben. */
	private void messages(Canvas g, Friend f, Conversation c, int x, int top, int w, int bottom) {
		if (c.loaded && c.messages.isEmpty()) {
			Heads.draw(g, mod, f.id, x + w / 2 - 18, (top + bottom) / 2 - 34, 36);
			Ui.centered(g, Ui.Type.REGULAR, tr("chat.empty", f.name), x + w / 2f, (top + bottom) / 2f + 16, Ui.MUTED);
			return;
		}
		int textMax = Math.min(230, w - 92);
		g.enableScissor(x, top, x + w, bottom);
		hits.clip(x, top, x + w, bottom);
		int y = bottom - 6 + chat.pos;
		int total = 6;
		for (int i = c.messages.size() - 1; i >= 0; i--) {
			ChatMessage m = c.messages.get(i);
			ChatMessage prev = i > 0 ? c.messages.get(i - 1) : null;
			ChatMessage next = i + 1 < c.messages.size() ? c.messages.get(i + 1) : null;
			boolean mine = m.from().equals(net.myId);
			boolean newDay = prev == null || !day(prev).equals(day(m));
			boolean first = newDay || !together(prev, m);
			boolean last = next == null || !together(m, next) || !day(m).equals(day(next));

			String shown = m.locked() ? tr("message.locked") : m.text();
			List<String> lines = shown.isEmpty() ? List.of() : wrapped.computeIfAbsent(m.id(), k -> Ui.wrap(Ui.Type.REGULAR, shown, m.hasImage() ? IMG_W - 8 : textMax));
			int imgH = m.hasImage() ? IMG_H + 6 : 0;
			int h = imgH + (lines.isEmpty() ? 0 : lines.size() * 11 + 9);
			int by = y - h;
			if (by < bottom && y > top) {
				hits.add(x, by, w, h, () -> { });
				int bw = m.hasImage() ? IMG_W + 6 : 0;
				for (String l : lines) bw = Math.max(bw, Ui.width(Ui.Type.REGULAR, l) + 16);
				int left = mine ? x + w - 15 - bw : x + 33;
				int near = 4;
				int round = Math.min(7, h / 2);
				near = Math.min(near, round);
				if (mine) g.bubble(left, by, bw, h, round, first ? round : near, near, round, Ui.ACCENT, Ui.ACCENT_2);
				else g.bubble(left, by, bw, h, first ? round : near, round, round, near, Ui.CARD, Ui.CARD);
				if (!mine && last) Heads.draw(g, mod, f.id, x + 11, y - 17, 17);
				if (m.hasImage()) picture(g, m, left + 3, by + 3);
				for (int k = 0; k < lines.size(); k++) {
					Ui.text(g, Ui.Type.REGULAR, lines.get(k), left + 8, by + imgH + 10 + k * 11, m.locked() ? Ui.MUTED : mine ? Ui.ON_ACCENT : Ui.TEXT);
				}
				if (last || hits.hover(x, by, w, h)) {
					String time = time(m);
					Ui.text(g, Ui.Type.TINY, time, mine ? left - 5 - Ui.width(Ui.Type.TINY, time) : left + bw + 5, y - 6, Ui.MUTED);
				}
			}
			int step = h + (first ? 8 : 2);
			y -= step;
			total += step;
			if (newDay) {
				if (y > top - 20 && y < bottom + 20) {
					String d = dayName(day(m));
					int dw = Ui.width(Ui.Type.TINY, d) + 14;
					Ui.round(g, x + (w - dw) / 2, y - 13, dw, 12, 6, Ui.CARD);
					Ui.centered(g, Ui.Type.TINY, d, x + w / 2f, y - 7, Ui.SOFT);
				}
				y -= 22;
				total += 22;
			}
		}
		hits.unclip();
		g.disableScissor();
		chat.limit(total - (bottom - top));
		chat.bar(g, x + w - 5, top + 3, bottom - top - 6, true);
		if (c.more && chat.pos >= chat.max - 40) net.loadHistory(f.id);
	}

	/** Aufeinanderfolgende Nachrichten derselben Person innerhalb von fünf Minuten. */
	private static boolean together(ChatMessage a, ChatMessage b) {
		return a.from().equals(b.from()) && b.at() - a.at() < 300_000;
	}

	private String dayName(LocalDate d) {
		LocalDate today = LocalDate.now();
		if (d.equals(today)) return tr("day.today");
		if (d.equals(today.minusDays(1))) return tr("day.yesterday");
		return d.format(DAY);
	}

	private void picture(Canvas g, ChatMessage m, int x, int y) {
		ImageCache.Entry e = images.get(mod, m.image(), m.imageKey());
		Ui.round(g, x, y, IMG_W, IMG_H, 7, 0x60000000);
		if (e.ready()) {
			// Füllt den Rahmen aus; das ganze Bild gibt es im Vollbild.
			double k = Math.max(IMG_W / (double) e.thumb.getWidth(), IMG_H / (double) e.thumb.getHeight());
			int iw = (int) Math.ceil(e.thumb.getWidth() * k);
			int ih = (int) Math.ceil(e.thumb.getHeight() * k);
			g.clipRound(x, y, IMG_W, IMG_H, 7);
			g.image(e.thumb, x + (IMG_W - iw) / 2, y + (IMG_H - ih) / 2, iw, ih, true);
			g.disableScissor();
			hits.add(x, y, IMG_W, IMG_H, () -> openFullscreen(e));
		} else {
			Ui.centered(g, Ui.Type.SMALL, tr(e.failed ? "image.failed" : "image.loading"), x + IMG_W / 2f, y + IMG_H / 2f, Ui.MUTED);
		}
	}

	private static int[] inside(ImageCache.Entry e, int w, int h) {
		double k = Math.min(w / (double) e.thumb.getWidth(), h / (double) e.thumb.getHeight());
		return new int[] {Math.max(1, (int) (e.thumb.getWidth() * k)), Math.max(1, (int) (e.thumb.getHeight() * k))};
	}

	private void pendingBar(Canvas g, Friend f, int x, int y, int w) {
		Ui.card(g, x, y, w, 52, Ui.CARD);
		if (pendingView != null && pendingView.ready()) {
			int[] s = inside(pendingView, 70, 42);
			g.image(pendingView.thumb, x + 6 + (70 - s[0]) / 2, y + 5 + (42 - s[1]) / 2, s[0], s[1], true);
		}
		Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, tr(busy ? "image.working" : "image.ready", f.name), w - 116), x + 86, y + 26, Ui.TEXT);
		if (!busy) hits.button(g, "close", x + w - 26, y + 17, 18, Ui.NONE, Ui.SOFT, this::dropPending);
	}

	/** Senden bleibt gesperrt, bis der neue Schlüssel bestätigt ist. */
	private void keyWarning(Canvas g, Friend f, int x, int y, int w) {
		Ui.card(g, x, y, w, 40, Ui.CARD);
		Ui.icon(g, "lock", x + 9, y + 13, 14, Ui.ACCENT);
		List<String> lines = Ui.wrap(Ui.Type.SMALL, tr("key.changed", f.name), w - 116);
		int n = Math.min(3, lines.size());
		for (int i = 0; i < n; i++) Ui.text(g, Ui.Type.SMALL, lines.get(i), x + 30, y + 20 + (i - (n - 1) / 2f) * 10, Ui.TEXT);
		hits.textButton(g, tr("key.check"), x + w - 78, y + 10, 70, 20, Ui.ACCENT, Ui.ON_ACCENT, () -> code = true);
	}

	private void code(Canvas g, Friend f) {
		hits.add(0, 0, width, height, () -> code = false);
		boolean changed = net.keyChanged(f);
		int w = Math.min(290, width - 30);
		List<String> text = Ui.wrap(Ui.Type.REGULAR, tr(changed ? "code.changed" : "code.text", f.name), w - 32);
		int h = 116 + text.size() * 12;
		int x = (width - w) / 2;
		int y = (height - h) / 2;
		g.fill(0, 0, width, height, 0xB0050608);
		g.shadow(x, y, w, h, 8, 10, 22);
		g.round(x, y, w, h, 8, Ui.CARD);
		g.border(x, y, w, h, 8, 0x24FFFFFF);
		hits.add(x, y, w, h, () -> { });
		Ui.icon(g, "lock", x + 15, y + 13, 14, Ui.ACCENT);
		Ui.text(g, Ui.Type.TITLE, tr("code.title"), x + 34, y + 20, Ui.TEXT);
		String c = net.safetyCode(f);
		Ui.round(g, x + 16, y + 34, w - 32, 36, 9, Ui.FIELD);
		Ui.centered(g, Ui.Type.TITLE, c.isEmpty() ? "–" : c.substring(0, 17), x + w / 2f, y + 45, Ui.ACCENT);
		if (!c.isEmpty()) Ui.centered(g, Ui.Type.TITLE, c.substring(18), x + w / 2f, y + 59, Ui.ACCENT);
		for (int i = 0; i < text.size(); i++) Ui.text(g, Ui.Type.REGULAR, text.get(i), x + 16, y + 82 + i * 12, Ui.SOFT);
		int by = y + h - 30;
		if (changed) {
			int half = (w - 38) / 2;
			hits.textButton(g, tr("code.later"), x + 16, by, half, 20, Ui.CARD, Ui.TEXT, () -> code = false);
			hits.textButton(g, tr("code.trust"), x + 22 + half, by, half, 20, Ui.ACCENT, Ui.ON_ACCENT, () -> {
				net.trustKey(f);
				wrapped.clear();
				code = false;
			});
		} else {
			hits.textButton(g, tr("code.close"), x + 16, by, w - 32, 20, Ui.CARD, Ui.TEXT, () -> code = false);
		}
	}

	// ---------------------------------------------------------------- Menü und Vollbild

	private void menu(Canvas g, Friend f) {
		hits.add(0, 0, width, height, () -> menu = false);
		int w = 138;
		int x = px + pw - w - 10;
		int y = py + 34;
		g.shadow(x, y, w, 74, 10, 8, 24);
		Ui.card(g, x, y, w, 74, Ui.CARD);
		hits.add(x, y, w, 74, () -> { });
		menuItem(g, "lock", tr("code.title"), x + 4, y + 4, w - 8, Ui.SOFT, Ui.TEXT, () -> {
			menu = false;
			code = true;
		});
		String[] keys = {"remove", "block"};
		for (int i = 0; i < 2; i++) {
			String key = keys[i];
			boolean sure = confirm.equals(key);
			menuItem(g, i == 0 ? "close" : "block", tr("menu." + key + (sure ? ".sure" : "")), x + 4, y + 26 + i * 22, w - 8, Ui.DANGER, sure ? Ui.DANGER : Ui.TEXT, () -> {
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

	private void menuItem(Canvas g, String icon, String text, int x, int y, int w, int iconColor, int color, Runnable action) {
		if (hits.hover(x, y, w, 21)) Ui.round(g, x, y, w, 21, 7, Ui.CARD_HOVER);
		Ui.icon(g, icon, x + 6, y + 5, 11, iconColor);
		Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, text, w - 28), x + 23, y + 10.5f, color);
		hits.add(x, y, w, 21, action);
	}

	private void fullscreen(Canvas g) {
		ImageCache.Entry e = fullscreen;
		if (!e.ready()) {
			fullscreen = null;
			return;
		}
		hits.add(0, 0, width, height, () -> fullscreen = null);
		g.fill(0, 0, width, height, 0xEE050608);
		int[] s = inside(e, width - 40, height - 56);
		g.image(fullImage, (width - s[0]) / 2, 34 + (height - 56 - s[1]) / 2, s[0], s[1], true);
		hits.button(g, "close", width - 30, 7, 22, Ui.CARD, Ui.TEXT, () -> fullscreen = null);
		hits.button(g, "save", width - 56, 7, 22, Ui.CARD, Ui.TEXT, () -> save(e.data));
	}

	private Path screenshots() {
		return mod.platform.gameDir().resolve("screenshots");
	}

	private void save(byte[] data) {
		String name = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS")) + (data[0] == (byte) 0x89 ? ".png" : ".jpg");
		try {
			Path dir = Files.createDirectories(screenshots().resolve("NaviraSOCIALS"));
			Files.write(dir.resolve(name), data);
			mod.overlay.toast(tr("title.image"), tr("image.saved"));
		} catch (IOException e) {
			mod.onError("save_failed", "");
		}
	}

	// ================================================================ Aktionen

	void submitFriend() {
		String name = add.value().trim();
		if (name.isEmpty()) {
			focus(add);
			return;
		}
		net.addFriend(name);
		add.set("");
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
			chat.pos = 0;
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
				chat.pos = 0;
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
		}, "NaviraSOCIALS-Dateiauswahl");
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
				dirty = true;
			}
		}, mod.platform::execute);
	}

	// ================================================================ Eingaben

	public void filesDropped(List<Path> files) {
		if (!files.isEmpty() && page == Page.CHATS) attach(files.get(0));
	}

	/** Klick mit der linken Maustaste. */
	public void click(double mx, double my) {
		mx /= zoom;
		my /= zoom;
		dirty = true;
		if (capturing() != null) {
			captured(); // irgendwohin geklickt: abbrechen
			return;
		}
		focus(null);
		hits.click(mx, my);
	}

	public void released() {
		settingsPage.release();
		dirty = true;
	}

	public void scroll(double mx, double my, double dy) {
		mx /= zoom;
		my /= zoom;
		int step = -(int) Math.round(dy * 24);
		dirty = true;
		if (page == Page.SETTINGS) settingsPage.scroll(step);
		else if (menu || code || fullscreen != null) return;
		else if (page == Page.FRIENDS) friendsPage.scroll.move(step);
		else if (mx < px + RAIL + COLUMN) list.move(step);
		else chat.move(-step);
	}

	public void typed(String text) {
		if (focused == null) return;
		focused.insert(text);
		if (focused == write && selected != null) net.typing(selected);
		dirty = true;
	}

	public void key(Key key, boolean ctrl) {
		dirty = true;
		if (key == Key.ESCAPE) {
			if (fullscreen != null) fullscreen = null;
			else if (menu) menu = false;
			else if (code) code = false;
			else if (page == Page.SETTINGS && settingsPage.popupOpen()) settingsPage.closePopup();
			else mod.platform.closeScreen();
			return;
		}
		if (focused == null) return;
		if (key == Key.ENTER) {
			if (focused == add) submitFriend();
			else if (focused == write) submitMessage();
			else if (focused == settingsPage.address) settingsPage.submitAddress();
			else if (focused == settingsPage.pairCode) settingsPage.submitCode();
			return;
		}
		focused.key(key, ctrl);
	}
}
