package eu.codeflash.navirasocials.ui;

import eu.codeflash.navirasocials.Config;
import eu.codeflash.navirasocials.core.Call;
import eu.codeflash.navirasocials.core.Device;
import eu.codeflash.navirasocials.core.Friend;
import eu.codeflash.navirasocials.core.PairAsk;
import eu.codeflash.navirasocials.voice.VoiceEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Einstellungen in Kategorien. Änderungen gelten sofort und werden gleich gespeichert. */
final class SettingsPage {
	private static final String[][] CATEGORIES = {{"general", "bell"}, {"voice", "volume"}, {"keys", "keyboard"},
		{"connection", "globe"}, {"devices", "laptop"}, {"blocked", "block"}};
	private static final int ITEM = 20;

	private final SocialView v;
	private final Config config;
	final TextInput address;
	final TextInput pairCode;
	/** Funktion, deren neue Taste gerade gesucht wird. */
	String capturing;
	private String category = "general";
	private final SocialView.Scroll scroll = new SocialView.Scroll();
	private List<String> mics = List.of();
	private List<String> speakers = List.of();

	// Schieberegler, der gerade gezogen wird
	private boolean dragging;
	private int sliderX, sliderW;

	// Aufgeklappte Auswahl
	private List<String> choices;
	private String chosen;
	private Consumer<String> choose;
	private int popX, popY, popW;
	private final SocialView.Scroll popScroll = new SocialView.Scroll();

	SettingsPage(SocialView v) {
		this.v = v;
		config = v.mod.config;
		address = new TextInput(v.mod.platform, () -> v.tr("settings.server.hint"), 200);
		pairCode = new TextInput(v.mod.platform, () -> v.tr("settings.pair.hint"), 12);
	}

	void open() {
		address.set(config.server);
		// Geräte abfragen kann dauern, deshalb nicht im Bildaufbau.
		CompletableFuture.runAsync(() -> {
			List<String> m = VoiceEngine.microphones();
			List<String> s = VoiceEngine.speakers();
			v.mod.platform.execute(() -> {
				mics = m;
				speakers = s;
				v.invalidate();
			});
		});
	}

	void close() {
		capturing = null;
		closePopup();
		release();
	}

	// ---------------------------------------------------------------- Zeichnen

	void draw(Canvas g) {
		int x = v.px + SocialView.RAIL + 10;
		int w = SocialView.COLUMN - 20;
		Ui.text(g, Ui.Type.BIG, v.tr("page.settings"), x, v.py + 20, Ui.TEXT);
		int y = v.py + 38;
		for (String[] c : CATEGORIES) {
			boolean active = c[0].equals(category);
			if (active) Ui.round(g, x - 4, y, w + 8, 25, 6, Ui.alpha(Ui.ACCENT, 0x2A));
			else if (v.hits.hover(x - 4, y, w + 8, 25)) Ui.round(g, x - 4, y, w + 8, 25, 6, Ui.CARD);
			Ui.icon(g, c[1], x + 4, y + 6, 13, active ? Ui.ACCENT : Ui.MUTED);
			Ui.text(g, active ? Ui.Type.BOLD : Ui.Type.REGULAR, Ui.fit(Ui.Type.BOLD, v.tr("settings.cat." + c[0]), w - 26), x + 24, y + 12.5f, active ? Ui.TEXT : Ui.SOFT);
			v.hits.add(x - 4, y, w + 8, 25, () -> {
				category = c[0];
				if (c[0].equals("devices")) v.net.loadDevices();
				scroll.pos = 0;
				capturing = null;
			});
			y += 28;
		}

		int left = v.px + SocialView.RAIL + SocialView.COLUMN;
		int right = v.px + v.pw;
		int cx = left + 14;
		int cw = right - left - 30;
		Ui.text(g, Ui.Type.TITLE, v.tr("settings.cat." + category), cx, v.py + 20, Ui.TEXT);
		int top = v.py + 34;
		int bottom = v.py + v.ph - 6;
		g.enableScissor(left, top, right, bottom);
		v.hits.clip(left, top, right, bottom);
		int end = switch (category) {
			case "voice" -> voice(g, cx, top + 2 - scroll.pos, cw);
			case "keys" -> keys(g, cx, top + 2 - scroll.pos, cw);
			case "connection" -> connection(g, cx, top + 2 - scroll.pos, cw);
			case "devices" -> devices(g, cx, top + 2 - scroll.pos, cw);
			case "blocked" -> blocked(g, cx, top + 2 - scroll.pos, cw);
			default -> general(g, cx, top + 2 - scroll.pos, cw);
		};
		v.hits.unclip();
		g.disableScissor();
		scroll.limit(end + scroll.pos - bottom + 6);
		scroll.bar(g, right - 3, top, bottom - top, false);
		v.flushTooltip();
	}

