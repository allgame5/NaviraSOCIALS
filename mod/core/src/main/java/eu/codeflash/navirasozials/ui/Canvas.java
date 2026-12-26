package eu.codeflash.navirasozials.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.text.AttributedString;
import java.util.ArrayDeque;
import java.util.Deque;

/** Zeichnet in GUI-Einheiten, aber mit der vollen Auflösung des Bildschirms. */
final class Canvas {
	private final Graphics2D g;
	private final Deque<Shape> clips = new ArrayDeque<>();

	Canvas(Graphics2D g, double scale, int x, int y) {
		this.g = g;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.scale(scale, scale);
		g.translate(-x, -y);
	}

	void fill(int x1, int y1, int x2, int y2, int argb) {
		g.setColor(new Color(argb, true));
		g.fill(new Rectangle2D.Double(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1)));
	}

	void round(int x, int y, int w, int h, int r, int argb) {
		g.setColor(new Color(argb, true));
		g.fill(new RoundRectangle2D.Double(x, y, w, h, 2 * r, 2 * r));
	}

	void text(Font font, Font fallback, String s, float x, float baseline, int argb) {
		g.setColor(new Color(argb, true));
		if (fallback == null || font.canDisplayUpTo(s) < 0) {
			g.setFont(font);
			g.drawString(s, x, baseline);
		} else {
			g.drawString(attributed(font, fallback, s).getIterator(), x, baseline);
		}
	}

	/** Zeichen, die unserer Schrift fehlen (z. B. Emojis oder Kyrillisch), kommen aus der Systemschrift. */
	static AttributedString attributed(Font font, Font fallback, String s) {
		AttributedString a = new AttributedString(s);
		a.addAttribute(TextAttribute.FONT, font);
		for (int i = 0; i < s.length(); ) {
			int cp = s.codePointAt(i);
			int n = Character.charCount(cp);
			if (!font.canDisplay(cp)) a.addAttribute(TextAttribute.FONT, fallback, i, i + n);
			i += n;
		}
		return a;
	}

	void image(Image img, int x, int y, int w, int h, boolean smooth) {
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
			smooth ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		g.drawImage(img, x, y, w, h, null);
	}

	/** Pixelgröße einer Länge, um Icons gleich in passender Größe vorzubereiten. */
	int pixels(int length) {
		AffineTransform t = g.getTransform();
		return Math.max(1, (int) Math.round(length * t.getScaleX()));
	}

	void enableScissor(int x1, int y1, int x2, int y2) {
		clips.push(g.getClip() == null ? new Rectangle2D.Double(-1e5, -1e5, 2e5, 2e5) : g.getClip());
		g.clip(new Rectangle2D.Double(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1)));
	}

	void disableScissor() {
		g.setClip(clips.pop());
	}

	void close() {
		g.dispose();
	}
}
