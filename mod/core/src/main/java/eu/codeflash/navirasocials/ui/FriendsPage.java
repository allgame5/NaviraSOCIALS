package eu.codeflash.navirasocials.ui;

import eu.codeflash.navirasocials.core.Friend;

/** Freunde hinzufügen, Anfragen beantworten und alle Freunde auf einen Blick. */
final class FriendsPage {
	private final SocialView v;
	final SocialView.Scroll scroll = new SocialView.Scroll();

	FriendsPage(SocialView v) {
		this.v = v;
	}

	void draw(Canvas g) {
		int x = v.px + SocialView.RAIL + 16;
		int w = v.pw - SocialView.RAIL - 32;
		Ui.text(g, Ui.Type.BIG, v.tr("page.friends"), x, v.py + 20, Ui.TEXT);

		// Hinzufügen
		int bw = Math.min(92, w / 3);
		v.field(g, v.add, x, v.py + 36, w - bw - 6, 22);
		v.hits.textButton(g, v.tr("friends.add"), x + w - bw, v.py + 36, bw, 22, Ui.ACCENT, Ui.ON_ACCENT, v::submitFriend);

		int top = v.py + 64;
		int bottom = v.py + v.ph - 6;
		int y = top + 2 - scroll.pos;
		g.enableScissor(v.px + SocialView.RAIL, top, v.px + v.pw, bottom);
		v.hits.clip(v.px + SocialView.RAIL, top, v.px + v.pw, bottom);
		if (!v.net.incoming.isEmpty()) {
			y = section(g, v.tr("list.requests"), "" + v.net.incoming.size(), x, y);
			for (Friend f : v.net.incoming) {
				Ui.card(g, x, y, w, 34, Ui.CARD);
				Heads.draw(g, v.mod, f.id, x + 8, y + 7, 20);
				Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, f.name, w - 100), x + 36, y + 12, Ui.TEXT);
				Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, v.tr("friends.wants"), w - 100), x + 36, y + 23, Ui.MUTED);
				v.hits.button(g, "check", x + w - 54, y + 6, 22, Ui.ONLINE, Ui.ON_ACCENT, () -> v.net.accept(f.id));
				v.hits.button(g, "close", x + w - 29, y + 6, 22, Ui.CARD_HOVER, Ui.SOFT, () -> v.net.remove(f.id));
				y += 39;
			}
			y += 4;
		}
		if (!v.net.friends.isEmpty()) {
			long online = v.net.friends.stream().filter(f -> f.online).count();
			y = section(g, v.tr("page.friends"), v.tr("friends.online", online, v.net.friends.size()), x, y);
			int columns = w >= 330 ? 2 : 1;
			int cw = (w - (columns - 1) * 6) / columns;
			for (int i = 0; i < v.net.friends.size(); i++) {
				card(g, v.net.friends.get(i), x + i % columns * (cw + 6), y, cw);
				if (i % columns == columns - 1 || i == v.net.friends.size() - 1) y += 42;
			}
			y += 4;
		}
		if (!v.net.outgoing.isEmpty()) {
			y = section(g, v.tr("list.sent"), "" + v.net.outgoing.size(), x, y);
			for (Friend f : v.net.outgoing) {
				Ui.round(g, x, y, w, 28, 10, 0x80 << 24 | Ui.CARD & 0xFFFFFF);
				Heads.draw(g, v.mod, f.id, x + 8, y + 6, 16);
				Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, f.name, w - 70), x + 32, y + 14, Ui.SOFT);
				v.hits.button(g, "close", x + w - 25, y + 5, 18, Ui.NONE, Ui.MUTED, () -> v.net.remove(f.id));
				y += 32;
			}
		}
		if (v.net.friends.isEmpty() && v.net.incoming.isEmpty() && v.net.outgoing.isEmpty()) {
			for (String l : Ui.wrap(Ui.Type.REGULAR, v.tr("empty.none.text"), Math.min(240, w))) {
				Ui.centered(g, Ui.Type.REGULAR, l, x + w / 2f, y + 40, Ui.MUTED);
				y += 12;
			}
		}
		v.hits.unclip();
		g.disableScissor();
		scroll.limit(y + scroll.pos - bottom + 4);
		scroll.bar(g, v.px + v.pw - 3, top, bottom - top, false);
		v.flushTooltip();
	}

	private static int section(Canvas g, String label, String count, int x, int y) {
		Ui.text(g, Ui.Type.SMALL_BOLD, label, x, y + 7, Ui.SOFT);
		Ui.text(g, Ui.Type.SMALL, count, x + Ui.width(Ui.Type.SMALL_BOLD, label) + 5, y + 7, Ui.MUTED);
		return y + 17;
	}

	private void card(Canvas g, Friend f, int x, int y, int w) {
		boolean hover = v.hits.hover(x, y, w, 38);
		int back = hover ? Ui.CARD_HOVER : Ui.CARD;
		Ui.card(g, x, y, w, 38, back);
		v.hits.add(x, y, w, 38, () -> v.select(f.id));
		Heads.withDot(g, v.mod, f.id, x + 8, y + 7, 24, f.online, back);
		int bx = x + w - 28;
		if (f.online && v.net.call == null) {
			v.hits.button(g, "phone", bx, y + 9, 20, Ui.alpha(Ui.ACCENT, 0x30), Ui.mix(Ui.ACCENT, 0xFFFFFFFF, 0.4), () -> {
				v.select(f.id);
				v.net.startCall(f.id);
			});
			bx -= 24;
		}
		if (f.online && !f.server.isEmpty()) {
			v.hits.button(g, "join", bx, y + 9, 20, Ui.NONE, Ui.SOFT, () -> v.mod.platform.join(f.server));
			bx -= 22;
		}
		int room = bx + 18 - (x + 40);
		Ui.text(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, f.name, room), x + 40, y + 13, f.online ? Ui.TEXT : Ui.SOFT);
		Ui.text(g, Ui.Type.SMALL, Ui.fit(Ui.Type.SMALL, v.status(f), room), x + 40, y + 25, f.online ? Ui.ONLINE : Ui.MUTED);
	}
}