	/** Zeile als Karte: links Name und Erklärung, rechts control breit Platz. Liefert die Höhe. */
	private int row(Canvas g, String key, int x, int y, int w, int control) {
		return row(g, key, x, y, w, control, 0);
	}

	/** Mit extra Platz unter dem Text, etwa für einen Regler. */
	private int row(Canvas g, String key, int x, int y, int w, int control, int extra) {
		List<String> text = Ui.wrap(Ui.Type.SMALL, v.tr("settings." + key + ".text"), w - control - 26);
		int h = 25 + text.size() * 9 + extra;
		Ui.card(g, x, y, w, h, Ui.CARD);
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, v.tr("settings." + key), w - control - 26), x + 10, y + 11, Ui.TEXT);
		for (int i = 0; i < text.size(); i++) Ui.text(g, Ui.Type.SMALL, text.get(i), x + 10, y + 21.5f + i * 9, Ui.MUTED);
		return h;
	}

	private int toggle(Canvas g, String key, boolean on, int x, int y, int w, Runnable change) {
		int h = row(g, key, x, y, w, 30);
		int tx = x + w - 38;
		int ty = y + h / 2 - 8;
		if (on) Ui.accent(g, tx, ty, 28, 16, 8);
		else Ui.round(g, tx, ty, 28, 16, 8, Ui.FIELD);
		Ui.round(g, on ? tx + 14 : tx + 2, ty + 2, 12, 12, 6, on ? 0xFFFFFFFF : Ui.MUTED);
		v.hits.add(x, y, w, h, () -> {
			change.run();
			config.save();
		});
		return y + h + 4;
	}

	private int general(Canvas g, int x, int y, int w) {
		y = toggle(g, "notify", config.notifications, x, y, w, () -> config.notifications ^= true);
		y = toggle(g, "sounds", config.sounds, x, y, w, () -> config.sounds ^= true);
		y = toggle(g, "share", config.shareServer, x, y, w, () -> config.shareServer ^= true);
		y = colors(g, x, y, w);
		return sizes(g, x, y, w);
	}

	private int sizes(Canvas g, int x, int y, int w) {
		int h = row(g, "size", x, y, w, 0, 26);
		int bw = (w - 16) / 3;
		int by = y + h - 25;
		Ui.round(g, x + 8, by, bw * 3, 19, 5, Ui.FIELD);
		int i = 0;
		for (String size : new String[] {"small", "medium", "large"}) {
			int bx = x + 8 + i++ * bw;
			boolean active = size.equals(config.windowSize);
			if (active) Ui.accent(g, bx + 2, by + 2, bw - 4, 15, 4);
			Ui.centered(g, Ui.Type.SMALL_BOLD, v.tr("settings.size." + size), bx + bw / 2f, by + 9.5f, active ? Ui.ON_ACCENT : Ui.SOFT);
			v.hits.add(bx, by, bw, 19, () -> {
				config.windowSize = size;
				config.save();
			});
		}
		return y + h + 4;
	}

	/** Akzentfarbe als Reihe runder Farbfelder. */
	private int colors(Canvas g, int x, int y, int w) {
		int h = row(g, "color", x, y, w, Ui.THEMES.length * 19);
		int bx = x + w - 6 - Ui.THEMES.length * 19;
		int by = y + h / 2 - 8;
		for (String t : Ui.THEMES) {
			boolean on = t.equals(config.color);
			if (on) g.dot(bx, by, 16, 0xFFFFFFFF);
			g.dot(bx + 1.5, by + 1.5, 13, Ui.CARD);
			g.dot(bx + 3, by + 3, 10, Ui.themeColor(t));
			v.hits.add(bx, by, 16, 16, () -> {
				config.color = t;
				config.save();
			});
			bx += 19;
		}
		return y + h + 6;
	}

	// ---------------------------------------------------------------- Sprache und Ton

	private int voice(Canvas g, int x, int y, int w) {
		// Aktivierung: zwei Möglichkeiten nebeneinander
		int h = row(g, "mode", x, y, w, 0, 26);
		Ui.round(g, x + 8, y + h - 26, w - 16, 20, 7, Ui.FIELD);
		int half = (w - 20) / 2;
		for (int i = 0; i < 2; i++) {
			boolean ptt = i == 1;
			boolean active = config.pushToTalk == ptt;
			int bx = x + 10 + i * half;
			v.hits.textButton(g, v.tr(ptt ? "settings.mode.ptt" : "settings.mode.open"), bx, y + h - 24, half, 16,
				active ? Ui.ACCENT : Ui.NONE, active ? Ui.ON_ACCENT : Ui.SOFT, () -> {
					config.pushToTalk = ptt;
					config.save();
				});
		}
		y += h + 6;
		y = device(g, "mic", config.microphone, mics, x, y, w, s -> config.microphone = s);
		y = device(g, "speaker", config.speaker, speakers, x, y, w, s -> config.speaker = s);

		h = row(g, "volume", x, y, w, 40, 16);
		String percent = config.volume + " %";
		Ui.text(g, Ui.Type.BOLD, percent, x + w - 10 - Ui.width(Ui.Type.BOLD, percent), y + 11, Ui.ACCENT);
		sliderX = x + 12;
		sliderW = w - 24;
		int sy = y + h - 11;
		int knob = sliderX + Math.round(sliderW * config.volume / 200f);
		Ui.round(g, sliderX, sy - 2, sliderW, 4, 2, Ui.FIELD);
		if (knob - sliderX > 3) Ui.accent(g, sliderX, sy - 2, knob - sliderX, 4, 2);
		Ui.round(g, knob - 5, sy - 5, 10, 10, 5, 0xFFFFFFFF);
		v.hits.add(x + 4, sy - 8, w - 8, 16, () -> dragging = true);
		return y + h + 6;
	}

	private int device(Canvas g, String key, String current, List<String> all, int x, int y, int w, Consumer<String> set) {
		int bw = Math.min(150, w * 48 / 100);
		int h = row(g, key, x, y, w, bw);
		int bx = x + w - bw - 8;
		int by = y + h / 2 - 10;
		boolean hover = v.hits.hover(bx, by, bw, 20);
		Ui.round(g, bx, by, bw, 20, 7, Ui.FIELD);
		g.border(bx, by, bw, 20, 7, hover ? 0x40FFFFFF : Ui.LINE);
		String name = current == null || current.isEmpty() ? v.tr("settings.default") : current;
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, name, bw - 26), bx + 8, by + 10, Ui.TEXT);
		Ui.icon(g, "down", bx + bw - 16, by + 5, 10, Ui.MUTED);
		v.hits.add(bx, by, bw, 20, () -> {
			choices = new ArrayList<>(all);
			choices.add(0, "");
			chosen = current == null ? "" : current;
			popX = bx;
			popW = bw;
			popY = by + 22;
			popScroll.pos = 0;
			choose = s -> {
				set.accept(s);
				config.save();
				if (v.net.call != null && v.net.call.state == Call.State.LIVE) v.mod.voice.start(config.microphone, config.speaker);
			};
		});
		return y + h + 6;
	}

	/** Verschiebt den Regler mit der Maus; true, wenn neu gezeichnet werden muss. */
	boolean drag(int mx) {
		if (!dragging || sliderW <= 0) return false;
		int value = Math.max(0, Math.min(200, Math.round((mx - sliderX) * 40f / sliderW) * 5));
		if (value == config.volume) return false;
		config.volume = value;
		return true;
	}

	void release() {
		if (dragging) config.save();
		dragging = false;
	}

	// ---------------------------------------------------------------- Tasten

	private int keys(Canvas g, int x, int y, int w) {
		for (String key : new String[] {"open", "mute", "talk"}) {
			int bw = Math.min(82, w * 38 / 100);
			boolean changed = !v.mod.platform.keyIsDefault(key);
			int h = row(g, "key." + key, x, y, w, changed ? bw + 22 : bw);
			boolean waiting = key.equals(capturing);
			int bx = x + w - bw - 8;
			int by = y + h / 2 - 10;
			String conflict = v.mod.platform.keyConflict(key);
			if (waiting) Ui.accent(g, bx - 1, by - 1, bw + 2, 22, 8);
			Ui.round(g, bx, by, bw, 20, 7, Ui.FIELD);
			g.border(bx, by, bw, 20, 7, !conflict.isEmpty() ? Ui.DANGER : v.hits.hover(bx, by, bw, 20) ? 0x50FFFFFF : 0x24FFFFFF);
			Ui.centered(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, waiting ? v.tr("settings.key.press") : v.mod.platform.keyName(key), bw - 8), bx + bw / 2f, by + 10,
				waiting ? Ui.ACCENT : Ui.TEXT);
			v.hits.add(bx, by, bw, 20, () -> capturing = key);
			if (changed) {
				v.hits.button(g, "undo", bx - 21, by + 1, 18, Ui.NONE, Ui.MUTED, () -> v.mod.platform.resetKey(key));
			}
			y += h + 3;
			if (!conflict.isEmpty()) {
				Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, v.tr("settings.key.conflict", conflict), w - 12), x + 10, y + 5, Ui.DANGER);
				y += 12;
			}
			y += 3;
		}
		for (String l : Ui.wrap(Ui.Type.SMALL, v.tr("settings.key.help"), w - 8)) {
			Ui.text(g, Ui.Type.SMALL, l, x + 4, y + 7, Ui.MUTED);
			y += 10;
		}
		return y + 6;
	}

	// ---------------------------------------------------------------- Verbindung und Blockierte

	private int connection(Canvas g, int x, int y, int w) {
		boolean ok = v.net.state == eu.codeflash.navirasocials.core.SocialClient.State.READY;
		Ui.card(g, x, y, w, 34, Ui.CARD);
		Ui.round(g, x + 11, y + 13, 8, 8, 4, ok ? Ui.ONLINE : Ui.DANGER);
		Ui.text(g, Ui.Type.BOLD, v.tr(ok ? "settings.connected" : "settings.disconnected"), x + 27, y + 12, Ui.TEXT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, v.tr(ok ? "settings.encrypted" : "settings.disconnected.text"), w - 36), x + 27, y + 23, Ui.MUTED);
		y += 40;
		int h = row(g, "server", x, y, w, 0, 28);
		int bw = Math.min(76, w / 3);
		v.field(g, address, x + 8, y + h - 28, w - bw - 22, 20);
		v.hits.textButton(g, v.tr("settings.connect"), x + w - bw - 8, y + h - 28, bw, 20, Ui.ACCENT, Ui.ON_ACCENT, this::submitAddress);
		return y + h + 6;
	}

	void submitAddress() {
		config.server = address.value().trim();
		config.save();
		v.focus(null);
		v.net.connect(config.address());
	}

	/** Geräte, die dasselbe Konto mitbenutzen, etwa die Website. */
	private int devices(Canvas g, int x, int y, int w) {
		PairAsk ask = v.net.pairAsk;
		if (ask != null) {
			List<String> text = Ui.wrap(Ui.Type.SMALL, v.tr("settings.pair.ask.text", ask.name()), w - 26);
			int h = 56 + text.size() * 9;
			Ui.card(g, x, y, w, h, Ui.CARD);
			Ui.text(g, Ui.Type.BOLD, v.tr("settings.pair.ask"), x + 10, y + 11, Ui.TEXT);
			for (int i = 0; i < text.size(); i++) Ui.text(g, Ui.Type.SMALL, text.get(i), x + 10, y + 21.5f + i * 9, Ui.MUTED);
			int by = y + h - 28;
			Ui.text(g, Ui.Type.TITLE, ask.check(), x + 10, by + 10, Ui.ACCENT);
			v.hits.textButton(g, v.tr("settings.pair.no"), x + w - 158, by, 74, 20, Ui.CARD_HOVER, Ui.TEXT, () -> v.net.rejectPairing(ask));
			v.hits.textButton(g, v.tr("settings.pair.yes"), x + w - 80, by, 72, 20, Ui.ACCENT, Ui.ON_ACCENT, () -> v.net.acceptPairing(ask));
			return y + h + 6;
		}
		int h = row(g, "pair", x, y, w, 0, 28);
		int bw = Math.min(90, w / 3);
		v.field(g, pairCode, x + 8, y + h - 28, w - bw - 22, 20);
		v.hits.textButton(g, v.tr("settings.pair.send"), x + w - bw - 8, y + h - 28, bw, 20, Ui.ACCENT, Ui.ON_ACCENT, this::submitCode);
		y += h + 6;
		if (v.net.devices.isEmpty()) {
			Ui.text(g, Ui.Type.REGULAR, v.tr("settings.devices.none"), x, y + 8, Ui.MUTED);
			return y + 16;
		}
		for (Device d : v.net.devices) {
			Ui.card(g, x, y, w, 32, Ui.CARD);
			Ui.icon(g, "laptop", x + 8, y + 9, 14, d.here() ? Ui.ACCENT : Ui.MUTED);
			Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, d.name(), w - 130), x + 30, y + 16, Ui.TEXT);
			v.hits.textButton(g, v.tr("settings.devices.remove"), x + w - 80, y + 6, 72, 20, Ui.CARD_HOVER, Ui.TEXT, () -> v.net.removeDevice(d.id()));
			y += 37;
		}
		return y;
	}

	/** Schickt den eingetippten Code an den Server. Groß oder klein ist egal. */
	void submitCode() {
		String code = pairCode.value().trim();
		if (code.isEmpty()) return;
		v.net.claimPairing(code);
		pairCode.set("");
	}

	private int blocked(Canvas g, int x, int y, int w) {
		if (v.net.blocked.isEmpty()) {
			Ui.text(g, Ui.Type.REGULAR, v.tr("settings.blocked.none"), x, y + 8, Ui.MUTED);
			return y + 16;
		}
		for (Friend b : v.net.blocked) {
			Ui.card(g, x, y, w, 32, Ui.CARD);
			Heads.draw(g, v.mod, b.id, x + 8, y + 7, 18);
			Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, b.name, w - 120), x + 34, y + 16, Ui.TEXT);
			v.hits.textButton(g, v.tr("settings.unblock"), x + w - 80, y + 6, 72, 20, Ui.CARD_HOVER, Ui.TEXT, () -> v.net.unblock(b.id));
			y += 37;
		}
		return y;
	}

	// ---------------------------------------------------------------- Auswahlliste

	boolean popupOpen() {
		return choices != null;
	}

	void closePopup() {
		choices = null;
	}

	void scroll(int by) {
		(popupOpen() ? popScroll : scroll).move(by);
	}

	void popup(Canvas g) {
		if (choices == null) return;
		v.hits.add(0, 0, v.width, v.height, this::closePopup);
		int bottom = v.py + v.ph - 6;
		int h = Math.min(choices.size() * ITEM + 8, Math.min(148, v.ph - 20));
		int y = Math.min(popY, bottom - h);
		g.shadow(popX, y, popW, h, 9, 8, 24);
		Ui.card(g, popX, y, popW, h, Ui.CARD);
		g.enableScissor(popX, y + 3, popX + popW, y + h - 3);
		v.hits.clip(popX, y + 3, popX + popW, y + h - 3);
		int iy = y + 4 - popScroll.pos;
		for (String c : choices) {
			if (v.hits.hover(popX + 4, iy, popW - 8, ITEM)) Ui.round(g, popX + 4, iy, popW - 8, ITEM, 6, Ui.CARD_HOVER);
			boolean on = c.equals(chosen);
			Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, c.isEmpty() ? v.tr("settings.default") : c, popW - 34), popX + 10, iy + ITEM / 2f, on ? Ui.ACCENT : Ui.TEXT);
			if (on) Ui.icon(g, "check", popX + popW - 18, iy + 5, 10, Ui.ACCENT);
			v.hits.add(popX + 4, iy, popW - 8, ITEM, () -> {
				Consumer<String> set = choose;
				closePopup();
				set.accept(c);
			});
			iy += ITEM;
		}
		v.hits.unclip();
		g.disableScissor();
		popScroll.limit(choices.size() * ITEM + 8 - h);
		popScroll.bar(g, popX + popW - 1, y + 4, h - 8, false);
	}
}
