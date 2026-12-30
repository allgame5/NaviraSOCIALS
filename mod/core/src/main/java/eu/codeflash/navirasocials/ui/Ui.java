package eu.codeflash.navirasocials.ui;

import javax.imageio.ImageIO;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Farben, Schrift, runde Flächen und Icons – alles, was das Aussehen bestimmt. */
public final class Ui {
	// Die Farben von NaviraMENUS und navira.codeflash.eu.
	static final int BG = 0xE60B0E14;
	static final int PANEL = 0xB0141924;
	static final int CONTENT = 0x8C141924;
	static final int CARD = 0xF01F2533;
	static final int CARD_HOVER = 0xF8323C55;
	static final int FIELD = 0xF00E121B;
	static final int LINE = 0x1AFFFFFF;
	static final int TEXT = 0xFFEEF2FA;
	static final int SOFT = 0xFFC9D2E6;
	static final int MUTED = 0xFF8791A8;
	static final int ONLINE = 0xFF58D39B;
	static final int DANGER = 0xFFFF7A7A;
	/** Deckende Farbe hinter Köpfen in der Liste. */
	static final int LIST = 0xFF121721;

	/** Designs für Launcher und alle Navira-Mods: Name, Verlauf von, bis, Schrift darauf. Dieselben wie in NaviraMENUS (Theme). */
	static final String[] THEMES = {"winter", "autumn", "bamboo", "coral", "city"};
	private static final int[][] COLORS = {
		{0xFF3D7DFA, 0xFF2F6FED, 0xFFFFFFFF},
		{0xFFE8623F, 0xFFD9502E, 0xFFFFFFFF},
		{0xFF3BA554, 0xFF2F9246, 0xFFFFFFFF},
		{0xFF9A62EE, 0xFF8A4FE0, 0xFFFFFFFF},
		{0xFF1A9EB2, 0xFF128A9C, 0xFFFFFFFF}};
	static int ACCENT = COLORS[0][0];
	static int ACCENT_2 = COLORS[0][1];
	static int ON_ACCENT = COLORS[0][2];

	static void theme(String name) {
		int i = Math.max(0, java.util.Arrays.asList(THEMES).indexOf(name));
		ACCENT = COLORS[i][0];
		ACCENT_2 = COLORS[i][1];
		ON_ACCENT = COLORS[i][2];
	}

	static int themeColor(String name) {
		return COLORS[Math.max(0, java.util.Arrays.asList(THEMES).indexOf(name))][0];
	}

	static int alpha(int color, int a) {
		return color & 0xFFFFFF | a << 24;
	}

	/** Durchsichtig: Knopf ohne Fläche. */
	static final int NONE = 0;

	private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
	private static final Font BASE = load("rubik");
	private static final Font BASE_BOLD = load("rubik").deriveFont(Font.BOLD);
	private static final Map<String, BufferedImage> ICONS = new HashMap<>();

	private Ui() {}

	public enum Type {
		TINY(6.5f, false), SMALL(7.5f, false), SMALL_BOLD(7.5f, true), REGULAR(9, false), BOLD(9, true), TITLE(13, true), BIG(16, true);

		private final float cap;
		private final Font font;
		private final Font fallback;

		Type(float size, boolean bold) {
			cap = size * 0.7f;
			font = (bold ? BASE_BOLD : BASE).deriveFont(size);
			fallback = systemFont(size, bold);
		}
	}

	private static Font load(String name) {
		try (InputStream in = Ui.class.getResourceAsStream("/assets/navirasocials/font/" + name + ".ttf")) {
			return Font.createFont(Font.TRUETYPE_FONT, in);
		} catch (Exception e) {
			throw new IllegalStateException("Schrift fehlt: " + name, e);
		}
	}

