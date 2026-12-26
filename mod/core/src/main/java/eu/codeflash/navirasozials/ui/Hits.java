package eu.codeflash.navirasozials.ui;

import java.util.ArrayList;
import java.util.List;

/** Anklickbare Bereiche. Werden bei jedem Bild neu angelegt; der zuletzt gezeichnete liegt oben. */
final class Hits {
	private record Hit(int x, int y, int w, int h, Runnable action) {}

	private final List<Hit> list = new ArrayList<>();

	void clear() {
		list.clear();
	}

	void add(int x, int y, int w, int h, Runnable action) {
		list.add(new Hit(x, y, w, h, action));
	}

	boolean click(double mx, double my) {
		for (int i = list.size() - 1; i >= 0; i--) {
			Hit h = list.get(i);
			if (inside(mx, my, h.x, h.y, h.w, h.h)) {
				h.action.run();
				return true;
			}
		}
		return false;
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

	/** Runder Icon-Knopf. */
	void button(Canvas g, String icon, int x, int y, int size, int back, int fore, int mx, int my, Runnable action) {
		boolean hover = inside(mx, my, x, y, size, size);
		Ui.round(g, x, y, size, size, size / 2, hover ? lighter(back) : back);
		int s = Math.round(size * 0.6f);
		if ((size - s) % 2 != 0) s++;
		Ui.icon(g, icon, x + (size - s) / 2, y + (size - s) / 2, s, fore);
		add(x, y, size, size, action);
	}

	void textButton(Canvas g, String label, int x, int y, int w, int h, int back, int fore, int mx, int my, Runnable action) {
		Ui.round(g, x, y, w, h, 5, inside(mx, my, x, y, w, h) ? lighter(back) : back);
		Ui.centered(g, Ui.Type.BOLD, Ui.fit(Ui.Type.BOLD, label, w - 8), x + w / 2f, y + h / 2f, fore);
		add(x, y, w, h, action);
	}

	private static int lighter(int c) {
		int r = Math.min(255, (c >> 16 & 255) + 18);
		int g = Math.min(255, (c >> 8 & 255) + 18);
		int b = Math.min(255, (c & 255) + 18);
		return c & 0xFF000000 | r << 16 | g << 8 | b;
	}
}
