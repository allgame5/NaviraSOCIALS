package eu.codeflash.navirasozials.ui;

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
	static final int BG_TOP = 0xFF241D2D;
	static final int BG_BOTTOM = 0xFF17131D;
	static final int RAIL = 0xFF120F17;
	static final int COLUMN = 0x40120E17;
	static final int CARD = 0xFF2C2536;
	static final int CARD_HOVER = 0xFF3A3047;
	static final int FIELD = 0xFF16121C;
	static final int LINE = 0x16FFFFFF;
	static final int TEXT = 0xFFF6F1F7;
	static final int SOFT = 0xFFCDC2D3;
	static final int MUTED = 0xFF978BA2;
	static final int ACCENT = 0xFFFF9560;
	static final int ACCENT_2 = 0xFFFF6B84;
	static final int ON_ACCENT = 0xFF2B1118;
	static final int MINE = 0xFF8C4A78;
	static final int MINE_2 = 0xFF69407F;
	static final int ONLINE = 0xFF62D98B;
	static final int DANGER = 0xFFE2506B;
	/** Durchsichtig: Knopf ohne Fläche. */
	static final int NONE = 0;

	private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
	private static final Font BASE = load("dmsans_regular");
	private static final Font BASE_BOLD = load("dmsans_bold");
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
		try (InputStream in = Ui.class.getResourceAsStream("/assets/navirasozials/font/" + name + ".ttf")) {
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

	/** Karte mit feinem Rand. */
	static void card(Canvas g, int x, int y, int w, int h, int color) {
		round(g, x, y, w, h, 9, color);
		g.border(x, y, w, h, 9, LINE);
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

	private static BufferedImage tinted(String name, int color, int px) {
		BufferedImage src;
		try (InputStream in = Ui.class.getResourceAsStream("/assets/navirasozials/textures/gui/" + name + ".png")) {
			src = ImageIO.read(in);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.drawImage(src, 0, 0, px, px, null);
		g.dispose();
		for (int y = 0; y < px; y++) {
			for (int x = 0; x < px; x++) out.setRGB(x, y, out.getRGB(x, y) & 0xFF000000 | color & 0xFFFFFF);
		}
		return out;
	}
}