	/** Auf manchen Linux-Systemen ohne Schriftverwaltung gibt es keine; dann erscheinen fehlende Zeichen als Kästchen. */
	private static Font systemFont(float size, boolean bold) {
		try {
			Font f = new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, 1).deriveFont(size);
			f.canDisplay('a');
			return f;
		} catch (Throwable e) {
			return null;
		}
	}

	// ---------------------------------------------------------------- Text

	public static int width(Type t, String s) {
		if (s.isEmpty()) return 0;
		if (t.fallback == null || t.font.canDisplayUpTo(s) < 0) return (int) Math.ceil(t.font.getStringBounds(s, METRICS).getWidth());
		return (int) Math.ceil(new TextLayout(Canvas.attributed(t.font, t.fallback, s).getIterator(), METRICS).getAdvance());
	}

	/** Text, senkrecht auf cy zentriert. */
	static void text(Canvas g, Type t, String s, float x, float cy, int color) {
		if (!s.isEmpty()) g.text(t.font, t.fallback, s, x, cy + t.cap / 2, color);
	}

	static void centered(Canvas g, Type t, String s, float cx, float cy, int color) {
		text(g, t, s, cx - width(t, s) / 2f, cy, color);
	}

	public static String fit(Type t, String s, int max) {
		if (width(t, s) <= max) return s;
		int end = s.length();
		while (end > 0 && width(t, s.substring(0, end) + "…") > max) end = s.offsetByCodePoints(end, -1);
		return s.substring(0, end) + "…";
	}

	/** Zeilenumbruch an Leerzeichen; überlange Wörter werden getrennt. */
	public static List<String> wrap(Type t, String s, int max) {
		List<String> out = new ArrayList<>();
		for (String para : s.split("\n", -1)) {
			String line = "";
			for (String word : para.split(" ", -1)) {
				String joined = line.isEmpty() ? word : line + " " + word;
				if (width(t, joined) <= max) {
					line = joined;
					continue;
				}
				if (!line.isEmpty()) out.add(line);
				while (width(t, word) > max) {
					int n = word.offsetByCodePoints(0, 1);
					while (n < word.length() && width(t, word.substring(0, word.offsetByCodePoints(n, 1))) <= max) n = word.offsetByCodePoints(n, 1);
					if (n >= word.length()) break;
					out.add(word.substring(0, n));
					word = word.substring(n);
				}
				line = word;
			}
			out.add(line);
		}
		return out;
	}

	// ---------------------------------------------------------------- Flächen und Bilder

	static void round(Canvas g, int x, int y, int w, int h, int r, int color) {
		g.round(x, y, w, h, Math.min(r, Math.min(w, h) / 2), color);
	}

	/** Fläche im Akzent-Verlauf, für das Wichtigste auf einer Seite. */
	static void accent(Canvas g, int x, int y, int w, int h, int r) {
		g.gradient(x, y, w, h, r, ACCENT, ACCENT_2, true);
	}

	/** Glaskarte wie die Kacheln im Navira-Menü: feiner Rand, oben etwas Licht. */
	static void card(Canvas g, int x, int y, int w, int h, int color) {
		round(g, x, y, w, h, 6, color);
		rim(g, x, y, w, h, 6);
	}

	static void rim(Canvas g, int x, int y, int w, int h, int r) {
		g.border(x, y, w, h, r, 0x1CFFFFFF);
		g.fill(x + r, y, x + w - r, y + 1, 0x0EFFFFFF);
	}

	/** Kleine Zahl im Akzent-Verlauf; x ist die rechte Kante. */
	static void badge(Canvas g, int n, int right, int cy) {
		String t = n > 99 ? "99+" : String.valueOf(n);
		int w = Math.max(12, width(Type.TINY, t) + 7);
		accent(g, right - w, cy - 6, w, 12, 6);
		centered(g, Type.TINY, t, right - w / 2f, cy, ON_ACCENT);
	}

	static int mix(int a, int b, double t) {
		int out = 0;
		for (int s = 0; s < 32; s += 8) out |= (int) Math.round((a >>> s & 255) * (1 - t) + (b >>> s & 255) * t) << s;
		return out;
	}

	static void icon(Canvas g, String name, int x, int y, int size, int color) {
		int px = g.pixels(size);
		g.image(ICONS.computeIfAbsent(name + "|" + color + "|" + px, k -> tinted(name, color, px)), x, y, size, size, true);
	}

	/** Das Navira-Zeichen in seinen eigenen Farben. */
	static void logo(Canvas g, int x, int y, int size) {
		int px = g.pixels(size);
		g.image(ICONS.computeIfAbsent("logo|" + px, k -> scaled("/assets/navirasocials/icon.png", px)), x, y, size, size, true);
	}

	private static BufferedImage tinted(String name, int color, int px) {
		BufferedImage out = scaled("/assets/navirasocials/textures/gui/" + name + ".png", px);
		for (int y = 0; y < px; y++) {
			for (int x = 0; x < px; x++) out.setRGB(x, y, out.getRGB(x, y) & 0xFF000000 | color & 0xFFFFFF);
		}
		return out;
	}

	private static BufferedImage scaled(String path, int px) {
		BufferedImage src;
		try (InputStream in = Ui.class.getResourceAsStream(path)) {
			src = ImageIO.read(in);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.drawImage(src, 0, 0, px, px, null);
		g.dispose();
		return out;
	}
}
