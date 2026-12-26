package eu.codeflash.navirasozials.ui;

import eu.codeflash.navirasozials.Platform;

import java.util.function.Supplier;

/** Einzeiliges Eingabefeld im Stil der Mod. */
final class TextInput {
	private final Supplier<String> hint;
	private final Platform platform;
	private final int max;
	private String value = "";
	private int cursor;
	private boolean allSelected;
	boolean focused;
	int x, y, w, h;

	TextInput(Platform platform, Supplier<String> hint, int max) {
		this.platform = platform;
		this.hint = hint;
		this.max = max;
	}

	String value() {
		return value;
	}

	void set(String s) {
		value = s;
		cursor = s.length();
		allSelected = false;
	}

	boolean contains(double mx, double my) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** bare: ohne eigene Fläche, wenn das Feld schon in einer Leiste sitzt. */
	void render(Canvas g, int x, int y, int w, int h, boolean bare) {
		this.x = x;
		this.y = y;
		this.w = w;
		this.h = h;
		if (!bare) {
			Ui.round(g, x, y, w, h, h / 2, Ui.FIELD);
			g.border(x, y, w, h, h / 2, focused ? Ui.alpha(Ui.ACCENT, 0xD0) : Ui.LINE);
		}
		int cy = y + h / 2;
		int inner = w - 18;
		if (value.isEmpty() && !focused) {
			Ui.text(g, Ui.Type.REGULAR, Ui.fit(Ui.Type.REGULAR, hint.get(), inner), x + 9, cy, Ui.MUTED);
			return;
		}
		// Bei langem Text so verschieben, dass die Schreibmarke sichtbar bleibt.
		int caret = Ui.width(Ui.Type.REGULAR, value.substring(0, cursor));
		int shift = Math.max(0, caret - inner);
		g.enableScissor(x + 5, y, x + w - 5, y + h);
		if (allSelected) g.fill(x + 6 - shift, cy - 6, x + 8 + Ui.width(Ui.Type.REGULAR, value) - shift, cy + 6, Ui.alpha(Ui.ACCENT, 0x80));
		Ui.text(g, Ui.Type.REGULAR, value, x + 9 - shift, cy, Ui.TEXT);
		if (focused && System.currentTimeMillis() / 500 % 2 == 0) g.fill(x + 9 + caret - shift, cy - 5, x + 8 + caret - shift, cy + 5, Ui.ACCENT);
		g.disableScissor();
	}

	void insert(String s) {
		if (allSelected) set("");
		StringBuilder clean = new StringBuilder();
		s.codePoints().filter(c -> c >= 32 && c != 127 && c != '§').forEach(clean::appendCodePoint);
		int room = max - value.length();
		if (room <= 0) return;
		String add = clean.toString();
		if (add.length() > room) add = add.substring(0, Character.isHighSurrogate(add.charAt(room - 1)) ? room - 1 : room);
		value = value.substring(0, cursor) + add + value.substring(cursor);
		cursor += add.length();
	}

	boolean key(Key key, boolean ctrl) {
		if (ctrl) {
			switch (key) {
				case V -> insert(platform.clipboard().replace('\n', ' '));
				case A -> allSelected = !value.isEmpty();
				case C -> copy();
				case X -> {
					copy();
					if (allSelected) set("");
				}
				default -> {
					return false;
				}
			}
			return true;
		}
		switch (key) {
			case BACKSPACE -> {
				if (allSelected) set("");
				else if (cursor > 0) {
					int from = value.offsetByCodePoints(cursor, -1);
					value = value.substring(0, from) + value.substring(cursor);
					cursor = from;
				}
			}
			case DELETE -> {
				if (allSelected) set("");
				else if (cursor < value.length()) value = value.substring(0, cursor) + value.substring(value.offsetByCodePoints(cursor, 1));
			}
			case LEFT -> move(cursor > 0 ? value.offsetByCodePoints(cursor, -1) : 0);
			case RIGHT -> move(cursor < value.length() ? value.offsetByCodePoints(cursor, 1) : cursor);
			case HOME -> move(0);
			case END -> move(value.length());
			default -> {
				return false;
			}
		}
		return true;
	}

	private void copy() {
		if (allSelected) platform.setClipboard(value);
	}

	private void move(int to) {
		cursor = to;
		allSelected = false;
	}
}
