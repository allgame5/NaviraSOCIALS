package eu.codeflash.navirasozials.ui;

import java.util.ArrayList;
import java.util.List;

/** Anklickbare Bereiche. Werden bei jedem Bild neu angelegt; der zuletzt gezeichnete liegt oben. */
final class Hits {
	private record Hit(int x, int y, int w, int h, Runnable action) {}

	private final List<Hit> list = new ArrayList<>();
	private double mx = -1, my = -1;
	private int cx1, cy1, cx2, cy2;

	/** Neues Bild. mx/my = -1: Nichts reagiert auf die Maus. */
	void begin(double mx, double my) {
		list.clear();
		this.mx = mx;
		this.my = my;
		unclip();
	}

	/** Ein Bereich mit Bildlauf: Was außerhalb liegt, ist auch nicht anklickbar. */
	void clip(int x1, int y1, int x2, int y2) {
		cx1 = x1;
		cy1 = y1;
		cx2 = x2;
		cy2 = y2;
	}

	void unclip() {
		clip(-10000, -10000, 10000, 10000);
	}

	void add(int x, int y, int w, int h, Runnable action) {
		int x1 = Math.max(x, cx1);
		int y1 = Math.max(y, cy1);
		int x2 = Math.min(x + w, cx2);
		int y2 = Math.min(y + h, cy2);
		if (x2 > x1 && y2 > y1) list.add(new Hit(x1, y1, x2 - x1, y2 - y1, action));
	}

	boolean hover(int x, int y, int w, int h) {
		return inside(mx, my, x, y, w, h) && inside(mx, my, cx1, cy1, cx2 - cx1, cy2 - cy1);
	}

	boolean click(double mx, double my) {
		int i = at(mx, my);
		if (i < 0) return false;
		list.get(i).action.run();
		return true;
	}

	/** Nummer des obersten Bereichs unter der Maus, für den Hover-Effekt. */
	int at(double mx, double my) {
		for (int i = list.size() - 1; i >= 0; i--) {
			Hit h = list.get(i);
			if (inside(mx, my, h.x, h.y, h.w, h.h)) return i;
		}
		return -1;
	}

	static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** Knopf mit Icon. ACCENT wird als Verlauf gezeichnet, NONE erst beim Darüberfahren sichtbar. */
	void button(Canvas g, String icon, int x, int y, int size, int back, int fore, Runnable action) {
		boolean hover = hover(x, y, size, size);
		face(g, x, y, size, size, Math.round(size * 0.36f), back, hover);
		int s = Math.round(size * 0.58f);
		if ((size - s) % 2 != 0) s++;
		Ui.icon(g, icon, x + (size - s) / 2, y + (size - s) / 2, s, hover && back == Ui.NONE ? Ui.TEXT : fore);
		add(x, y, size, size, action);
	}

	void textButton(Canvas g, String label, int x, int y, int w, int h, int back, int fore, Runnable action) {
		face(g, x, y, w, h, 7, back, hover(x, y, w, h));
		Ui.centered(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, label, w - 8), x + w / 2f, y + h / 2f, fore);
		add(x, y, w, h, action);
	}

	private static void face(Canvas g, int x, int y, int w, int h, int r, int back, boolean hover) {
		if (back == Ui.ACCENT) {
			g.gradient(x, y, w, h, r, hover ? Ui.mix(Ui.ACCENT, 0xFFFFFFFF, 0.18) : Ui.ACCENT, hover ? Ui.mix(Ui.ACCENT_2, 0xFFFFFFFF, 0.18) : Ui.ACCENT_2, true);
		} else if (back == Ui.NONE) {
			if (hover) Ui.round(g, x, y, w, h, r, Ui.CARD_HOVER);
		} else {
			Ui.round(g, x, y, w, h, r, hover ? Ui.mix(back, 0xFFFFFFFF, 0.1) : back);
			g.border(x, y, w, h, r, Ui.LINE);
		}
	}
}
