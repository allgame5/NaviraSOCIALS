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
	public static final int PANEL = 0xF81C1820;
	public static final int SIDE = 0xFF241F2A;
	public static final int RAISED = 0xFF312A39;
	public static final int HOVER = 0xFF40374A;
	public static final int LINE = 0xFF352E3D;
	public static final int TEXT = 0xFFF3EDF2;
	public static final int MUTED = 0xFFAA9CAE;
	public static final int ACCENT = 0xFFFF8A5C;
	public static final int ON_ACCENT = 0xFF2B1410;
	public static final int MINE = 0xFF6A3B57;
	public static final int ONLINE = 0xFF6FD08C;
	public static final int DANGER = 0xFFD9485F;

	private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
	private static final Font BASE = load("dmsans_regular");
	private static final Font BASE_BOLD = load("dmsans_bold");
	private static final Map<String, BufferedImage> ICONS = new HashMap<>();

	private Ui() {}

	public enum Type {
		SMALL(7.5f, false), REGULAR(9, false), BOLD(9, true), TITLE(13, true);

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
